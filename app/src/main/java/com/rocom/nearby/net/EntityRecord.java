package com.rocom.nearby.net;

final class EntityRecord {

    static final long NO_VOICE = Long.MIN_VALUE;
    final long token;
    final long cfgId;
    final long level;
    final long height;
    final long weight;
    final long variant;
    final long voice;
    double x;
    double y;
    double z;

    EntityRecord(long token, long cfgId, long level, long height, long weight, long variant, long voice, double x, double y, double z) {
        this.token = token;
        this.cfgId = cfgId;
        this.level = level;
        this.height = height;
        this.weight = weight;
        this.variant = variant;
        this.voice = voice;
        this.x = x;
        this.y = y;
        this.z = z;
    }

    double heightMeters() {
        return height / 100.0;
    }

    double weightKg() {
        return weight / 1000.0;
    }

    boolean hasVoice() {
        return voice != NO_VOICE;
    }
}
