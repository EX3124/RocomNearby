package com.rocom.nearby.net;

import android.content.Context;
import android.content.res.Resources;

import com.rocom.nearby.R;
import com.rocom.nearby.entity.NearbyEntity;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public final class ArrayParse {

    public static final double BIG_PERCENTILE = NearbyEntity.WEIGHT_PERCENTILE_BIG;
    public static final double SMALL_PERCENTILE = NearbyEntity.WEIGHT_PERCENTILE_SMALL;
    private static final int WEIGHT_MIN = 0;
    private static final int WEIGHT_MAX = 1;
    private static final int HEIGHT_MIN = 2;
    private static final int HEIGHT_MAX = 3;
    private static final ArrayParse EMPTY = new ArrayParse();
    private static volatile ArrayParse loaded;
    private final Map<Integer, String> namesByCfgId = new HashMap<>();
    private final Map<Integer, String> namesByBaseConfId = new HashMap<>();
    private final Map<Integer, double[]> rangesByCfgId = new HashMap<>();
    private final Map<Integer, double[]> rangesByBaseConfId = new HashMap<>();

    private ArrayParse() {
    }

    public static void load(Context context) {
        if (loaded != null || context == null) return;
        ArrayParse parsed = EMPTY;
        try {
            Resources res = context.getResources();
            parsed = parseArrays(res.getIntArray(R.array.cfgId), res.getIntArray(R.array.baseConfId), res.getStringArray(R.array.name), res.getIntArray(R.array.weight_min), res.getIntArray(R.array.weight_max), res.getIntArray(R.array.height_min), res.getIntArray(R.array.height_max));
        } catch (Throwable ignored) {}
        loaded = parsed;
    }

    static ArrayParse parseArrays(int[] cfgIds, int[] baseConfIds, String[] names, int[] weightMin, int[] weightMax, int[] heightMin, int[] heightMax) {
        ArrayParse arrays = new ArrayParse();
        if (cfgIds == null || baseConfIds == null || names == null || weightMin == null || weightMax == null || heightMin == null || heightMax == null)
            return arrays;
        int rows = Math.min(cfgIds.length, baseConfIds.length);
        rows = Math.min(rows, names.length);
        rows = Math.min(rows, weightMin.length);
        rows = Math.min(rows, weightMax.length);
        rows = Math.min(rows, heightMin.length);
        rows = Math.min(rows, heightMax.length);
        Set<Integer> namedByBaseRow = new HashSet<>();
        for (int row = 0; row < rows; row++) {
            int cfgId = cfgIds[row];
            int baseConfId = baseConfIds[row];
            String name = names[row];
            double[] range = buildRange(weightMin[row], weightMax[row], heightMin[row], heightMax[row]);
            if (cfgId > 0) {
                putIfAbsent(arrays.namesByCfgId, cfgId, name);
                putIfAbsent(arrays.rangesByCfgId, cfgId, range);
            }
            if (baseConfId > 0) {
                putIfAbsent(arrays.rangesByBaseConfId, baseConfId, range);
                if (name != null) {
                    if (cfgId > 0) {
                        if (!namedByBaseRow.contains(baseConfId))
                            putIfAbsent(arrays.namesByBaseConfId, baseConfId, name);
                    } else if (namedByBaseRow.add(baseConfId))
                        arrays.namesByBaseConfId.put(baseConfId, name);
                }
            }
        }
        return arrays;
    }

    public static String cfgIdToName(long cfgId) {
        String name = arrays().namesByCfgId.get((int) cfgId);
        return name == null ? Long.toString(cfgId) : name;
    }

    public static String baseConfIdToName(long baseConfId) {
        String name = arrays().namesByBaseConfId.get((int) baseConfId);
        return name == null ? Long.toString(baseConfId) : name;
    }

    public static double cfgIdToWeightPercentile(long cfgId, double weightGrams) {
        return weightPercentile(weightGrams, arrays().rangesByCfgId.get((int) cfgId));
    }

    public static double cfgIdToHeightPercentile(long cfgId, double heightCm) {
        return heightPercentile(heightCm, arrays().rangesByCfgId.get((int) cfgId));
    }

    public static double baseConfIdToWeightPercentile(long baseConfId, double weightGrams) {
        return weightPercentile(weightGrams, arrays().rangesByBaseConfId.get((int) baseConfId));
    }

    public static double baseConfIdToHeightPercentile(long baseConfId, double heightCm) {
        return heightPercentile(heightCm, arrays().rangesByBaseConfId.get((int) baseConfId));
    }

    private static ArrayParse arrays() {
        ArrayParse current = loaded;
        return current == null ? EMPTY : current;
    }

    private static double weightPercentile(double weightGrams, double[] range) {
        return percentile(weightGrams, range, WEIGHT_MIN);
    }

    private static double heightPercentile(double heightCm, double[] range) {
        return percentile(heightCm, range, HEIGHT_MIN);
    }

    private static double percentile(double value, double[] range, int minIndex) {
        if (range == null)
            return Double.NaN;
        double min = range[minIndex];
        double max = range[minIndex + 1];
        if (!(value > 0) || !Double.isFinite(min) || !Double.isFinite(max) || max <= min)
            return Double.NaN;
        double percent = (value - min) / (max - min) * 100.0;
        return Math.min(Math.max(percent, 0.0), 100.0);
    }

    private static double[] buildRange(int weightMin, int weightMax, int heightMin, int heightMax) {
        double[] range = {weightMin, weightMax, heightMin, heightMax};
        if (weightMax <= weightMin) {
            range[WEIGHT_MIN] = Double.NaN;
            range[WEIGHT_MAX] = Double.NaN;
        }
        if (heightMax <= heightMin) {
            range[HEIGHT_MIN] = Double.NaN;
            range[HEIGHT_MAX] = Double.NaN;
        }
        return Double.isNaN(range[WEIGHT_MIN]) && Double.isNaN(range[HEIGHT_MIN]) ? null : range;
    }

    private static <K, V> void putIfAbsent(Map<K, V> into, K key, V value) {
        if (value == null || into.containsKey(key))
            return;
        into.put(key, value);
    }
}
