package com.rocom.nearby.net;

import com.rocom.nearby.entity.NearbyPlayer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class NearbyPlayerTracker {

    private static final class Entry {

        final long uid;
        String nickname;
        long level;
        long gender;
        long token;
        double x = Double.NaN;
        double y = Double.NaN;
        double z = Double.NaN;
        boolean hasPosition;

        Entry(long uid) {
            this.uid = uid;
        }
    }

    private final Map<Long, Entry> players = new LinkedHashMap<>();
    private final Set<Long> roster = new HashSet<>();

    boolean consume(int opcode, byte[] plain) {
        if (opcode != 1044 && opcode != 330)
            return false;
        boolean changed = false;
        List<PlayerParser.Entry> entries = PlayerParser.parseRoster(plain);
        if (!entries.isEmpty()) {
            List<PlayerParser.Entry> listed = new ArrayList<>();
            Set<Long> next = new HashSet<>();
            for (int i = 0; i < entries.size(); i++) {
                PlayerParser.Entry entry = entries.get(i);
                next.add(entry.uid);
                listed.add(entry);
            }
            if (!next.isEmpty()) {
                roster.clear();
                roster.addAll(next);
                changed |= dropUnlisted();
                for (int i = 0; i < listed.size(); i++) {
                    PlayerParser.Entry entry = listed.get(i);
                    Entry target = entry(entry.uid);
                    target.nickname = entry.nickname;
                    changed = true;
                }
            }
        }
        List<PlayerParser.Body> bodies = PlayerParser.parseBodies(plain);
        for (int i = 0; i < bodies.size(); i++) {
            PlayerParser.Body body = bodies.get(i);
            Entry target = entry(body.uid);
            target.nickname = body.nickname;
            target.level = body.level;
            if (body.gender > 0L)
                target.gender = body.gender;
            if (body.token != 0L)
                target.token = body.token;
            if (body.hasPosition) {
                target.hasPosition = true;
                target.x = body.x;
                target.y = body.y;
                target.z = body.z;
            }
            changed = true;
        }
        List<PlayerParser.Motion> motions = PlayerParser.parseMotions(plain);
        for (int i = 0; i < motions.size(); i++)
            changed |= applyMotion(motions.get(i));
        List<Long> departed = EntityParser.parseDeparted(plain);
        for (int i = 0; i < departed.size(); i++)
            changed |= forget(departed.get(i));
        return changed;
    }

    List<NearbyPlayer> snapshot() {
        if (players.isEmpty())
            return Collections.emptyList();
        List<NearbyPlayer> result = new ArrayList<>(players.size());
        for (Entry entry : players.values()) {
            if (!entry.hasPosition)
                continue;
            result.add(new NearbyPlayer(entry.uid, entry.nickname, (int) Math.min(entry.level, Integer.MAX_VALUE), (int) entry.gender, entry.x, entry.y, entry.z));
        }
        return Collections.unmodifiableList(result);
    }

    void reset() {
        players.clear();
        roster.clear();
    }

    private Entry entry(long uid) {
        Entry entry = players.get(uid);
        if (entry == null) {
            entry = new Entry(uid);
            players.put(uid, entry);
        }
        return entry;
    }

    private boolean dropUnlisted() {
        boolean changed = false;
        for (Iterator<Map.Entry<Long, Entry>> iterator = players.entrySet().iterator(); iterator.hasNext(); ) {
            Map.Entry<Long, Entry> next = iterator.next();
            if (roster.contains(next.getKey()))
                continue;
            iterator.remove();
            changed = true;
        }
        return changed;
    }

    boolean setPosition(long uid, double x, double y, double z) {
        Entry entry = players.get(uid);
        if (entry == null)
            return false;
        entry.hasPosition = true;
        entry.x = x;
        entry.y = y;
        entry.z = z;
        return true;
    }

    private boolean applyMotion(PlayerParser.Motion motion) {
        for (Entry entry : players.values()) {
            if (entry.token != motion.token)
                continue;
            if (entry.hasPosition && entry.x == motion.x && entry.y == motion.y && entry.z == motion.z)
                return false;
            entry.hasPosition = true;
            entry.x = motion.x;
            entry.y = motion.y;
            entry.z = motion.z;
            return true;
        }
        return false;
    }

    private boolean forget(long token) {
        for (Iterator<Map.Entry<Long, Entry>> iterator = players.entrySet().iterator(); iterator.hasNext(); ) {
            Map.Entry<Long, Entry> next = iterator.next();
            Entry entry = next.getValue();
            if (entry.token != token)
                continue;
            iterator.remove();
            roster.remove(entry.uid);
            return true;
        }
        return false;
    }
}
