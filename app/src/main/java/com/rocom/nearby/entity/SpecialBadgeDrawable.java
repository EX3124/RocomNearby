package com.rocom.nearby.entity;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ComposeShader;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;

final class SpecialBadgeDrawable extends Drawable {

    private static final int MODE_EXOTIC = 0;
    private static final int MODE_PRISMATIC = 1;
    private static final int MODE_CHROMATIC = 2;
    private static final int MODE_CHROMATIC_PRISMATIC = 3;
    private static final float RADIUS_DP = 5f;
    private static final float PADDING_H_DP = 7f;
    private static final float PADDING_V_DP = 2f;
    private static final int EXOTIC_ORANGE = 0xFFEE9335;
    private static final int EXOTIC_YELLOW = 0xFFECC931;
    private static final int EXOTIC_GREEN = 0xFF59E07A;
    private static final int EXOTIC_BLUE = 0xFF52B6E7;
    private static final int EXOTIC_RED = 0xFFEC4048;
    private static final int EXOTIC_PINK = 0xFFEC3B82;
    private static final int CHROMATIC_TOP_LEFT = 0xFF39A2CB;
    private static final int CHROMATIC_BOTTOM_RIGHT = 0xFFFFC65F;
    private static final int PRISMATIC_YELLOW = 0xFFE7C134;
    private static final int PRISMATIC_LIME = 0xFFCACC4F;
    private static final int PRISMATIC_BLUE = 0xFF3E9CD5;
    private static final int PRISMATIC_INDIGO = 0xFF609CEE;
    private static final int PRISMATIC_VIOLET = 0xFF8379DC;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF shaderBounds = new RectF();
    private final float radius;
    private final int paddingH;
    private final int paddingV;
    private final int mode;
    private Shader shader;

    private SpecialBadgeDrawable(Context context, int mode) {
        float density = context.getResources().getDisplayMetrics().density;
        radius = RADIUS_DP * density;
        paddingH = Math.round(PADDING_H_DP * density);
        paddingV = Math.round(PADDING_V_DP * density);
        this.mode = mode;
    }

    static SpecialBadgeDrawable exotic(Context context) {
        return new SpecialBadgeDrawable(context, MODE_EXOTIC);
    }

    static SpecialBadgeDrawable prismatic(Context context) {

        return new SpecialBadgeDrawable(context, MODE_PRISMATIC);
    }

    static SpecialBadgeDrawable chromatic(Context context) {
        return new SpecialBadgeDrawable(context, MODE_CHROMATIC);
    }

    static SpecialBadgeDrawable chromaticPrismatic(Context context) {
        return new SpecialBadgeDrawable(context, MODE_CHROMATIC_PRISMATIC);
    }

    private Shader createShader(RectF r) {
        switch (mode) {
            case MODE_EXOTIC:
                return createExoticShader(r);
            case MODE_PRISMATIC:
                return createPrismaticShader(r);
            case MODE_CHROMATIC:
                return createChromaticShader(r);
            case MODE_CHROMATIC_PRISMATIC:
                return createChromaticPrismaticShader(r);
            default:
                return null;
        }
    }

    private Shader createExoticShader(RectF r) {
        int[] colors = {EXOTIC_YELLOW, EXOTIC_GREEN, EXOTIC_BLUE, EXOTIC_RED, EXOTIC_PINK, EXOTIC_ORANGE};
        double alphaDeg = Math.toDegrees(Math.atan2(r.height() / 2.0, r.width() / 2.0));
        float alpha = (float) Math.max(1.0, Math.min(89.0, alphaDeg));
        float rightBottom = alpha;
        float leftBottom = 180f - alpha;
        float leftTop = 180f + alpha;
        float rightTop = 360f - alpha;
        float bottomMiddle = 90f;
        float topMiddle = 270f;
        float[] degrees = {0f, rightBottom, rightBottom, bottomMiddle, bottomMiddle, leftBottom, leftBottom, leftTop, leftTop, topMiddle, topMiddle, rightTop, rightTop, 360f};
        int[] finalColors = new int[degrees.length];
        for (int i = 0; i < degrees.length; i++)
            finalColors[i] = colors[(i / 2) % colors.length];
        float[] positions = new float[degrees.length];
        for (int i = 0; i < degrees.length; i++)
            positions[i] = degrees[i] / 360f;
        return new SweepGradient(r.centerX(), r.centerY(), finalColors, positions);
    }

    private Shader createPrismaticShader(RectF r) {
        int[] colors = {PRISMATIC_YELLOW, PRISMATIC_LIME, PRISMATIC_BLUE, PRISMATIC_INDIGO, PRISMATIC_VIOLET};
        float[] stops = {0f, 0.25f, 0.5f, 0.75f, 1f};
        return new LinearGradient(r.left, r.top, r.right, r.bottom, colors, stops, Shader.TileMode.CLAMP);
    }

    private Shader createChromaticShader(RectF r) {
        float halfWidth = r.width() / 2f;
        float halfHeight = r.height() / 2f;
        float axis = 2f * (float) Math.hypot(halfHeight, halfWidth);
        float halfRamp = axis > 0f ? Math.min(0.49f, 0.5f / axis) : 0f;
        return new LinearGradient(r.centerX() - halfHeight, r.centerY() - halfWidth, r.centerX() + halfHeight, r.centerY() + halfWidth, new int[]{CHROMATIC_TOP_LEFT, CHROMATIC_TOP_LEFT, CHROMATIC_BOTTOM_RIGHT, CHROMATIC_BOTTOM_RIGHT}, new float[]{0f, 0.5f - halfRamp, 0.5f + halfRamp, 1f}, Shader.TileMode.CLAMP);
    }

    private Shader createChromaticPrismaticShader(RectF r) {
        Shader prismatic = createPrismaticShader(r);
        float halfWidth = r.width() / 2f;
        float halfHeight = r.height() / 2f;
        float axis = 2f * (float) Math.hypot(halfHeight, halfWidth);
        float halfRamp = axis > 0f ? Math.min(0.49f, 0.5f / axis) : 0f;
        int clear = CHROMATIC_BOTTOM_RIGHT & 0x00FFFFFF;
        Shader cover = new LinearGradient(r.centerX() - halfHeight, r.centerY() - halfWidth, r.centerX() + halfHeight, r.centerY() + halfWidth, new int[]{CHROMATIC_BOTTOM_RIGHT, CHROMATIC_BOTTOM_RIGHT, clear, clear}, new float[]{0f, 0.5f - halfRamp, 0.5f + halfRamp, 1f}, Shader.TileMode.CLAMP);
        return new ComposeShader(prismatic, cover, PorterDuff.Mode.SRC_OVER);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        rect.set(bounds);
        if (shader == null || !shaderBounds.equals(rect)) {
            shaderBounds.set(rect);
            shader = createShader(rect);
        }
        paint.setShader(shader);
        float corner = Math.min(radius, Math.min(rect.width(), rect.height()) / 2f);
        canvas.drawRoundRect(rect, corner, corner, paint);
    }

    @Override
    public boolean getPadding(Rect padding) {
        padding.set(paddingH, paddingV, paddingH, paddingV);
        return true;
    }

    @Override
    public void setAlpha(int alpha) {
        if (paint.getAlpha() == alpha) return;
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
