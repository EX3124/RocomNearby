package com.rocom.nearby.net;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class EntityParser {

    static List<EntityRecord> parseSpawn(byte[] plain) {
        int start = ProtoScan.findMessageStart(plain);
        if (start < 0)
            return Collections.emptyList();
        List<EntityRecord> out = new ArrayList<>();
        List<ProtoScan.Field> fields = ProtoScan.scan(plain, start, plain.length);
        for (int i = 0; i < fields.size(); i++) {
            ProtoScan.Field field = fields.get(i);
            if (field.number == 7 && field.wire == ProtoScan.WIRE_LENGTH) {
                EntityRecord record = parseEntity(plain, field.valueStart, field.valueEnd);
                if (record != null)
                    out.add(record);
            }
        }
        return out;
    }

    static List<EntityRecord> parseBatch(byte[] plain) {
        int start = ProtoScan.findMessageStart(plain);
        if (start < 0)
            return Collections.emptyList();
        List<EntityRecord> out = new ArrayList<>();
        List<ProtoScan.Field> top = ProtoScan.scan(plain, start, plain.length);
        for (int i = 0; i < top.size(); i++) {
            ProtoScan.Field wrapper = top.get(i);
            if (wrapper.number != 1 || wrapper.wire != ProtoScan.WIRE_LENGTH)
                continue;
            List<ProtoScan.Field> buckets = ProtoScan.scan(plain, wrapper.valueStart, wrapper.valueEnd);
            for (int j = 0; j < buckets.size(); j++) {
                ProtoScan.Field bucket = buckets.get(j);
                if (bucket.wire != ProtoScan.WIRE_LENGTH)
                    continue;
                List<ProtoScan.Field> holders = ProtoScan.scan(plain, bucket.valueStart, bucket.valueEnd);
                for (int k = 0; k < holders.size(); k++) {
                    ProtoScan.Field holder = holders.get(k);
                    if (holder.number != 1 || holder.wire != ProtoScan.WIRE_LENGTH)
                        continue;
                    EntityRecord record = parseEntity(plain, holder.valueStart, holder.valueEnd);
                    if (record != null)
                        out.add(record);
                }
            }
        }
        return out;
    }

    static EntityRecord parseEntity(byte[] buf, int start, int end) {
        List<ProtoScan.Field> fields = ProtoScan.scan(buf, start, end);
        int containerStart = start;
        int containerEnd = end;
        ProtoScan.Field wrapper = ProtoScan.first(fields, 11, ProtoScan.WIRE_LENGTH);
        if (wrapper != null) {
            containerStart = wrapper.valueStart;
            containerEnd = wrapper.valueEnd;
            fields = ProtoScan.scan(buf, containerStart, containerEnd);
        }
        ProtoScan.Field data = ProtoScan.first(fields, 3, ProtoScan.WIRE_LENGTH);
        if (data == null)
            return null;
        ProtoScan.Field actorInfo = ProtoScan.first(fields, 1, ProtoScan.WIRE_LENGTH);
        ProtoScan.Field positionContainer = ProtoScan.firstChild(buf, actorInfo, 8);
        ProtoScan.Field coordinates = ProtoScan.firstChild(buf, positionContainer, 1);
        long level = actorInfo == null ? 0L : ProtoScan.varintValue(buf, actorInfo.valueStart, actorInfo.valueEnd, 11, 0L);
        long token = actorInfo == null ? 0L : ProtoScan.varintValue(buf, actorInfo.valueStart, actorInfo.valueEnd, 2, 0L);
        long cfgId = ProtoScan.varintValue(buf, data.valueStart, data.valueEnd, 1, 0L);
        long height = ProtoScan.varintValue(buf, data.valueStart, data.valueEnd, 11, 0L);
        long weight = ProtoScan.varintValue(buf, data.valueStart, data.valueEnd, 12, 0L);
        long variant = ProtoScan.varintValue(buf, data.valueStart, data.valueEnd, 14, 0L);
        long voice = ProtoScan.varintValue(buf, data.valueStart, data.valueEnd, 31, EntityRecord.NO_VOICE);
        double x = 0;
        double y = 0;
        double z = 0;
        if (coordinates != null) {
            double[] position = ProtoScan.position(buf, coordinates.valueStart, coordinates.valueEnd);
            if (position != null) {
                x = position[0];
                y = position[1];
                z = position[2];
            }
        }
        return new EntityRecord(token, cfgId, level, height, weight, variant, voice, x, y, z);
    }

    static List<Long> parseDeparted(byte[] plain) {
        if (plain == null || plain.length < 16)
            return Collections.emptyList();
        int start = ProtoScan.findMessageStart(plain);
        if (start < 0)
            return Collections.emptyList();
        List<Long> out = new ArrayList<>();
        List<ProtoScan.Field> top = ProtoScan.scan(plain, start, plain.length);
        for (int i = 0; i < top.size(); i++) {
            ProtoScan.Field wrapper = top.get(i);
            if (wrapper.number != 1 || wrapper.wire != ProtoScan.WIRE_LENGTH)
                continue;
            List<ProtoScan.Field> children = ProtoScan.scan(plain, wrapper.valueStart, wrapper.valueEnd);
            for (int j = 0; j < children.size(); j++) {
                ProtoScan.Field child = children.get(j);
                if (child.wire != ProtoScan.WIRE_LENGTH)
                    continue;
                List<ProtoScan.Field> body = ProtoScan.scan(plain, child.valueStart, child.valueEnd);
                if (body.size() != 1 || body.get(0).number != 1 || body.get(0).wire != ProtoScan.WIRE_VARINT)
                    continue;
                long token = body.get(0).varint;
                if (token != 0L)
                    out.add(token);
            }
        }
        return out;
    }
}
