package com.rocom.nearby.net;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class GameProto {

    static final class Position {

        final double x;
        final double y;
        final double z;

        Position(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    static final class Teleport {

        final int sceneId;
        final Position position;

        Teleport(int sceneId, Position position) {
            this.sceneId = sceneId;
            this.position = position;
        }
    }

    static final class SceneChange {

        final int sceneId;
        final Position position;

        SceneChange(int sceneId, Position position) {
            this.sceneId = sceneId;
            this.position = position;
        }
    }

    static final class Partner {

        final long uid;
        final Position position;

        Partner(long uid, Position position) {
            this.uid = uid;
            this.position = position;
        }
    }

    private static final class Field {

        final int number;
        final int wireType;
        final long value;
        final byte[] bytes;

        Field(int number, int wireType, long value, byte[] bytes) {
            this.number = number;
            this.wireType = wireType;
            this.value = value;
            this.bytes = bytes;
        }
    }

    private static final class Scan {

        final List<Field> fields;
        final int consumed;

        Scan(List<Field> fields, int consumed) {
            this.fields = fields;
            this.consumed = consumed;
        }
    }

    static Position parseSelfMove(byte[] plaintext) {
        if (plaintext == null || plaintext.length <= 16)
            return null;
        List<ProtoScan.Field> root = ProtoScan.scan(plaintext, 14, plaintext.length);
        ProtoScan.Field field = ProtoScan.first(root, 2, ProtoScan.WIRE_LENGTH);
        if (field == null)
            return null;
        double[] position = ProtoScan.strictPosition(plaintext, field.valueStart, field.valueEnd);
        return position == null ? null : new Position(position[0], position[1], position[2]);
    }

    static long parseSelfUid(byte[] plaintext) {
        if (plaintext == null || plaintext.length < 16)
            return 0L;
        Scan scan = scan(plaintext, 10, plaintext.length, 400);
        for (Field field : scan.fields) {
            if (field.number != 2 || field.wireType != 2 || field.bytes == null)
                continue;
            Scan body = scan(field.bytes, 0, field.bytes.length, 400);
            for (Field child : body.fields) {
                if (child.number == 1 && child.wireType == 0 && child.value > 0L)
                    return child.value;
            }
        }
        return 0L;
    }

    static Teleport parseTeleport(byte[] plaintext) {
        if (plaintext == null || plaintext.length < 14)
            return null;
        Scan scan = scan(plaintext, 10, plaintext.length, 400);
        if (scan.fields.isEmpty())
            return null;
        Long sceneValue = null;
        byte[] positionBytes = null;
        for (Field field : scan.fields) {
            if (field.wireType == 0) {
                if (field.number == 12)
                    sceneValue = field.value;
            } else if (field.wireType == 2 && field.number == 14)
                positionBytes = field.bytes;
        }
        if (sceneValue == null || sceneValue == 0L)
            return null;
        Position position = positionBytes == null ? null : parseTeleportPosition(positionBytes);
        return new Teleport(sceneValue.intValue(), position);
    }

    static SceneChange parseChangeScene(byte[] plaintext) {
        if (plaintext == null || plaintext.length < 14)
            return null;
        Scan scan = scan(plaintext, 10, plaintext.length, 400);
        if (scan.fields.isEmpty())
            return null;
        Long sceneValue = null;
        byte[] positionBytes = null;
        for (Field field : scan.fields) {
            if (field.wireType == 0) {
                if (field.number == 12)
                    sceneValue = field.value;
            } else if (field.wireType == 2 && field.number == 14)
                positionBytes = field.bytes;
        }
        if (sceneValue == null || sceneValue == 0L)
            return null;
        Position position = positionBytes == null ? null : parseTeleportPosition(positionBytes);
        return new SceneChange(sceneValue.intValue(), position);
    }

    static int parseEnterScene(byte[] plaintext) {
        if (plaintext == null || plaintext.length < 14)
            return 0;
        int base = 10;
        int bestScene = 0;
        int bestScore = Integer.MIN_VALUE;
        for (int extra = 0; extra <= 16 && base + extra < plaintext.length; extra++) {
            Scan scan = scan(plaintext, base + extra, plaintext.length, 300);
            if (scan.fields.isEmpty())
                continue;
            int sceneId = 0;
            boolean hasCfg = false;
            for (Field field : scan.fields) {
                if (field.wireType != 0)
                    continue;
                if (field.number == 3)
                    sceneId = (int) field.value;
                else if (field.number == 2)
                    hasCfg = true;
            }
            if (sceneId == 0)
                continue;
            int score = scan.fields.size() + (hasCfg ? 20 : 0);
            if (score > bestScore) {
                bestScore = score;
                bestScene = sceneId;
            }
        }
        return bestScene;
    }

    static List<Partner> parsePairSync(byte[] plaintext) {
        List<Partner> partners = new ArrayList<>();
        if (plaintext == null || plaintext.length <= 16)
            return partners;
        for (ProtoScan.Field entry : ProtoScan.scan(plaintext, 10, plaintext.length)) {
            if (entry.number != 1 || entry.wire != ProtoScan.WIRE_LENGTH)
                continue;
            byte[] body = Arrays.copyOfRange(plaintext, entry.valueStart, entry.valueEnd);
            long uid = ProtoScan.varintValue(body, 0, body.length, 1, 0L);
            if (uid <= 0L)
                continue;
            ProtoScan.Field field = ProtoScan.first(ProtoScan.scan(body, 0, body.length), 3, ProtoScan.WIRE_LENGTH);
            if (field == null)
                continue;
            byte[] container = Arrays.copyOfRange(body, field.valueStart, field.valueEnd);
            Position position = parseTeleportPosition(container);
            if (position == null || !ProtoScan.isWorldCoordinate(position.x) || !ProtoScan.isWorldCoordinate(position.y))
                continue;
            partners.add(new Partner(uid, position));
        }
        return partners;
    }

    private static Position parseTeleportPosition(byte[] data) {
        if (data == null || data.length == 0)
            return null;
        Scan scan = scan(data, 0, data.length, 300);
        for (Field field : scan.fields) {
            if (field.wireType == 2 && field.number == 1) {
                Position position = parseCoordinate(field.bytes);
                if (position != null)
                    return position;
            }
        }
        return parseCoordinate(data);
    }

    private static Position parseCoordinate(byte[] data) {
        if (data == null || data.length < 2)
            return null;
        Scan scan = scan(data, 0, data.length, 20000);
        if (scan.fields.isEmpty())
            return null;
        Long x = null;
        Long y = null;
        long z = 0;
        for (Field field : scan.fields) {
            if (field.wireType != 0)
                return null;
            if (field.number == 1)
                x = field.value;
            else if (field.number == 2)
                y = field.value;
            else if (field.number == 3)
                z = field.value;
        }
        if (x == null || y == null)
            return null;
        double dx = signed(x);
        double dy = signed(y);
        if (dx == 0 && dy == 0)
            return null;
        return new Position(dx, dy, signed(z));
    }

    private static Scan scan(byte[] data, int offset, int end, int maxFieldNumber) {
        List<Field> fields = new ArrayList<>();
        if (data == null || offset < 0 || end > data.length || offset >= end)
            return new Scan(fields, 0);
        int position = offset;
        int count = 0;
        while (position < end && count < 400) {
            count++;
            long[] tag = readVarint(data, position, end);
            if (tag == null)
                break;
            int tagValue = (int) tag[0];
            int fieldNumber = tagValue >>> 3;
            int wireType = tagValue & 7;
            if (fieldNumber <= 0 || fieldNumber > maxFieldNumber || wireType == 3 || wireType == 4 || wireType > 5)
                break;
            position = (int) tag[1];
            if (wireType == 0) {
                long[] value = readVarint(data, position, end);
                if (value == null)
                    break;
                fields.add(new Field(fieldNumber, wireType, value[0], null));
                position = (int) value[1];
            } else if (wireType == 1) {
                if (position + 8 > end)
                    break;
                fields.add(new Field(fieldNumber, wireType, 0, null));
                position += 8;
            } else if (wireType == 5) {
                if (position + 4 > end)
                    break;
                fields.add(new Field(fieldNumber, wireType, 0, null));
                position += 4;
            } else {
                long[] lengthValue = readVarint(data, position, end);
                if (lengthValue == null)
                    break;
                int length = (int) lengthValue[0];
                int start = (int) lengthValue[1];
                if (length < 0 || start + length > end)
                    break;
                byte[] bytes = new byte[length];
                System.arraycopy(data, start, bytes, 0, length);
                fields.add(new Field(fieldNumber, wireType, 0, bytes));
                position = start + length;
            }
        }
        return new Scan(fields, position - offset);
    }

    private static long[] readVarint(byte[] data, int offset, int end) {
        long value = 0;
        int shift = 0;
        int position = offset;
        while (position < end && shift < 64) {
            int b = data[position++] & 0xFF;
            value |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0)
                return new long[]{value, position};
            shift += 7;
        }
        return null;
    }

    private static double signed(long value) {
        return (double) value;
    }
}
