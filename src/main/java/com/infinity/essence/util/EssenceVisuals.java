package com.infinity.essence.util;

import com.infinity.essence.config.ModConfigs;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import org.joml.Vector3f;

public final class EssenceVisuals {

    public static final int CREATE_PURPLE_RGB = 0xC552FF;
    public static final int CREATE_PURPLE_ARGB = 0xFFC552FF;

    private static final int[] SHIMMER_PALETTE = new int[] {
            0x9EE2FF,
            0xC99BFF,
            0xFBAEEB,
            0xD8A8FF
    };

    private EssenceVisuals() {}

    public static boolean isCreatePurple() {
        return ModConfigs.colorTheme == ModConfigs.ColorTheme.CREATE_PURPLE;
    }

    public static MutableComponent styledName(String text) {
        if (text == null || text.isEmpty()) {
            return Component.empty();
        }
        if (isCreatePurple()) {
            return Component.literal(text).withStyle(Style.EMPTY.withColor(TextColor.fromRgb(CREATE_PURPLE_RGB)));
        }

        double timePhase = (Util.getMillis() % 4000L) / 4000.0;
        MutableComponent root = Component.empty();
        int[] codePoints = text.codePoints().toArray();
        int len = Math.max(1, codePoints.length);
        for (int i = 0; i < codePoints.length; i++) {
            double t = ((double) i / (len + 2.0) + timePhase) % 1.0;
            int rgb = sampleShimmerRgb(t);
            String ch = new String(Character.toChars(codePoints[i]));
            root.append(Component.literal(ch).withStyle(Style.EMPTY.withColor(TextColor.fromRgb(rgb))));
        }
        return root;
    }

    public static int getWorldFluidTint(BlockPos pos) {
        if (isCreatePurple()) {
            return CREATE_PURPLE_ARGB;
        }
        double spatial = (pos.getX() * 0.13 + pos.getY() * 0.09 + pos.getZ() * 0.17);
        double t = (Math.sin(spatial) * 0.5 + 0.5);
        int rgb = sampleShimmerRgb(t);
        return 0xFF000000 | rgb;
    }

    public static int getDefaultFluidTint() {
        if (isCreatePurple()) {
            return CREATE_PURPLE_ARGB;
        }
        return 0xFFD8A6FF;
    }

    public static int getBucketFluidTint() {
        if (isCreatePurple()) {
            return CREATE_PURPLE_ARGB;
        }
        double phase = (Util.getMillis() % 3600L) / 3600.0;
        int rgb = sampleShimmerRgb(phase);
        return 0xFF000000 | rgb;
    }

    public static int getBlankBucketTint() {
        if (isCreatePurple()) {
            return 0xFFD078FF;
        }
        return 0xFFE3C2FF;
    }

    public static Vector3f getFogColor() {
        if (isCreatePurple()) {
            return new Vector3f(0.62f, 0.24f, 0.85f);
        }
        return new Vector3f(0.78f, 0.58f, 0.96f);
    }

    public static Vector3f getParticleColor(float random01) {
        if (isCreatePurple()) {
            return new Vector3f(0.77f, 0.32f, 1.0f);
        }
        int rgb = sampleShimmerRgb(random01);
        return new Vector3f(
                ((rgb >> 16) & 0xFF) / 255.0f,
                ((rgb >> 8) & 0xFF) / 255.0f,
                (rgb & 0xFF) / 255.0f
        );
    }

    public static int sampleShimmerRgb(double t) {
        double wrapped = t - Math.floor(t);
        double scaled = wrapped * SHIMMER_PALETTE.length;
        int idx0 = ((int) Math.floor(scaled)) % SHIMMER_PALETTE.length;
        int idx1 = (idx0 + 1) % SHIMMER_PALETTE.length;
        double frac = scaled - Math.floor(scaled);
        return lerpRgb(SHIMMER_PALETTE[idx0], SHIMMER_PALETTE[idx1], frac);
    }

    private static int lerpRgb(int c0, int c1, double t) {
        int r0 = (c0 >> 16) & 0xFF, g0 = (c0 >> 8) & 0xFF, b0 = c0 & 0xFF;
        int r1 = (c1 >> 16) & 0xFF, g1 = (c1 >> 8) & 0xFF, b1 = c1 & 0xFF;
        int r = (int) Math.round(r0 + (r1 - r0) * t);
        int g = (int) Math.round(g0 + (g1 - g0) * t);
        int b = (int) Math.round(b0 + (b1 - b0) * t);
        return (r << 16) | (g << 8) | b;
    }
}
