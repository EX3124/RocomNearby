package com.rocom.nearby.net;

import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class PlayerParser {

    static final long KIND_PLAYER = 1L;
    private static final int MAX_DEPTH = 14;
    private static final int MAX_NICKNAME_BYTES = 48;

    static final class Entry {

        final long uid;
        final String nickname;
        final long type;

        Entry(long uid, String nickname, long type) {
            this.uid = uid;
            this.nickname = nickname;
            this.type = type;
        }
    }

    static final class Body {

        final long uid;
        final String nickname;
        final long level;
        final long gender;
        final long token;
        final boolean hasPosition;
        final double x;
        final double y;
        final double z;

        Body(long uid, String nickname, long level, long gender, long token, boolean hasPosition, double x, double y, double z) {
            this.uid = uid;
            this.nickname = nickname;
            this.level = level;
            this.gender = gender;
            this.token = token;
            this.hasPosition = hasPosition;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    static List<Entry> parseRoster(byte[] plain) {
        List<ProtoScan.Field> fields = rootFields(plain);
        if (fields == null || fields.isEmpty())
            return new ArrayList<>();
        List<Entry> best = new ArrayList<>();
        collectRoster(plain, fields, 0, best, new int[]{0});
        return best;
    }

    static List<Body> parseBodies(byte[] plain) {
        List<ProtoScan.Field> fields = rootFields(plain);
        if (fields == null || fields.isEmpty())
            return new ArrayList<>();
        Map<Long, Body> bodies = new LinkedHashMap<>();
        collectBodies(plain, fields, 0, bodies);
        return new ArrayList<>(bodies.values());
    }

    private static List<ProtoScan.Field> rootFields(byte[] plain) {
        int start = ProtoScan.findMessageStart(plain);
        if (start < 0)
            start = 0;
        if (start >= plain.length)
            return null;
        return ProtoScan.scan(plain, start, plain.length);
    }

    private static void collectRoster(byte[] buf, List<ProtoScan.Field> fields, int depth, List<Entry> best, int[] bestDepth) {
        if (depth > MAX_DEPTH) return;
        Map<Integer, List<ProtoScan.Field>> groups = new LinkedHashMap<>();
        for (int i = 0; i < fields.size(); i++) {
            ProtoScan.Field field = fields.get(i);
            if (field.wire != ProtoScan.WIRE_LENGTH)
                continue;
            List<ProtoScan.Field> group = groups.get(field.number);
            if (group == null) {
                group = new ArrayList<>();
                groups.put(field.number, group);
            }
            group.add(field);
        }
        for (List<ProtoScan.Field> group : groups.values()) {
            if (group.size() < 2 || group.size() <= best.size())
                continue;
            List<Entry> parsed = new ArrayList<>(group.size());
            boolean ok = true;
            for (int i = 0; i < group.size(); i++) {
                Entry entry = entryAt(buf, group.get(i));
                if (entry == null) {
                    ok = false;
                    break;
                }
                parsed.add(entry);
            }
            if (!ok)
                continue;
            best.clear();
            best.addAll(parsed);
            bestDepth[0] = depth;
        }
        for (int i = 0; i < fields.size(); i++) {
            ProtoScan.Field field = fields.get(i);
            if (field.wire != ProtoScan.WIRE_LENGTH)
                continue;
            List<ProtoScan.Field> children = ProtoScan.scan(buf, field.valueStart, field.valueEnd);
            if (!children.isEmpty())
                collectRoster(buf, children, depth + 1, best, bestDepth);
        }
    }

    private static Entry entryAt(byte[] buf, ProtoScan.Field field) {
        List<ProtoScan.Field> children = ProtoScan.scan(buf, field.valueStart, field.valueEnd);
        if (children.size() != 3)
            return null;
        ProtoScan.Field uid = ProtoScan.first(children, 1, ProtoScan.WIRE_VARINT);
        ProtoScan.Field name = ProtoScan.first(children, 2, ProtoScan.WIRE_LENGTH);
        ProtoScan.Field type = ProtoScan.first(children, 3, ProtoScan.WIRE_VARINT);
        if (uid == null || name == null || type == null)
            return null;
        if (uid.varint <= 0L)
            return null;
        String nickname = text(buf, name);
        if (nickname == null)
            return null;
        return new Entry(uid.varint, nickname, type.varint);
    }

    static final class Motion {

        final long token;
        final double x;
        final double y;
        final double z;

        Motion(long token, double x, double y, double z) {
            this.token = token;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    static List<Motion> parseMotions(byte[] plain) {
        if (plain == null || plain.length < 16)
            return new ArrayList<>();
        int start = ProtoScan.findMessageStart(plain);
        if (start < 0)
            return new ArrayList<>();
        List<ProtoScan.Field> root = ProtoScan.scan(plain, start, plain.length);
        ProtoScan.Field bucket = ProtoScan.first(root, 1, ProtoScan.WIRE_LENGTH);
        if (bucket == null)
            return new ArrayList<>();
        List<ProtoScan.Field> updates = ProtoScan.scan(plain, bucket.valueStart, bucket.valueEnd);
        List<Motion> out = null;
        for (int i = 0; i < updates.size(); i++) {
            ProtoScan.Field update = updates.get(i);
            if (update.number != 11 || update.wire != ProtoScan.WIRE_LENGTH)
                continue;
            List<ProtoScan.Field> record = ProtoScan.scan(plain, update.valueStart, update.valueEnd);
            ProtoScan.Field token = ProtoScan.first(record, 1, ProtoScan.WIRE_VARINT);
            ProtoScan.Field position = ProtoScan.first(record, 3, ProtoScan.WIRE_LENGTH);
            if (token == null || token.varint == 0L || position == null)
                continue;
            double[] xyz = ProtoScan.strictPosition(plain, position.valueStart, position.valueEnd);
            if (xyz == null)
                continue;
            if (out == null)
                out = new ArrayList<>(4);
            out.add(new Motion(token.varint, xyz[0], xyz[1], xyz[2]));
        }
        return out == null ? new ArrayList<>() : out;
    }

    private static void collectBodies(byte[] buf, List<ProtoScan.Field> fields, int depth, Map<Long, Body> out) {
        if (depth > MAX_DEPTH) return;
        Body body = bodyAt(buf, fields);
        if (body != null) {
            out.put(body.uid, body);
            return;
        }
        for (int i = 0; i < fields.size(); i++) {
            ProtoScan.Field field = fields.get(i);
            if (field.wire != ProtoScan.WIRE_LENGTH)
                continue;
            List<ProtoScan.Field> children = ProtoScan.scan(buf, field.valueStart, field.valueEnd);
            if (!children.isEmpty())
                collectBodies(buf, children, depth + 1, out);
        }
    }

    private static Body bodyAt(byte[] buf, List<ProtoScan.Field> fields) {
        ProtoScan.Field kind = ProtoScan.first(fields, 1, ProtoScan.WIRE_VARINT);
        if (kind == null || kind.varint != KIND_PLAYER)
            return null;
        ProtoScan.Field uid = ProtoScan.first(fields, 3, ProtoScan.WIRE_VARINT);
        if (uid == null || uid.varint < 0L)
            return null;
        ProtoScan.Field name = ProtoScan.first(fields, 12, ProtoScan.WIRE_LENGTH);
        if (name == null)
            return null;
        String nickname = text(buf, name);
        if (nickname == null)
            return null;
        ProtoScan.Field level = ProtoScan.first(fields, 11, ProtoScan.WIRE_VARINT);
        if (level == null || level.varint < 0L)
            return null;
        ProtoScan.Field gender = ProtoScan.first(fields, 13, ProtoScan.WIRE_VARINT);
        if (gender == null)
            return null;
        ProtoScan.Field token = ProtoScan.first(fields, 2, ProtoScan.WIRE_VARINT);
        long tokenValue = token != null ? token.varint : 0L;
        boolean hasPosition = false;
        double x = Double.NaN;
        double y = Double.NaN;
        double z = Double.NaN;
        ProtoScan.Field positionContainer = ProtoScan.first(fields, 8, ProtoScan.WIRE_LENGTH);
        if (positionContainer != null) {
            ProtoScan.Field coordinates = ProtoScan.firstChild(buf, positionContainer, 1);
            if (coordinates != null) {
                List<ProtoScan.Field> axes = ProtoScan.scan(buf, coordinates.valueStart, coordinates.valueEnd);
                if (axes.size() >= 2 && axes.size() <= 4) {
                    boolean allVarint = true;
                    double[] values = new double[3];
                    for (int i = 0; i < axes.size(); i++) {
                        ProtoScan.Field axis = axes.get(i);
                        if (axis.wire != ProtoScan.WIRE_VARINT || axis.number < 1 || axis.number > 3) {
                            allVarint = false;
                            break;
                        }
                        values[axis.number - 1] = axis.varint;
                    }
                    if (allVarint) {
                        hasPosition = true;
                        x = values[0];
                        y = values[1];
                        z = values[2];
                    }
                }
            }
        }
        return new Body(uid.varint, nickname, level.varint, gender.varint, tokenValue, hasPosition, x, y, z);
    }

    private static String text(byte[] buf, ProtoScan.Field field) {
        int length = field.valueEnd - field.valueStart;
        if (length < 1 || length > MAX_NICKNAME_BYTES)
            return null;
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        String value;
        try {
            value = decoder.decode(java.nio.ByteBuffer.wrap(buf, field.valueStart, length)).toString();
        } catch (Throwable ignored) {
            return null;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c == 0x7F)
                return null;
        }
        return value;
    }
}
