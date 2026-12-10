package com.rocom.nearby.net;

import com.rocom.nearby.entity.Badge;
import com.rocom.nearby.entity.NearbyEntity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class NearbyTracker {

    static final double BIND_RADIUS_CM = 1200;
    static final double SELF_TOKEN_RADIUS_CM = 80;
    static final int SELF_TOKEN_VOTES = 4;
    private static final long BLOODLINE_NIGHTMARE = 23L;
    private static final long BLOODLINE_STRANGE = 24L;
    private static final long VARIANT_SHINY = 1L;
    private static final long VARIANT_WILD_POLLUTION = 4L;
    private static final long VARIANT_COLORFUL = 8L;
    private static final long VARIANT_DRAGON_POLLUTION = 32L;

    private static final class Entry {

        final String key;
        final EntityRecord record;
        long movedAt;

        Entry(String key, EntityRecord record) {
            this.key = key;
            this.record = record;
        }
    }

    private final BattleTracker battle = new BattleTracker();
    private final LinkedHashMap<String, Entry> byId = new LinkedHashMap<>();
    private final HashMap<String, String> tokenToKey = new HashMap<>();
    private final HashMap<String, Integer> selfVotes = new HashMap<>();
    private String selfToken;
    private double selfX = Double.NaN;
    private double selfY = Double.NaN;
    private long battleEntityToken;
    private String battleEntryKey;

    void reset() {
        byId.clear();
        tokenToKey.clear();
        selfVotes.clear();
        selfToken = null;
        battle.reset();
        battleEntityToken = 0L;
        battleEntryKey = null;
    }

    void setSelfPosition(double worldX, double worldY) {
        if (Double.isFinite(worldX) && Double.isFinite(worldY)) {
            selfX = worldX;
            selfY = worldY;
        }
    }

    boolean consume(int opcode, byte[] plain, long now) {
        if (plain == null || plain.length == 0)
            return false;
        if (opcode == 330) {
            boolean changed = false;
            List<EntityRecord> records = EntityParser.parseSpawn(plain);
            for (int i = 0; i < records.size(); i++)
                changed |= upsert(records.get(i), now);
            return changed;
        }
        if (opcode == 1043 || opcode == 1044) {
            boolean changed = false;
            List<EntityRecord> records = EntityParser.parseBatch(plain);
            for (int i = 0; i < records.size(); i++)
                changed |= upsert(records.get(i), now);
            List<Long> departed = EntityParser.parseDeparted(plain);
            for (int i = 0; i < departed.size(); i++)
                changed |= removeByToken(departed.get(i));
            List<EntityParser.Move> moves = EntityParser.parseMoves(plain);
            for (int i = 0; i < moves.size(); i++)
                changed |= applyMove(moves.get(i), now);
            return changed;
        }
        return false;
    }

    List<NearbyEntity> snapshot(long now) {
        battle.expireIfStale(now);
        List<BattleUnit> enemies = battle.enemies();
        BattleUnit enemy = enemies.isEmpty() ? null : enemies.get(0);
        if (enemy == null) {
            battleEntityToken = 0L;
            battleEntryKey = null;
        }
        Entry fighting = enemy == null ? null : findBattleEntry(enemy);
        boolean hasSelf = Double.isFinite(selfX) && Double.isFinite(selfY);
        List<Entry> visible = new ArrayList<>();
        for (Entry entry : byId.values()) {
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
        String hex = Long.toHexString(token);
        boolean removed = false;
        String boundKey = tokenToKey.get(hex);
        if (boundKey != null) {
            Entry bound = byId.get(boundKey);
            if (bound != null && bound.record.token == token) {
                byId.remove(boundKey);
                dropTokens(boundKey);
                removed = true;
            }
            tokenToKey.remove(hex);
        }
        for (Iterator<Map.Entry<String, Entry>> iterator = byId.entrySet().iterator(); iterator.hasNext();) {
            Map.Entry<String, Entry> item = iterator.next();
            if (item.getValue().record.token != token)
                continue;
            iterator.remove();
            dropTokens(item.getKey());
            removed = true;
        }
        return removed;
    }

    boolean consumeBattle(int opcode, byte[] plain, long now) {
        boolean changed = battle.consume(opcode, plain, now);
        if (BattleTracker.carriesUnits(opcode)) {
            long token = BattleParser.parseSnapshotToken(plain);
            if (token != 0L && token != battleEntityToken) {
                battleEntityToken = token;
                battleEntryKey = null;
                changed = true;
            }
        }
        return changed;
    }

    private NearbyEntity toBattleEntity(BattleUnit unit) {
        String name = null;
        if (unit.speciesId > 0 && unit.speciesId <= Integer.MAX_VALUE)
            name = SpeciesNames.speciesLookup(unit.speciesId);
        if (name == null)
            name = SpeciesNames.speciesName(unit.speciesId);
        return new NearbyEntity(name, (int) unit.level, battleBadges(unit), unit.heightMeters(), unit.weightKg(), unit.voice, SpeciesSizes.heightPercentileForSpecies(unit.speciesId, unit.height), SpeciesSizes.weightPercentileForSpecies(unit.speciesId, unit.weight), Double.NaN, Double.NaN, true, unit.gender, unit.battleState, unit.battleOrder, battle.reverted(unit));
    }

    private static void addNatureBadge(List<Badge> out, long nature) {
        addBadge(out, Badge.nature(nature));
    }

    private List<Badge> battleBadges(BattleUnit unit) {
        List<Badge> out = new ArrayList<>(6);
        addNatureBadge(out, unit.nature);
        if (unit.bloodLine == BLOODLINE_NIGHTMARE && isPollution(unit.variant))
            addBadge(out, Badge.of(Badge.Kind.POLLUTION));
        if (unit.bloodLine == BLOODLINE_STRANGE)
            addBadge(out, Badge.of(Badge.Kind.STRANGE));
        if (unit.variant == VARIANT_SHINY)
            addBadge(out, Badge.of(Badge.Kind.SHINY));
        if (unit.variant == VARIANT_COLORFUL)
            addBadge(out, Badge.of(Badge.Kind.COLORFUL));
        addBloodlineBadge(out, unit.bloodLine);
        addSizeBadge(out, SpeciesSizes.weightPercentileForSpecies(unit.speciesId, unit.weight));
        addVoiceBadge(out, unit.voice);
        return out;
    }

    private static boolean isPollution(long variant) {
        return variant == VARIANT_WILD_POLLUTION || variant == VARIANT_DRAGON_POLLUTION;
    }

    private static void addBloodlineBadge(List<Badge> out, long bloodline) {
        addBadge(out, Badge.bloodline(bloodline));
    }

    private static void addBadge(List<Badge> out, Badge badge) {
        if (badge != null && !out.contains(badge))
            out.add(badge);
    }

    private Entry findBattleEntry(BattleUnit unit) {
        Entry bound = battleEntryKey == null ? null : byId.get(battleEntryKey);
        if (bound != null)
            return bound;
        battleEntryKey = null;
        Entry resolved = resolveBattleEntry(unit);
        battleEntryKey = resolved == null ? null : resolved.key;
        return resolved;
    }

    private Entry resolveBattleEntry(BattleUnit unit) {
        if (battleEntityToken != 0) {
            String boundKey = tokenToKey.get(Long.toHexString(battleEntityToken));
            if (boundKey != null) {
                Entry bound = byId.get(boundKey);
                if (bound != null)
                    return bound;
            }
            for (Entry candidate : byId.values()) {
                if (candidate.record.token == battleEntityToken)
                    return candidate;
            }
        }
        return null;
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
            return Long.compare(left.record.actorId, right.record.actorId);
        };
    }

    private double distanceMeters(EntityRecord record) {
        return Math.hypot(record.x - selfX, record.y - selfY) / 100.0;
    }

    private NearbyEntity toEntity(EntityRecord record) {
        String name = SpeciesNames.formName(record.cfgId);
        return new NearbyEntity(name, (int) record.level, badges(record), record.heightMeters(), record.weightKg(), record.hasVoice() ? record.voice : NearbyEntity.UNKNOWN, SpeciesSizes.heightPercentileForForm(record.cfgId, record.height), SpeciesSizes.weightPercentileForForm(record.cfgId, record.weight), record.x, record.y, false, 0L, 0L, 0L, false);
    }

    static List<Badge> badges(EntityRecord record) {
        List<Badge> out = mutationBadges(record.mutation, record.glassType);
        addSizeBadge(out, SpeciesSizes.weightPercentileForForm(record.cfgId, record.weight));
        addVoiceBadge(out, record.hasVoice() ? record.voice : 0L);
        return out;
    }

    private static List<Badge> mutationBadges(long mutation, long glassType) {
        List<Badge> out = new ArrayList<>(3);
        if (glassType != 0 || (mutation & 8L) != 0)
            out.add(Badge.of(Badge.Kind.COLORFUL));
        if ((mutation & 1L) != 0)
            out.add(Badge.of(Badge.Kind.SHINY));
        if ((mutation & 166L) != 0)
            out.add(Badge.of(Badge.Kind.POLLUTION));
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
        if (percentile >= SpeciesSizes.BIG_PERCENTILE)
            out.add(Badge.of(Badge.Kind.BIG));
        else if (percentile <= SpeciesSizes.SMALL_PERCENTILE)
            out.add(Badge.of(Badge.Kind.SMALL));
    }

    private boolean upsert(EntityRecord record, long now) {
        if (!isTrackable(record))
            return false;
        String key = keyOf(record);
        if (key == null)
            return false;
        if (record.token != 0)
            tokenToKey.put(Long.toHexString(record.token), key);
        Entry existing = byId.get(key);
        if (existing == null) {
            byId.put(key, new Entry(key, record));
            return true;
        }
        if (existing.record.cfgId != record.cfgId || existing.record.height != record.height || existing.record.weight != record.weight) {
            String variantKey = key + "#" + record.height + ":" + record.weight;
            Entry variant = byId.get(variantKey);
            if (variant != null) {
                setPosition(variant, record.x, record.y, record.z, now);
                return false;
            }
            byId.put(variantKey, new Entry(variantKey, record));
            return true;
        }
        if (existing.movedAt != 0)
            return false;
        return setPosition(existing, record.x, record.y, record.z, now);
    }

    private static boolean isTrackable(EntityRecord record) {
        if (record.height <= 0 || record.weight <= 0)
            return false;
        if (record.uniqueId == 0)
            return false;
        return ProtoScan.isWorldCoordinate(record.x) && ProtoScan.isWorldCoordinate(record.y);
    }

    private static String keyOf(EntityRecord record) {
        if (record.uniqueId != 0)
            return "u" + record.uniqueId;
        if (record.refreshId != 0)
            return "r" + record.cfgId + ":" + record.refreshId;
        return "c" + record.cfgId + ":" + Math.round(record.x / 1000.0) + ":" + Math.round(record.y / 1000.0);
    }

    private boolean applyMove(EntityParser.Move move, long now) {
        if (move.tokenHex.equals(selfToken))
            return false;
        String boundKey = tokenToKey.get(move.tokenHex);
        if (boundKey != null) {
            Entry bound = byId.get(boundKey);
            if (bound != null)
                return setPosition(bound, move.x, move.y, move.z, now);
            tokenToKey.remove(move.tokenHex);
        }
        if (voteSelfToken(move))
            return false;
        Entry nearest = nearestUnbound(move.x, move.y);
        if (nearest == null)
            return false;
        tokenToKey.put(move.tokenHex, nearest.key);
        return setPosition(nearest, move.x, move.y, move.z, now);
    }

    private boolean voteSelfToken(EntityParser.Move move) {
        if (selfToken != null)
            return false;
        if (!Double.isFinite(selfX) || !Double.isFinite(selfY))
            return false;
        double distance = Math.hypot(move.x - selfX, move.y - selfY);
        if (distance > SELF_TOKEN_RADIUS_CM) {
            selfVotes.remove(move.tokenHex);
            return false;
        }
        Integer seen = selfVotes.get(move.tokenHex);
        int votes = (seen == null ? 0 : seen) + 1;
        selfVotes.put(move.tokenHex, votes);
        if (votes >= SELF_TOKEN_VOTES)
            selfToken = move.tokenHex;
        return true;
    }

    private Entry nearestUnbound(double x, double y) {
        Set<String> bound = new HashSet<>(tokenToKey.values());
        Entry best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Entry entry : byId.values()) {
            if (bound.contains(entry.key))
                continue;
            double distance = Math.hypot(entry.record.x - x, entry.record.y - y);
            if (distance > BIND_RADIUS_CM || distance >= bestDistance)
                continue;
            bestDistance = distance;
            best = entry;
        }
        return best;
    }

    private boolean setPosition(Entry entry, double x, double y, double z, long now) {
        boolean changed = entry.record.x != x || entry.record.y != y;
        entry.record.x = x;
        entry.record.y = y;
        entry.record.z = z;
        if (changed)
            entry.movedAt = now;
        return changed;
    }

    private void dropTokens(String key) {
        for (Iterator<Map.Entry<String, String>> iterator = tokenToKey.entrySet().iterator(); iterator.hasNext();) {
            if (key.equals(iterator.next().getValue()))
                iterator.remove();
        }
    }
}
