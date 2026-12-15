package com.rocom.nearby.capture;

import android.net.VpnService;

import androidx.annotation.Nullable;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.LinkedList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

final class VpnForwarder implements Closeable {

    interface Captured {
        void onCaptured(byte[] packet, int length);
    }

    private static final int DEFAULT_MSS = 1400;
    private static final int MAX_MSS = 32700;
    private static final int MIN_MSS = 536;
    private static final int UDP_TIMEOUT_MS = 30000;
    private static final int CONNECT_TIMEOUT_MS = 10000;
    private static final int FLAG_FIN = 0x01;
    private static final int FLAG_SYN = 0x02;
    private static final int FLAG_RST = 0x04;
    private static final int FLAG_PSH = 0x08;
    private static final int FLAG_ACK = 0x10;
    private final VpnService service;
    private final OutputStream tun;
    private final Captured captured;
    private final Map<String, TcpFlow> tcpFlows = new ConcurrentHashMap<>();
    private final Map<String, UdpFlow> udpFlows = new ConcurrentHashMap<>();
    private volatile boolean closed;

    VpnForwarder(VpnService service, OutputStream tun, Captured captured) {
        this.service = service;
        this.tun = tun;
        this.captured = captured;
    }

    void handlePacket(byte[] packet, int length) {
        try {
            if (packet == null || length < 20) return;
            int version = (packet[0] >> 4) & 0x0F;
            if (version == 4)
                handleIpv4(packet, length);
            else if (version == 6)
                handleIpv6(packet, length);
        } catch (Throwable ignored) {}
    }

    @Override
    public void close() {
        closed = true;
        for (TcpFlow flow : tcpFlows.values())
            flow.close();
        tcpFlows.clear();
        for (UdpFlow flow : udpFlows.values())
            flow.close();
        udpFlows.clear();
    }

    private void handleIpv4(byte[] packet, int length) {
        int ihl = (packet[0] & 0x0F) * 4;
        if (ihl < 20 || ihl > length) return;
        int totalLength = readU16(packet, 2);
        if (totalLength < ihl || totalLength > length) return;
        int fragment = readU16(packet, 6);
        if ((fragment & 0x3FFF) != 0) return;
        InetAddress src = toAddress(packet, 12, 4);
        InetAddress dst = toAddress(packet, 16, 4);
        if (src == null || dst == null) return;
        int protocol = packet[9] & 0xFF;
        if (protocol == 6)
            handleTcp(packet, ihl, totalLength, src, dst, false);
        else if (protocol == 17)
            handleUdp(packet, ihl, totalLength, src, dst, false);
    }

    private void handleIpv6(byte[] packet, int length) {
        if (length < 40) return;
        int payloadLength = readU16(packet, 4);
        int end = Math.min(length, 40 + payloadLength);
        if (end <= 40) return;
        int nextHeader = packet[6] & 0xFF;
        InetAddress src = toAddress(packet, 8, 16);
        InetAddress dst = toAddress(packet, 24, 16);
        if (src == null || dst == null) return;
        if (nextHeader == 6)
            handleTcp(packet, 40, end, src, dst, true);
        else if (nextHeader == 17)
            handleUdp(packet, 40, end, src, dst, true);
    }

    private void handleTcp(byte[] packet, int offset, int end, InetAddress src, InetAddress dst, boolean ipv6) {
        if (offset + 20 > end) return;
        int srcPort = readU16(packet, offset);
        int dstPort = readU16(packet, offset + 2);
        long seq = readU32(packet, offset + 4);
        long ack = readU32(packet, offset + 8);
        int dataOffset = ((packet[offset + 12] >> 4) & 0x0F) * 4;
        if (dataOffset < 20) return;
        int flags = packet[offset + 13] & 0xFF;
        int window = readU16(packet, offset + 14);
        int payloadOffset = offset + dataOffset;
        int payloadLength = Math.max(0, end - payloadOffset);
        String key = src.getHostAddress() + "/" + srcPort + ">" + dst.getHostAddress() + "/" + dstPort;
        TcpFlow flow = tcpFlows.get(key);
        if (flow == null) {
            if ((flags & FLAG_SYN) == 0 || (flags & FLAG_ACK) != 0) return;
            flow = new TcpFlow(key, src, srcPort, dst, dstPort, ipv6,
                    parseMss(packet, offset, dataOffset, end));
            tcpFlows.put(key, flow);
            flow.start(seq);
            return;
        }
        flow.onPacket(seq, ack, flags, window, packet, payloadOffset, payloadLength);
    }

    private void handleUdp(byte[] packet, int offset, int end, InetAddress src, InetAddress dst, boolean ipv6) {
        if (offset + 8 > end) return;
        int srcPort = readU16(packet, offset);
        int dstPort = readU16(packet, offset + 2);
        int payloadOffset = offset + 8;
        if (payloadOffset > end) return;
        String key = src.getHostAddress() + "/" + srcPort + ">" + dst.getHostAddress() + "/" + dstPort;
        UdpFlow flow = udpFlows.get(key);
        if (flow == null) {
            try {
                flow = new UdpFlow(key, src, srcPort, dst, dstPort, ipv6);
            } catch (Throwable ignored) {
                return;
            }
            udpFlows.put(key, flow);
        }
        flow.onDatagram(packet, payloadOffset, end - payloadOffset);
    }

    @Nullable
    private static InetAddress toAddress(byte[] packet, int offset, int length) {
        try {
            byte[] copy = new byte[length];
            System.arraycopy(packet, offset, copy, 0, length);
            return InetAddress.getByAddress(copy);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int parseMss(byte[] packet, int offset, int dataOffset, int limit) {
        int position = offset + 20;
        int end = Math.min(offset + dataOffset, limit);
        while (position + 4 <= end) {
            int kind = packet[position] & 0xFF;
            int length = packet[position + 1] & 0xFF;
            if (kind == 0)
                break;
            if (kind == 2 && length == 4)
                return readU16(packet, position + 2);
            if (length < 2)
                break;
            position += length;
        }
        return DEFAULT_MSS;
    }

    void writeTun(byte[] packet, int length) {
        if (closed || packet == null || length <= 0) return;
        synchronized (tun) {
            if (closed) return;
            try {
                tun.write(packet, 0, length);
            } catch (Throwable ignored) {}
        }
        Captured sink = captured;
        if (sink != null)
            sink.onCaptured(packet, length);
    }

    private final class TcpFlow implements Closeable {

        private final String key;
        private final InetAddress clientAddress;
        private final int clientPort;
        private final InetAddress serverAddress;
        private final int serverPort;
        private final boolean ipv6;
        private final int clientMss;
        private final LinkedList<byte[]> pending = new LinkedList<>();
        private Socket socket;
        private OutputStream socketOutput;
        private volatile boolean connected;
        private volatile boolean closed;
        private volatile boolean finSent;
        private volatile boolean clientFin;
        private volatile long finSequence = -1;
        private long mySequence;
        private long myAck;
        private volatile long clientAck;
        private volatile int clientWindow = 0xFFFF;
        private volatile long synSequence;

        TcpFlow(String key, InetAddress clientAddress, int clientPort, InetAddress serverAddress, int serverPort, boolean ipv6, int clientMss) {
            this.key = key;
            this.clientAddress = clientAddress;
            this.clientPort = clientPort;
            this.serverAddress = serverAddress;
            this.serverPort = serverPort;
            this.ipv6 = ipv6;
            this.clientMss = Math.max(MIN_MSS, Math.min(clientMss > 0 ? clientMss : DEFAULT_MSS, MAX_MSS));
        }

        void start(long clientSequence) {
            synSequence = ThreadLocalRandom.current().nextLong() & 0xFFFFFFFFL;
            mySequence = (synSequence + 1) & 0xFFFFFFFFL;
            myAck = (clientSequence + 1) & 0xFFFFFFFFL;
            clientAck = mySequence;
            Thread worker = new Thread(this::runWorker, "nearby-vpn-tcp");
            worker.setDaemon(true);
            worker.start();
            sendSynAck();
        }

        private void runWorker() {
            Socket socket;
            try {
                socket = new Socket();
                this.socket = socket;
                try {
                    service.protect(socket);
                } catch (Throwable ignored) {}
                socket.connect(new InetSocketAddress(serverAddress, serverPort), CONNECT_TIMEOUT_MS);
                if (closed) {
                    closeSocket();
                    return;
                }
                OutputStream output = socket.getOutputStream();
                java.io.InputStream input = socket.getInputStream();
                synchronized (this) {
                    socketOutput = output;
                    connected = true;
                    while (!pending.isEmpty())
                        output.write(pending.removeFirst());
                }
                byte[] buffer = new byte[64 * 1024];
                int length;
                while (!closed && (length = input.read(buffer)) > 0)
                    sendToClient(buffer, 0, length);
            } catch (Throwable ignored) {}
            if (!closed && !finSent)
                sendRst();
            else
                closeSocket();
        }

        synchronized void onPacket(long seq, long ack, int flags, int window, byte[] packet, int payloadOffset, int payloadLength) {
            if (closed) return;
            if ((flags & FLAG_RST) != 0) {
                close();
                return;
            }
            boolean syn = (flags & FLAG_SYN) != 0;
            boolean fin = (flags & FLAG_FIN) != 0;
            boolean ackFlag = (flags & FLAG_ACK) != 0;
            if (syn && !ackFlag) {
                sendSynAck();
                return;
            }
            if (window >= 0)
                clientWindow = window;
            boolean needAck = false;
            if (payloadLength > 0) {
                int diff = (int) (seq - myAck);
                if (diff == 0) {
                    deliver(packet, payloadOffset, payloadLength);
                    myAck = (myAck + payloadLength) & 0xFFFFFFFFL;
                    needAck = true;
                } else needAck = true;
            }
            if (fin) {
                long finSeq = (seq + payloadLength) & 0xFFFFFFFFL;
                if ((int) (finSeq - myAck) == 0) {
                    myAck = (finSeq + 1) & 0xFFFFFFFFL;
                    clientFin = true;
                    needAck = true;
                    Socket current = socket;
                    if (current != null && current.isConnected()) {
                        try {
                            current.shutdownOutput();
                        } catch (Throwable ignored) {}
                    }
                }
            }
            if (ackFlag) {
                clientAck = ack;
                notifyAll();
                if (finSent && finSequence >= 0 && clientFin && (int) (ack - ((finSequence + 1) & 0xFFFFFFFFL)) >= 0) {
                    close();
                    return;
                }
            }
            if (needAck)
                emit(FLAG_ACK, mySequence, myAck, null, 0, 0, false);
        }

        private void deliver(byte[] packet, int offset, int length) {
            if (length <= 0) return;
            try {
                if (connected && socketOutput != null) {
                    socketOutput.write(packet, offset, length);
                    return;
                }
                byte[] copy = new byte[length];
                System.arraycopy(packet, offset, copy, 0, length);
                pending.addLast(copy);
                if (pending.size() > 4096)
                    throw new IOException("too much pending data");
            } catch (Throwable ignored) {
                close();
            }
        }

        private void sendToClient(byte[] data, int offset, int length) {
            while (length > 0 && !closed) {
                int chunk = Math.min(clientMss, length);
                synchronized (this) {
                    try {
                        while (!closed && (int) (mySequence - clientAck) + chunk > clientWindow) wait(1000);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (closed) return;
                    emit(FLAG_ACK | FLAG_PSH, mySequence, myAck, data, offset, chunk, false);
                    mySequence = (mySequence + chunk) & 0xFFFFFFFFL;
                }
                offset += chunk;
                length -= chunk;
            }
        }

        private synchronized void sendSynAck() {
            emit(FLAG_SYN | FLAG_ACK, synSequence, myAck, null, 0, 0, true);
        }

        private synchronized void sendRst() {
            if (closed) return;
            emit(FLAG_RST | FLAG_ACK, mySequence, myAck, null, 0, 0, false);
            close();
        }

        private void emit(int flags, long seq, long ack, byte[] payload, int payloadOffset, int payloadLength, boolean withMss) {
            int ipHeader = ipv6 ? 40 : 20;
            int headerLength = withMss ? 24 : 20;
            byte[] packet = new byte[ipHeader + headerLength + payloadLength];
            if (ipv6) {
                packet[0] = 0x60;
                writeU16(packet, 4, headerLength + payloadLength);
                packet[6] = 6;
                packet[7] = 64;
                byte[] src = serverAddress.getAddress();
                byte[] dst = clientAddress.getAddress();
                System.arraycopy(src, 0, packet, 8, 16);
                System.arraycopy(dst, 0, packet, 24, 16);
            } else {
                packet[0] = 0x45;
                writeU16(packet, 2, packet.length);
                packet[4] = (byte) (0x5251 >> 8);
                packet[5] = (byte) 0x5251;
                packet[6] = 0x40;
                packet[8] = 64;
                packet[9] = 6;
                byte[] src = serverAddress.getAddress();
                byte[] dst = clientAddress.getAddress();
                System.arraycopy(src, 0, packet, 12, 4);
                System.arraycopy(dst, 0, packet, 16, 4);
            }
            int tcp = ipHeader;
            writeU16(packet, tcp, serverPort);
            writeU16(packet, tcp + 2, clientPort);
            writeU32(packet, tcp + 4, seq);
            writeU32(packet, tcp + 8, ack);
            packet[tcp + 12] = withMss ? (byte) (6 << 4) : (byte) (5 << 4);
            packet[tcp + 13] = (byte) flags;
            writeU16(packet, tcp + 14, 0xFFFF);
            writeU16(packet, tcp + 18, 0);
            if (withMss) {
                packet[tcp + 20] = 2;
                packet[tcp + 21] = 4;
                writeU16(packet, tcp + 22, MAX_MSS);
            }
            if (payloadLength > 0)
                System.arraycopy(payload, payloadOffset, packet, tcp + headerLength, payloadLength);
            if (!ipv6)
                writeU16(packet, 10, ipChecksum(packet, 0, 20));
            writeU16(packet, tcp + 16, transportChecksum(packet, ipHeader, ipv6, headerLength + payloadLength));
            writeTun(packet, packet.length);
        }

        @Override
        public synchronized void close() {
            if (closed) return;
            closed = true;
            notifyAll();
            closeSocket();
            tcpFlows.remove(key);
        }

        private void closeSocket() {
            Socket current = socket;
            socket = null;
            if (current != null) {
                try {
                    current.close();
                } catch (Throwable ignored) {}
            }
        }
    }

    private final class UdpFlow implements Closeable {

        private final String key;
        private final InetAddress clientAddress;
        private final int clientPort;
        private final InetAddress serverAddress;
        private final int serverPort;
        private final boolean ipv6;
        private final DatagramSocket socket;
        private volatile boolean closed;

        UdpFlow(String key, InetAddress clientAddress, int clientPort, InetAddress serverAddress, int serverPort, boolean ipv6) throws IOException {
            this.key = key;
            this.clientAddress = clientAddress;
            this.clientPort = clientPort;
            this.serverAddress = serverAddress;
            this.serverPort = serverPort;
            this.ipv6 = ipv6;
            this.socket = new DatagramSocket();
            try {
                service.protect(socket);
            } catch (Throwable ignored) {}
            Thread worker = new Thread(this::runWorker, "nearby-vpn-udp");
            worker.setDaemon(true);
            worker.start();
        }

        void onDatagram(byte[] packet, int offset, int length) {
            if (closed || length <= 0) return;
            try {
                socket.send(new DatagramPacket(packet, offset, length, serverAddress, serverPort));
            } catch (Throwable ignored) {
                close();
            }
        }

        private void runWorker() {
            byte[] buffer = new byte[64 * 1024];
            try {
                socket.setSoTimeout(UDP_TIMEOUT_MS);
                while (!closed) {
                    DatagramPacket response = new DatagramPacket(buffer, buffer.length);
                    try {
                        socket.receive(response);
                    } catch (SocketTimeoutException timeout) {
                        close();
                        return;
                    }
                    emit(buffer, response.getLength());
                }
            } catch (Throwable ignored) {}
            close();
        }

        private void emit(byte[] data, int length) {
            if (closed || length <= 0) return;
            int ipHeader = ipv6 ? 40 : 20;
            byte[] packet = new byte[ipHeader + 8 + length];
            if (ipv6) {
                packet[0] = 0x60;
                writeU16(packet, 4, 8 + length);
                packet[6] = 17;
                packet[7] = 64;
                byte[] src = serverAddress.getAddress();
                byte[] dst = clientAddress.getAddress();
                System.arraycopy(src, 0, packet, 8, 16);
                System.arraycopy(dst, 0, packet, 24, 16);
            } else {
                packet[0] = 0x45;
                writeU16(packet, 2, packet.length);
                packet[4] = (byte) (0x5252 >> 8);
                packet[5] = (byte) 0x5252;
                packet[6] = 0x40;
                packet[8] = 64;
                packet[9] = 17;
                byte[] src = serverAddress.getAddress();
                byte[] dst = clientAddress.getAddress();
                System.arraycopy(src, 0, packet, 12, 4);
                System.arraycopy(dst, 0, packet, 16, 4);
            }
            int udp = ipHeader;
            writeU16(packet, udp, serverPort);
            writeU16(packet, udp + 2, clientPort);
            writeU16(packet, udp + 4, 8 + length);
            System.arraycopy(data, 0, packet, udp + 8, length);
            if (!ipv6)
                writeU16(packet, 10, ipChecksum(packet, 0, 20));
            writeU16(packet, udp + 6, transportChecksum(packet, ipHeader, ipv6, 8 + length));
            writeTun(packet, packet.length);
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            try {
                socket.close();
            } catch (Throwable ignored) {}
            udpFlows.remove(key);
        }
    }

    private static int readU16(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    private static long readU32(byte[] data, int offset) {
        return (((long) readU16(data, offset) << 16) | readU16(data, offset + 2)) & 0xFFFFFFFFL;
    }

    private static void writeU16(byte[] data, int offset, int value) {
        data[offset] = (byte) (value >>> 8);
        data[offset + 1] = (byte) value;
    }

    private static void writeU32(byte[] data, int offset, long value) {
        writeU16(data, offset, (int) ((value >>> 16) & 0xFFFFL));
        writeU16(data, offset + 2, (int) (value & 0xFFFFL));
    }

    private static int ipChecksum(byte[] packet, int offset, int length) {
        int sum = sum16(packet, offset, length);
        while ((sum >>> 16) != 0)
            sum = (sum & 0xFFFF) + (sum >>> 16);
        return ~sum & 0xFFFF;
    }

    private static int transportChecksum(byte[] packet, int ipHeader, boolean ipv6, int length) {
        int sum;
        if (ipv6) {
            byte[] pseudo = new byte[40];
            System.arraycopy(packet, 8, pseudo, 0, 16);
            System.arraycopy(packet, 24, pseudo, 16, 16);
            pseudo[32] = (byte) ((length >>> 24) & 0xFF);
            pseudo[33] = (byte) ((length >>> 16) & 0xFF);
            pseudo[34] = (byte) ((length >>> 8) & 0xFF);
            pseudo[35] = (byte) (length & 0xFF);
            pseudo[39] = packet[6];
            sum = sum16(pseudo, 0, pseudo.length);
        } else {
            byte[] pseudo = new byte[12];
            System.arraycopy(packet, 12, pseudo, 0, 4);
            System.arraycopy(packet, 16, pseudo, 4, 4);
            pseudo[9] = packet[9];
            pseudo[10] = (byte) ((length >>> 8) & 0xFF);
            pseudo[11] = (byte) (length & 0xFF);
            sum = sum16(pseudo, 0, pseudo.length);
        }
        sum += sum16(packet, ipHeader, length);
        while ((sum >>> 16) != 0)
            sum = (sum & 0xFFFF) + (sum >>> 16);
        return ~sum & 0xFFFF;
    }

    private static int sum16(byte[] data, int offset, int length) {
        int sum = 0;
        int end = offset + length;
        for (int i = offset; i < end; i += 2) {
            int value = (data[i] & 0xFF) << 8;
            if (i + 1 < end)
                value |= data[i + 1] & 0xFF;
            sum += value;
        }
        return sum;
    }
}
