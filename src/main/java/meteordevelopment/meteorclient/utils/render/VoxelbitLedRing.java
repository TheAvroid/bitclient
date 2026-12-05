/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.utils.render;

/**
 * THE CLICK RING AS THE WEBSITE'S LED (user 2026-12-04: "the green circle around the cursor in game, change it to the led
 * version like the website" + "in bitclient"): voxelbit.net's .vb-hit, 1.25x (bitclient's rings are 25% bigger than the
 * site's / voxelbit's) -- so its band lands exactly where the lime ring was, 18.75..22.5 px:
 *   - colour: a conic gradient clockwise from 12 o'clock, blue 116,176,255 -> violet 191,146,255 -> pink 255,124,176 ->
 *     amber 255,191,116 -> blue (sRGB, as CSS mixes it), turning clockwise once every 4 s (vbledflow);
 *   - the band (::before): a 1.25 px ramp in from 18.125 to 19.375, solid to the 22.5 edge;
 *   - the halo (::after, 0.5 opacity): 0 at 15, 1 at 20, 0.6 at 22.5, 0 at 32.5.
 * Everything in "ring px" (one = a framebuffer px at 1080p; x the caller's scale).
 */
public final class VoxelbitLedRing {
    /** The halo's outer radius: the ring image is 2 x this (+2 px). */
    public static final float OUTER = 32.5f;
    public static final double TURN_SECONDS = 4.0;
    private static final float BAND_IN0 = 18.125f, BAND_IN1 = 19.375f, BAND_OUT = 22.5f;
    private static final int[][] STOPS = {{116, 176, 255}, {191, 146, 255}, {255, 124, 176}, {255, 191, 116}, {116, 176, 255}};
    private static final int SS = 4;

    private VoxelbitLedRing() {}

    /** Turns so far (0..1): where the gradient has got to. */
    public static double turn() {
        return (System.nanoTime() / 1e9 / TURN_SECONDS) % 1.0;
    }

    /** Image side for a scale: the halo's diameter + a pixel each side. */
    public static int side(float scale) {
        int n = (int) Math.ceil(2 * OUTER * scale) + 2;
        return n + (n & 1);   // (even: its middle is a pixel corner, so it centres on the screen's middle exactly)
    }

    /**
     * The ring's pixel at (x, y) of a side x side image (centre in the middle), gradient turned by `turn`: ARGB, straight
     * alpha. `alpha` scales it (the click fade).
     */
    public static int pixel(int x, int y, int side, float scale, double turn, float alpha) {
        float c = side / 2f;
        float cov = 0;
        for (int sy = 0; sy < SS; sy++) {
            for (int sx = 0; sx < SS; sx++) {
                float dx = x + (sx + 0.5f) / SS - c, dy = y + (sy + 0.5f) / SS - c;
                float d = (float) Math.sqrt(dx * dx + dy * dy) / scale;
                float band = d > BAND_OUT ? 0 : clamp((d - BAND_IN0) / (BAND_IN1 - BAND_IN0));
                float halo;
                if (d <= 15f || d >= OUTER) halo = 0;
                else if (d < 20f) halo = (d - 15f) / 5f;
                else if (d < 22.5f) halo = 1f - 0.4f * (d - 20f) / 2.5f;
                else halo = 0.6f * (1f - (d - 22.5f) / (OUTER - 22.5f));
                cov += band + 0.5f * halo * (1f - band);
            }
        }
        float a = cov / (SS * SS) * alpha;
        if (a <= 0.002f) return 0;
        // angle clockwise from 12 o'clock (screen y is down), the gradient read at (angle - turn)
        float px = x + 0.5f - c, py = y + 0.5f - c;
        double ang = Math.atan2(px, -py) / (2 * Math.PI);
        double u = ((ang - turn) % 1.0 + 1.0) % 1.0;
        double f = u * 4;
        int i = Math.min(3, (int) f);
        double t = f - i;
        int r = (int) Math.round(STOPS[i][0] + (STOPS[i + 1][0] - STOPS[i][0]) * t);
        int g = (int) Math.round(STOPS[i][1] + (STOPS[i + 1][1] - STOPS[i][1]) * t);
        int b = (int) Math.round(STOPS[i][2] + (STOPS[i + 1][2] - STOPS[i][2]) * t);
        return (Math.round(clamp(a) * 255) << 24) | (r << 16) | (g << 8) | b;
    }

    private static float clamp(float v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }
}
