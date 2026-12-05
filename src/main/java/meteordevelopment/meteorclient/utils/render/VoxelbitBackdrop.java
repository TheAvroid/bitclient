/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.utils.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.GpuTexture;
import meteordevelopment.meteorclient.MeteorClient;

/**
 * THE SMOOTH CROSSHAIR (user 2026-12-04: "can you also smooth out the cursor: its very noisy"): the ring used to invert
 * each pixel under it (voxelbit's OneMinusDstColor), so over a busy texture (the HD 128x grass) it came out as speckle.
 * Now it is ONE colour -- the inverse of the AVERAGE of the frame inside it -- still dynamic, no longer noisy:
 *   - every frame a small square in the middle of the frame (inside the ring, so the ring itself is never sampled) is
 *     copied to a buffer on the GPU; when that copy lands (a frame or so later) its pixels are averaged;
 *   - the ring colour is 1 - that average, pushed lighter or darker until its brightness is at least CONTRAST away from
 *     the backdrop's (a mid grey has no useful inverse), then eased over ~0.1 s so it never flickers as you turn.
 * If the readback is not possible (a frame format it does not know, an error), {@link #ringColor} stays 0 and the
 * crosshair falls back to the per-pixel inversion.
 */
public final class VoxelbitBackdrop {
    private static final float CONTRAST = 0.45f;
    private static final float EASE_PER_SECOND = 14f;

    private static GpuBuffer buffer;
    private static int bufferSide;
    private static volatile boolean pending;
    private static volatile boolean haveTarget;
    private static volatile float tr, tg, tb;     // the latest target colour (0..1)
    private static float r, g, b;                 // the shown colour, eased toward the target
    private static boolean haveShown, failed;
    private static long lastNanos;

    private VoxelbitBackdrop() {}

    /** Starts a copy of the side x side square in the middle of the main frame, unless one is still on its way. */
    public static void sample(int side) {
        if (failed || pending || side < 2) return;
        try {
            GpuTexture tex = MeteorClient.mc.gameRenderer.mainRenderTarget().getColorTexture();
            if (tex == null || tex.getFormat() != GpuFormat.RGBA8_UNORM) { failed = true; return; }
            int w = tex.getWidth(0), h = tex.getHeight(0);
            if (w < side || h < side) return;
            if (buffer == null || bufferSide != side) {
                if (buffer != null) buffer.close();
                buffer = RenderSystem.getDevice().createBuffer(() -> "BitClient crosshair backdrop",
                    GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, (long) side * side * 4);
                bufferSide = side;
            }
            final GpuBuffer buf = buffer;
            final int n = side * side;
            pending = true;
            RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(tex, buf, 0, () -> {
                try (var view = buf.map(true, false)) {
                    var data = view.data();
                    long sr = 0, sg = 0, sb = 0;
                    for (int i = 0; i < n; i++) {
                        int o = i * 4;
                        sr += data.get(o) & 255;
                        sg += data.get(o + 1) & 255;
                        sb += data.get(o + 2) & 255;
                    }
                    target(sr / (255f * n), sg / (255f * n), sb / (255f * n));
                } catch (Throwable t) {
                    fail(t);
                } finally {
                    pending = false;
                }
            }, 0, (w - side) / 2, (h - side) / 2, side, side);
        } catch (Throwable t) {
            pending = false;
            fail(t);
        }
    }

    private static void fail(Throwable t) {
        if (failed) return;
        failed = true;
        haveTarget = false;
        MeteorClient.LOG.warn("BitClient: crosshair backdrop readback failed; the ring inverts per pixel again", t);
    }

    /** The backdrop's average -> the ring's colour: its inverse, with at least CONTRAST of brightness between them. */
    private static void target(float ar, float ag, float ab) {
        float ir = 1 - ar, ig = 1 - ag, ib = 1 - ab;
        float la = luma(ar, ag, ab), li = luma(ir, ig, ib);
        if (Math.abs(li - la) < CONTRAST) {
            if (la < 0.5f) {   // a dark backdrop: lift toward white
                float want = Math.min(1f, la + CONTRAST), t = li >= 1f ? 0 : (want - li) / (1f - li);
                ir += (1 - ir) * t; ig += (1 - ig) * t; ib += (1 - ib) * t;
            } else {           // a light one: down toward black
                float want = Math.max(0f, la - CONTRAST), t = li <= 0f ? 0 : 1f - want / li;
                ir *= 1 - t; ig *= 1 - t; ib *= 1 - t;
            }
        }
        tr = ir; tg = ig; tb = ib;
        haveTarget = true;
    }

    private static float luma(float r, float g, float b) {
        return 0.2126f * r + 0.7152f * g + 0.0722f * b;
    }

    /** The ring's colour now (opaque ARGB), eased toward the latest backdrop; 0 = none yet (invert per pixel instead). */
    public static int ringColor() {
        if (failed || !haveTarget) return 0;
        long now = System.nanoTime();
        if (!haveShown) {
            r = tr; g = tg; b = tb;
            haveShown = true;
        } else {
            float dt = Math.min(0.1f, (now - lastNanos) / 1e9f);
            float k = 1f - (float) Math.exp(-EASE_PER_SECOND * dt);
            r += (tr - r) * k; g += (tg - g) * k; b += (tb - b) * k;
        }
        lastNanos = now;
        return 0xFF000000 | (Math.round(r * 255) << 16) | (Math.round(g * 255) << 8) | Math.round(b * 255);
    }
}
