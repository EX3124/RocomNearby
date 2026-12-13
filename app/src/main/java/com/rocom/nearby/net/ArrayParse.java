package com.rocom.nearby.net;

import android.content.Context;
import android.content.res.Resources;

import com.rocom.nearby.R;
import com.rocom.nearby.entity.NearbyEntity;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public final class ArrayParse {

    public static final double BIG_PERCENTILE = NearbyEntity.WEIGHT_PERCENTILE_BIG;
    public static final double SMALL_PERCENTILE = NearbyEntity.WEIGHT_PERCENTILE_SMALL;
    private static volatile ArrayParse loaded;
    private final Map<Integer, Jini> cfgIdList;
    private final Map<Integer, Jini> playerCfgIdList;
    private final Map<Integer, Jini> baseConfIdList;

    private ArrayParse(Map<Integer, Jini> cfgIdList, Map<Integer, Jini> playerCfgIdList, Map<Integer, Jini> baseConfIdList) {
        this.cfgIdList = cfgIdList;
        this.playerCfgIdList = playerCfgIdList;
        this.baseConfIdList = baseConfIdList;
    }

    public static void load(Context context) {
        Resources res = context.getResources();
        loaded = parseArrays(res.getIntArray(R.array.cfgId), res.getIntArray(R.array.playerCfgId), res.getIntArray(R.array.baseConfId), res.getStringArray(R.array.name), res.getIntArray(R.array.weight_min), res.getIntArray(R.array.weight_max), res.getIntArray(R.array.height_min), res.getIntArray(R.array.height_max));
    }

    public static ArrayParse shared() {
        return loaded;
    }

    static ArrayParse parseArrays(int[] cfgIds, int[] playerCfgIds, int[] baseConfIds, String[] names, int[] weightMin, int[] weightMax, int[] heightMin, int[] heightMax) {
        Map<Integer, Jini> wild = new HashMap<>(cfgIds.length);
        Map<Integer, Jini> player = new HashMap<>(playerCfgIds.length);
        Map<Integer, Jini> battle = new HashMap<>(baseConfIds.length);
        for (int row = 0; row < cfgIds.length; row++) {
            Jini jini = new Jini(names[row], new Size(weightMin[row], weightMax[row], heightMin[row], heightMax[row]));
            put(wild, cfgIds[row], jini);
            put(player, playerCfgIds[row], jini);
            put(battle, baseConfIds[row], jini);
        }
        return new ArrayParse(Collections.unmodifiableMap(wild), Collections.unmodifiableMap(player), Collections.unmodifiableMap(battle));
    }

    public String worldName(long cfgId) {
        Jini jini = getJini(cfgId);
        return jini == null ? Long.toString(cfgId) : jini.name;
    }

    public String battleName(long baseConfId) {
        Jini jini = baseConfIdList.get((int) baseConfId);
        return jini == null ? Long.toString(baseConfId) : jini.name;
    }

    public double worldWeightPercentile(long cfgId, double weightGrams) {
        Jini jini = getJini(cfgId);
        return jini == null ? Double.NaN : jini.size.weightPercentile(weightGrams);
    }

    public double worldHeightPercentile(long cfgId, double heightCm) {
        Jini jini = getJini(cfgId);
        return jini == null ? Double.NaN : jini.size.heightPercentile(heightCm);
    }

    public double battleWeightPercentile(long baseConfId, double weightGrams) {
        Jini jini = baseConfIdList.get((int) baseConfId);
        return jini == null ? Double.NaN : jini.size.weightPercentile(weightGrams);
    }

    public double battleHeightPercentile(long baseConfId, double heightCm) {
        Jini jini = baseConfIdList.get((int) baseConfId);
        return jini == null ? Double.NaN : jini.size.heightPercentile(heightCm);
    }

    private Jini getJini(long worldCfgId) {
        int key = (int) worldCfgId;
        Jini jini = cfgIdList.get(key);
        return jini == null ? playerCfgIdList.get(key) : jini;
    }

    private static void put(Map<Integer, Jini> into, int id, Jini jini) {
        if (id > 0)
            into.put(id, jini);
    }

    private static final class Jini {

        private final String name;
        private final Size size;

        Jini(String name, Size size) {
            this.name = name;
            this.size = size;
        }
    }

    private static final class Size {

        private final int weightMin;
        private final int weightMax;
        private final int heightMin;
        private final int heightMax;

        Size(int weightMin, int weightMax, int heightMin, int heightMax) {
            this.weightMin = weightMin;
            this.weightMax = weightMax;
            this.heightMin = heightMin;
            this.heightMax = heightMax;
        }

        double weightPercentile(double weightGrams) {
            return percentile(weightGrams, weightMin, weightMax);
        }

        double heightPercentile(double heightCm) {
            return percentile(heightCm, heightMin, heightMax);
        }

        private static double percentile(double value, double min, double max) {
            if (value == 0 || value > max || value < min)
                return Double.NaN;
            double percent = (value - min) / (max - min) * 100.0;
            return Math.max(Math.min(percent, 100.0), 0.0);
        }
    }
}
