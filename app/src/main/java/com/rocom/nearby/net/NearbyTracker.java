package com.rocom.nearby.net;

import com.rocom.nearby.entity.Badge;
import com.rocom.nearby.entity.NearbyEntity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class NearbyTracker {

    private static final long BLOODLINE_EXOTIC = 24L;
    private static final long VARIANT_CHROMATIC = 1L;
    private static final long VARIANT_WILD_CORRUPTED = 4L;
    private static final long VARIANT_PRISMATIC = 8L;
    private static final long VARIANT_CHROMATIC_PRISMATIC = 9L;
    private static final long VARIANT_DRAGON_CORRUPTED = 32L;

    private static final class Entry {

        final EntityRecord record;

        Entry(EntityRecord record) {
            this.record = record;
        }
    }

    private final BattleTracker battle = new BattleTracker();
    private final Map<Long, Entry> nearbyList = new LinkedHashMap<>();
    private double selfX = Double.NaN;
    private double selfY = Double.NaN;
    private long battleEntityToken;

    void reset() {
        nearbyList.clear();
        battle.reset();
        battleEntityToken = 0L;
    }

    void setSelfPosition(double worldX, double worldY) {
        if (Double.isFinite(worldX) && Double.isFinite(worldY)) {
            selfX = worldX;
            selfY = worldY;
        }
    }

    boolean consume(int opcode, byte[] plain) {
        if (plain == null || plain.length == 0)
            return false;
        if (opcode == 330) {
            boolean changed = false;
            List<EntityRecord> records = EntityParser.parseSpawn(plain);
            for (int i = 0; i < records.size(); i++)
                changed |= upsert(records.get(i));
            return changed;
        }
        if (opcode == 1043 || opcode == 1044) {
            boolean changed = false;
            List<EntityRecord> records = EntityParser.parseBatch(plain);
            for (int i = 0; i < records.size(); i++)
                changed |= upsert(records.get(i));
            List<Long> departed = EntityParser.parseDeparted(plain);
            for (int i = 0; i < departed.size(); i++)
                changed |= removeByToken(departed.get(i));
            return changed;
        }
        return false;
    }

    List<NearbyEntity> snapshot() {
        List<BattleUnit> enemies = battle.enemies();
        BattleUnit enemy = enemies.isEmpty() ? null : enemies.get(0);
        if (enemy == null)
            battleEntityToken = 0L;
        Entry fighting = battleEntityToken == 0L ? null : nearbyList.get(battleEntityToken);
        boolean hasSelf = Double.isFinite(selfX) && Double.isFinite(selfY);
        List<Entry> visible = new ArrayList<>(nearbyList.size());
        for (Entry entry : nearbyList.values()) {
            if (entry == fighting)
                continue;
            visible.add(entry);
        }
        Collections.sort(visible, order(hasSelf));
        List<NearbyEntity> out = new ArrayList<>(visible.size());
        for (int i = 0; i < visible.size(); i++)
            out.add(toEntity(visible.get(i).record));
        if (!enemies.isEmpty()) {
            List<NearbyEntity> cards = new ArrayList<>(enemies.size());
            for (int i = 0; i < enemies.size(); i++)
                cards.add(toBattleEntity(enemies.get(i)));
            out.addAll(0, cards);
        }
        return out;
    }

    private boolean removeByToken(long token) {
        if (token == 0L)
            return false;
        return nearbyList.remove(token) != null;
    }

    boolean consumeBattle(int opcode, byte[] plain) {
        boolean changed = battle.consume(opcode, plain);
        if (BattleTracker.carriesUnits(opcode)) {
            long token = BattleParser.parseSnapshotToken(plain);
            if (token != 0L && token != battleEntityToken) {
                battleEntityToken = token;
                changed = true;
            }
        }
        return changed;
    }

    private NearbyEntity toBattleEntity(BattleUnit unit) {
        ArrayParse arrays = ArrayParse.shared();
        String name = arrays.battleName(unit.baseConfId);
        return new NearbyEntity(name, (int) unit.level, battleBadges(unit), unit.heightMeters(), unit.weightKg(), unit.voice, arrays.battleHeightPercentile(unit.baseConfId, unit.height), arrays.battleWeightPercentile(unit.baseConfId, unit.weight), Double.NaN, Double.NaN, true, unit.gender, unit.battleState, unit.battleOrder, battle.reverted(unit));
    }

    private List<Badge> battleBadges(BattleUnit unit) {
        List<Badge> out = new ArrayList<>(6);
        addBadge(out, Badge.nature(unit.nature));
        if (unit.variant == VARIANT_WILD_CORRUPTED || unit.variant == VARIANT_DRAGON_CORRUPTED)
            addBadge(out, Badge.of(Badge.Kind.CORRUPTED));
        if (unit.bloodLine == BLOODLINE_EXOTIC)
            addBadge(out, Badge.of(Badge.Kind.EXOTIC));
        if (unit.variant == VARIANT_CHROMATIC)
            addBadge(out, Badge.of(Badge.Kind.CHROMATIC));
        if (unit.variant == VARIANT_PRISMATIC)
            addBadge(out, Badge.of(Badge.Kind.PRISMATIC));
        if (unit.variant == VARIANT_CHROMATIC_PRISMATIC)
            addBadge(out, Badge.of(Badge.Kind.CHROMATIC_PRISMATIC));
        addBadge(out, Badge.bloodline(unit.bloodLine));
        addSizeBadge(out, ArrayParse.shared().battleWeightPercentile(unit.baseConfId, unit.weight));
        addVoiceBadge(out, unit.voice);
        return out;
    }

    private static void addBadge(List<Badge> out, Badge badge) {
        if (badge != null && !out.contains(badge))
            out.add(badge);
    }

    private Comparator<Entry> order(final boolean hasSelf) {
        return (left, right) -> {
            int leftKinds = badges(left.record).size();
            int rightKinds = badges(right.record).size();
            if (leftKinds != rightKinds)
                return rightKinds - leftKinds;
            if (hasSelf) {
                int byDistance = Double.compare(distanceMeters(left.record), distanceMeters(right.record));
                if (byDistance != 0)
                    return byDistance;
            }
            return Long.compare(left.record.token, right.record.token);
        };
    }

    private double distanceMeters(EntityRecord record) {
        return Math.hypot(record.x - selfX, record.y - selfY) / 100.0;
    }

    private NearbyEntity toEntity(EntityRecord record) {
        ArrayParse arrays = ArrayParse.shared();
        String name = arrays.worldName(record.cfgId);
        return new NearbyEntity(name, (int) record.level, badges(record), record.heightMeters(), record.weightKg(), record.voice, arrays.worldHeightPercentile(record.cfgId, record.height), arrays.worldWeightPercentile(record.cfgId, record.weight), record.x, record.y, false, 0L, 0L, 0L, false);
    }

    static List<Badge> badges(EntityRecord record) {
        List<Badge> out = new ArrayList<>(3);
        if (record.variant == VARIANT_PRISMATIC)
            addBadge(out, Badge.of(Badge.Kind.PRISMATIC));
        if (record.variant == VARIANT_CHROMATIC)
            addBadge(out, Badge.of(Badge.Kind.CHROMATIC));
        if (record.variant == VARIANT_WILD_CORRUPTED)
            addBadge(out, Badge.of(Badge.Kind.CORRUPTED));
        if (record.variant == VARIANT_CHROMATIC_PRISMATIC)
            addBadge(out, Badge.of(Badge.Kind.CHROMATIC_PRISMATIC));
        addSizeBadge(out, ArrayParse.shared().worldWeightPercentile(record.cfgId, record.weight));
        addVoiceBadge(out, record.voice);
        return out;
    }

    private static void addVoiceBadge(List<Badge> out, long voice) {
        if (voice >= NearbyEntity.VOICE_HIGH)
            out.add(Badge.of(Badge.Kind.HIGH));
        else if (voice <= NearbyEntity.VOICE_LOW)
            out.add(Badge.of(Badge.Kind.LOW));
    }

    static void addSizeBadge(List<Badge> out, double percentile) {
        if (!Double.isFinite(percentile)) return;
        if (percentile >= ArrayParse.BIG_PERCENTILE)
            out.add(Badge.of(Badge.Kind.BIG));
        else if (percentile <= ArrayParse.SMALL_PERCENTILE)
            out.add(Badge.of(Badge.Kind.SMALL));
    }

    private boolean upsert(EntityRecord record) {
        long token = record.token;
        if (!isTrackable(record) || token == 0L)
            return false;
        Entry existing = nearbyList.get(token);
        if (existing == null) {
            nearbyList.put(token, new Entry(record));
            return true;
        }
        EntityRecord known = existing.record;
        if (known.cfgId != record.cfgId || known.height != record.height || known.weight != record.weight) {
            nearbyList.put(token, new Entry(record));
            return true;
        }
        return setPosition(existing, record.x, record.y, record.z);
    }

    private static boolean isTrackable(EntityRecord record) {
        if (record.height <= 0 || record.weight <= 0)
            return false;
        return ProtoScan.isWorldCoordinate(record.x) && ProtoScan.isWorldCoordinate(record.y);
    }

    private boolean setPosition(Entry entry, double x, double y, double z) {
        boolean changed = entry.record.x != x || entry.record.y != y;
        entry.record.x = x;
        entry.record.y = y;
        entry.record.z = z;
        return changed;
    }
}
