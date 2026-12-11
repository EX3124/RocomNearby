package com.rocom.nearby.entity;

import androidx.annotation.Nullable;

public final class NearbyPlayer {

    public static final long GENDER_MALE = 1L;
    public static final long GENDER_FEMALE = 2L;
    public final long uid;
    @Nullable
    public final String nickname;
    public final int level;
    public final int gender;
    public final double worldX;
    public final double worldY;
    public final double worldZ;

    public NearbyPlayer(long uid, @Nullable String nickname, int level, int gender, double worldX, double worldY, double worldZ) {
        this.uid = uid;
        this.nickname = nickname;
        this.level = level;
        this.gender = gender;
        this.worldX = worldX;
        this.worldY = worldY;
        this.worldZ = worldZ;
    }

    public boolean hasPosition() {
        return Double.isFinite(worldX) && Double.isFinite(worldY);
    }

    public boolean hasLevel() {
        return level > 0;
    }

    public boolean isMale() {
        return gender == GENDER_MALE;
    }

    public boolean isFemale() {
        return gender == GENDER_FEMALE;
    }

    public boolean hasGender() {
        return isMale() || isFemale();
    }

    public String displayName() {
        String trimmed = nickname == null ? "" : nickname.trim();
        return trimmed.isEmpty() ? uidText() : trimmed;
    }

    public String uidText() {
        return Long.toString(uid);
    }

    public String identityKey() {
        return "player:" + uid;
    }
}
