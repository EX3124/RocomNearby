package com.rocom.nearby.net;

import com.rocom.nearby.entity.NearbyEntity;
import com.rocom.nearby.entity.NearbyPlayer;

import java.util.Arrays;
import java.util.List;

final class GameSession {

    interface Listener {
        void onMapPosition(int sceneId, double x, double y);
        void onSceneChanged(int sceneId);
        void onEntities(List<NearbyEntity> entities);
        void onPlayers(List<NearbyPlayer> players);
    }

    private final Listener listener;
    private final GameCrypto crypto = new GameCrypto();
    private final NearbyTracker tracker = new NearbyTracker();
    private final NearbyPlayerTracker players = new NearbyPlayerTracker();
    private boolean keyVerified;
    private int sceneId;
    private double selfX = Double.NaN;
    private double selfY = Double.NaN;
    private long selfUid;

    GameSession(Listener listener) {
        this.listener = listener;
    }

    void processFrame(String direction, TgcpFramer.TgcpFrame frame) {
        int kind = frame.kind();
        if (kind == 0x1002) {
            if ("s2c".equals(direction) && frame.raw.length >= 39) {
                crypto.setKey(Arrays.copyOfRange(frame.raw, 23, 39));
                keyVerified = false;
            }
            return;
        }
        if (kind != 0x4013) return;
        int bodyOffset = frame.headerLength;
        int bodyLength = frame.bodyLength;
        if (bodyOffset < 0 || bodyLength <= 0 || bodyOffset + bodyLength > frame.raw.length) return;
        byte[] plain = crypto.decrypt(frame.raw, bodyOffset, bodyLength);
        if (plain == null) return;
        boolean marker = plain.length >= 6 && (plain[4] & 0xFF) == 0x55 && (plain[5] & 0xFF) == 0xAA;
        if ("s2c".equals(direction)) {
            if (!keyVerified) {
                if (!marker) {
                    crypto.reset();
                    return;
                }
                keyVerified = true;
            } else if (!marker) return;
        }
        int opcodeOffset = "s2c".equals(direction) ? 2 : 6;
        if (plain.length < opcodeOffset + 2) return;
        int opcode = ((plain[opcodeOffset] & 0xFF) << 8) | (plain[opcodeOffset + 1] & 0xFF);
        if (opcode == 330 || opcode == 1043 || opcode == 1044) {
            if (players.consume(opcode, plain))
                listener.onPlayers(players.snapshot());
            if (tracker.consume(opcode, plain))
                listener.onEntities(tracker.snapshot());
            return;
        }
        if (BattleTracker.handles(opcode)) {
            if (tracker.consumeBattle(opcode, plain))
                listener.onEntities(tracker.snapshot());
            return;
        }
        if ("c2s".equals(direction) && opcode == 307) {
            GameProto.Position position = GameProto.parseSelfMove(plain);
            if (position != null) {
                selfX = position.x;
                selfY = position.y;
                tracker.setSelfPosition(position.x, position.y);
                notifyIfReady();
            }
            return;
        }
        if (opcode == 5494) {
            if (selfUid == 0L)
                selfUid = GameProto.parseSelfUid(plain);
            return;
        }
        if (opcode == 742) {
            applyPairSync(plain);
            return;
        }
        if (opcode == 349) {
            GameProto.SceneChange change = GameProto.parseChangeScene(plain);
            if (change != null)
                applySceneChange(change.sceneId, change.position);
            return;
        }
        if (opcode == 348) {
            GameProto.Teleport teleport = GameProto.parseTeleport(plain);
            if (teleport != null)
                applySceneChange(teleport.sceneId, teleport.position);
            return;
        }
        if (opcode == 338) {
            int newScene = GameProto.parseEnterScene(plain);
            if (newScene != 0) {
                sceneId = newScene;
                tracker.reset();
                players.reset();
                selfX = Double.NaN;
                selfY = Double.NaN;
                listener.onSceneChanged(sceneId);
            }
        }
    }

    private void applyPairSync(byte[] plain) {
        List<GameProto.Partner> partners = GameProto.parsePairSync(plain);
        boolean changed = false;
        for (int i = 0; i < partners.size(); i++) {
            GameProto.Partner partner = partners.get(i);
            if (selfUid != 0L && partner.uid == selfUid) {
                selfX = partner.position.x;
                selfY = partner.position.y;
                tracker.setSelfPosition(selfX, selfY);
                continue;
            }
            if (players.setPosition(partner.uid, partner.position.x, partner.position.y, partner.position.z))
                changed = true;
        }
        if (changed)
            listener.onPlayers(players.snapshot());
        notifyIfReady();
    }

    private void applySceneChange(int newScene, GameProto.Position position) {
        boolean changed = newScene != 0 && newScene != sceneId;
        if (newScene != 0)
            sceneId = newScene;
        tracker.reset();
        players.reset();
        if (position != null) {
            selfX = position.x;
            selfY = position.y;
            tracker.setSelfPosition(position.x, position.y);
        } else if (changed) {
            selfX = Double.NaN;
            selfY = Double.NaN;
        }
        listener.onPlayers(players.snapshot());
        if (changed)
            listener.onSceneChanged(sceneId);
        notifyIfReady();
    }

    private void notifyIfReady() {
        if (sceneId == 0 || !Double.isFinite(selfX) || !Double.isFinite(selfY)) return;
        listener.onMapPosition(sceneId, selfX, selfY);
    }
}
