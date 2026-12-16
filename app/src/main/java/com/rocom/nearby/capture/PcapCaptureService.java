package com.rocom.nearby.capture;

import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import com.rocom.nearby.R;
import com.rocom.nearby.map.MapPaint;
import com.rocom.nearby.map.NearbyRuntime;
import com.rocom.nearby.entity.NearbyEntity;
import com.rocom.nearby.entity.NearbyPlayer;
import com.rocom.nearby.net.NearbyPacketPipeline;
import com.rocom.nearby.net.ArrayParse;

import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class PcapCaptureService extends VpnService {

    public static final String ACTION_START = "com.rocom.nearby.action.START_CAPTURE";
    public static final String ACTION_STOP = "com.rocom.nearby.action.STOP_CAPTURE";
    private static final long REMOTE_RETRY_DELAY_MS = 200;
    private static final int VPN_MTU = 10000;
    private static final String VPN_ADDRESS_V4 = "10.215.173.1";
    private static final String VPN_DNS_V4 = "8.8.8.8";
    private static final String VPN_ADDRESS_V6 = "fd00:2:fd00:1:fd00:1:fd00:1";
    private static final String VPN_DNS_V6 = "2001:4860:4860::8888";
    private static final byte[] PCAP_RAW_HEADER = {(byte) 0xD4, (byte) 0xC3, (byte) 0xB2, (byte) 0xA1, 0x02, 0x00, 0x04, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0x00, 0x00, 0x04, 0x00, 0x65, 0x00, 0x00, 0x00};
    private final Object fileLock = new Object();
    private final PcapRecordCounter recordCounter = new PcapRecordCounter();
    private NearbyPacketPipeline packetPipeline;
    private volatile boolean running;
    private volatile boolean stopping;
    private volatile long bytesReceived;
    private volatile RemotePcapClient remoteClient;
    private volatile Thread remoteThread;
    private volatile Thread captureThread;
    private volatile ParcelFileDescriptor vpnInterface;
    private volatile VpnForwarder forwarder;
    private FileOutputStream fileOutput;
    private File outputFile;
    private boolean globalHeaderWritten;
    private long lastProgressTick;
    private String publishedEntityLog = "";

    @Override
    public void onCreate() {
        super.onCreate();
        ArrayParse.load(this);
        packetPipeline = new NearbyPacketPipeline(new NearbyPacketPipeline.Listener() {
            @Override
            public void onMapPosition(int sceneId, double x, double y) {
                MapPaint.record(sceneId, x, y);
                NearbyRuntime.publishPosition(sceneId, x, y);
            }

            @Override
            public void onSceneChanged(int sceneId) {
                NearbyRuntime.publishScene(sceneId);
                NearbyAlertNotification.releaseAll(PcapCaptureService.this);
            }

            @Override
            public void onEntities(List<NearbyEntity> entities) {
                String battle = "";
                if (!entities.isEmpty() && entities.get(0).fighting) {
                    NearbyEntity enemy = entities.get(0);
                    String enemyName = enemy.name == null ? "" : enemy.name;
                    battle = " battle=" + (enemyName.isEmpty() ? "unknown" : enemyName);
                }
                int nearbyCount = entities.size() - (battle.isEmpty() ? 0 : 1);
                String summary = nearbyCount + battle;
                if (!summary.equals(publishedEntityLog))
                    publishedEntityLog = summary;
                NearbyRuntime.publishEntities(entities);
            }

            @Override
            public void onPlayers(List<NearbyPlayer> players) {
                NearbyRuntime.publishPlayers(players);
            }
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_START.equals(action)) {
            if (!enterForeground()) {
                CaptureRuntime.publish(CaptureRuntime.State.ERROR, 0, 0, null, "", 0, false);
                stopSelf();
                return START_NOT_STICKY;
            }
            if (running || stopping)
                return START_NOT_STICKY;
            if (packetPipeline != null)
                packetPipeline.reset();
            NearbyRuntime.clear();
            NearbyAlertNotification.releaseAll(PcapCaptureService.this);
            running = true;
            stopping = false;
            globalHeaderWritten = false;
            CaptureRuntime.publish(CaptureRuntime.State.STARTING, 0, 0, null, "", 0, false);
            CaptureTarget target = resolveCaptureTarget();
            if (target != null && target.isServer())
                startRemoteClient(target);
            else if (target != null)
                startVpnCapture(target);
            else
                finishWithError();
        } else if (ACTION_STOP.equals(action)) {
            if (running)
                stopCapture();
            else
                stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        if (intent != null && intent.getAction().equals(VpnService.SERVICE_INTERFACE))
            return super.onBind(intent);
        return null;
    }

    @Override
    public void onRevoke() {
        super.onRevoke();
        running = false;
        stopCapture();
    }

    @Override
    public void onDestroy() {
        running = false;
        closeVpnInterface();
        closeRemoteClient();
        closeFileQuietly();
        if (packetPipeline != null)
            packetPipeline.reset();
        NearbyRuntime.clear();
        NearbyAlertNotification.releaseAll(this);
        leaveForeground();
        super.onDestroy();
    }

    private boolean enterForeground() {
        try {
            startForeground(CaptureNotification.NOTIFICATION_ID, CaptureNotification.build(this));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void leaveForeground() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {}
    }

    @Nullable
    private CaptureTarget resolveCaptureTarget() {
        String raw = getSharedPreferences(CaptureTarget.PREFS_NAME, MODE_PRIVATE).getString(CaptureTarget.KEY_TARGET, null);
        CaptureTarget target = CaptureTarget.parse(raw);
        if (target != null)
            return target;
        return CaptureTarget.parse(getString(R.string.target_default));
    }

    private void startRemoteClient(CaptureTarget target) {
        remoteThread = new Thread(() -> runRemoteClient(target), "nearby-pcap-http-client");
        remoteThread.start();
    }

    private void runRemoteClient(CaptureTarget target) {
        while (ownsRemoteSession()) {
            RemotePcapClient client = new RemotePcapClient();
            remoteClient = client;
            try {
                InputStream body = client.open(target);
                if (!ownsRemoteSession()) return;
                if (!ensureOutputFile()) {
                    finishWithError();
                    return;
                }
                CaptureRuntime.publish(CaptureRuntime.State.CAPTURING, bytesReceived, recordCounter.packets(), outputFile != null ? outputFile.getAbsolutePath() : null, "", 0, true);
                if (consumePcapStream(body) <= 0)
                    throw new Throwable();
            } catch (Throwable ignored) {
            } finally {
                client.close();
                if (remoteClient == client)
                    remoteClient = null;
            }
            if (!ownsRemoteSession()) return;
            if (!sleepQuietly(REMOTE_RETRY_DELAY_MS)) return;
        }
    }

    private boolean ownsRemoteSession() {
        return running && remoteThread == Thread.currentThread();
    }

    private long consumePcapStream(InputStream input) throws Throwable {
        long before = bytesReceived;
        byte[] first = new byte[24];
        int firstLength = readAtMost(input, first, 0, first.length);
        if (firstLength > 0) {
            boolean header = firstLength == first.length && looksLikePcapHeader(first);
            if (!header)
                writeBytes(first, firstLength);
            else if (!globalHeaderWritten) {
                writeBytes(first, firstLength);
                globalHeaderWritten = true;
            }
        }
        byte[] buffer = new byte[64 * 1024];
        int length;
        while (running && (length = input.read(buffer)) != -1) {
            if (length == 0)
                continue;
            writeBytes(buffer, length);
            publishProgress();
        }
        return bytesReceived - before;
    }

    private void closeRemoteClient() {
        RemotePcapClient client = remoteClient;
        remoteClient = null;
        if (client != null)
            client.close();
    }

    private static boolean sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (Throwable ignored) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void startVpnCapture(CaptureTarget target) {
        captureThread = new Thread(() -> runVpnCapture(target), "nearby-vpn-capture");
        captureThread.start();
    }

    private void runVpnCapture(CaptureTarget target) {
        ParcelFileDescriptor tun;
        try {
            tun = createVpnInterface(target);
        } catch (Throwable ignored) {
            tun = null;
        }
        if (tun == null || !running) {
            closeQuietly(tun);
            finishWithError();
            return;
        }
        vpnInterface = tun;
        VpnForwarder activeForwarder = null;
        FileInputStream input = null;
        boolean failed = false;
        try {
            if (!ensureOutputFile())
                throw new Throwable();
            activeForwarder = new VpnForwarder(this, new FileOutputStream(tun.getFileDescriptor()), this::capturePacket);
            forwarder = activeForwarder;
            writeBytes(PCAP_RAW_HEADER, PCAP_RAW_HEADER.length);
            globalHeaderWritten = true;
            CaptureRuntime.publish(CaptureRuntime.State.CAPTURING, bytesReceived, recordCounter.packets(), outputFile != null ? outputFile.getAbsolutePath() : null, "", 0, true);
            byte[] buffer = new byte[VPN_MTU];
            input = new FileInputStream(tun.getFileDescriptor());
            while (running) {
                int length = input.read(buffer);
                if (length < 0) {
                    failed = true;
                    break;
                }
                if (length == 0)
                    continue;
                capturePacket(buffer, length);
                publishProgress();
                activeForwarder.handlePacket(buffer, length);
            }
        } catch (Throwable ignored) {
            failed = true;
        } finally {
            if (activeForwarder != null)
                activeForwarder.close();
            closeQuietly(input);
            closeQuietly(tun);
            if (vpnInterface == tun)
                vpnInterface = null;
        }
        if (running && failed)
            finishWithError();
    }

    private ParcelFileDescriptor createVpnInterface(CaptureTarget target) {
        try {
            Builder builder = new Builder()
                    .setSession(getString(R.string.app_name))
                    .setMtu(VPN_MTU)
                    .addAddress(VPN_ADDRESS_V4, 30)
                    .addRoute("0.0.0.0", 1)
                    .addRoute("128.0.0.0", 1)
                    .addDnsServer(VPN_DNS_V4)
                    .addAddress(VPN_ADDRESS_V6, 128)
                    .addRoute("2000::", 3)
                    .addRoute("fc00::", 7)
                    .addDnsServer(VPN_DNS_V6);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                builder.setMetered(false);
            builder.addAllowedApplication(target.packageName);
            return builder.establish();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void capturePacket(byte[] packet, int length) {
        try {
            long now = System.currentTimeMillis();
            byte[] record = new byte[16 + length];
            writeU32Le(record, 0, now / 1000L);
            writeU32Le(record, 4, (now % 1000L) * 1000L);
            writeU32Le(record, 8, length);
            writeU32Le(record, 12, length);
            System.arraycopy(packet, 0, record, 16, length);
            writeBytes(record, record.length);
        } catch (Throwable ignored) {}
    }

    private static void writeU32Le(byte[] data, int offset, long value) {
        data[offset] = (byte) (value & 0xFFL);
        data[offset + 1] = (byte) ((value >> 8) & 0xFFL);
        data[offset + 2] = (byte) ((value >> 16) & 0xFFL);
        data[offset + 3] = (byte) ((value >> 24) & 0xFFL);
    }

    private void writeBytes(byte[] data, int length) throws Throwable {
        synchronized (fileLock) {
            if (fileOutput == null)
                throw new Throwable();
            fileOutput.write(data, 0, length);
            fileOutput.flush();
            recordCounter.feed(data, 0, length);
            if (packetPipeline != null) {
                try {
                    packetPipeline.feed(data, 0, length);
                } catch (Throwable ignored) {}
            }
            bytesReceived += length;
        }
    }

    private void publishProgress() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastProgressTick < 250) return;
        lastProgressTick = now;
        CaptureRuntime.publish(CaptureRuntime.State.CAPTURING, bytesReceived, recordCounter.packets(), outputFile != null ? outputFile.getAbsolutePath() : null, "", 0, true);
    }

    private boolean ensureOutputFile() {
        synchronized (fileLock) {
            if (fileOutput != null)
                return true;
            try {
                File directory = getExternalFilesDir("captures");
                if (directory == null)
                    directory = new File(getFilesDir(), "captures");
                if (!directory.exists() && !directory.mkdirs())
                    return false;
                String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
                outputFile = new File(directory, "nearby_" + stamp + ".pcap");
                fileOutput = new FileOutputStream(outputFile, false);
                return true;
            } catch (Throwable ignored) {
                outputFile = null;
                fileOutput = null;
                return false;
            }
        }
    }

    private void stopCapture() {
        if (stopping) return;
        stopping = true;
        running = false;
        closeRemoteClient();
        closeVpnInterface();
        joinThread(captureThread);
        joinThread(remoteThread);
        closeFileQuietly();
        if (packetPipeline != null)
            packetPipeline.reset();
        NearbyRuntime.clear();
        String finalPath = outputFile != null ? outputFile.getAbsolutePath() : null;
        if (outputFile != null && outputFile.length() == 0) {
            if (outputFile.delete())
                finalPath = null;
        }
        CaptureRuntime.publish(CaptureRuntime.State.IDLE, bytesReceived, recordCounter.packets(), finalPath, "", 0, false);
        stopSelf();
    }

    private void finishWithError() {
        if (stopping) return;
        stopping = true;
        running = false;
        closeRemoteClient();
        closeVpnInterface();
        joinThread(captureThread);
        joinThread(remoteThread);
        closeFileQuietly();
        if (packetPipeline != null)
            packetPipeline.reset();
        NearbyRuntime.clear();
        CaptureRuntime.publish(CaptureRuntime.State.ERROR, bytesReceived, recordCounter.packets(), outputFile != null ? outputFile.getAbsolutePath() : null, "", 0, false);
        stopSelf();
    }

    private void closeVpnInterface() {
        VpnForwarder activeForwarder = forwarder;
        forwarder = null;
        if (activeForwarder != null)
            activeForwarder.close();
        ParcelFileDescriptor tun = vpnInterface;
        vpnInterface = null;
        closeQuietly(tun);
    }

    private static void joinThread(@Nullable Thread thread) {
        if (thread == null || thread == Thread.currentThread()) return;
        try {
            thread.join(1500);
        } catch (Throwable ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private void closeFileQuietly() {
        synchronized (fileLock) {
            if (fileOutput != null) {
                try {
                    fileOutput.flush();
                } catch (Throwable ignored) {}
                try {
                    fileOutput.close();
                } catch (Throwable ignored) {}
                fileOutput = null;
            }
        }
    }

    private static void closeQuietly(@Nullable Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (Throwable ignored) {}
    }

    private static int readAtMost(InputStream input, byte[] destination, int offset, int length) throws Throwable {
        int total = 0;
        while (total < length) {
            int read = input.read(destination, offset + total, length - total);
            if (read == -1)
                break;
            total += read;
        }
        return total;
    }

    private static boolean looksLikePcapHeader(byte[] header) {
        int magic = ((header[0] & 0xff) << 24) | ((header[1] & 0xff) << 16) | ((header[2] & 0xff) << 8) | (header[3] & 0xff);
        return magic == 0xa1b2c3d4 || magic == 0xa1b23c4d || magic == 0xd4c3b2a1 || magic == 0x4d3cb2a1;
    }
}
