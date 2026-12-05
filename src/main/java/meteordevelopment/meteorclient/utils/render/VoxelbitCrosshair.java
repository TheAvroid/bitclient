/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.utils.render;

import com.mojang.blaze3d.platform.Window;
import meteordevelopment.meteorclient.MeteorClient;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;

/**
 * voxelbit's crosshair (engine ui/app_hud.cpp drawCrosshair + shaders/Crosshair.ps.slang): a ring inverting what is
 * under it, drawn in framebuffer pixels (2x sprite from 2160 lines up).
 *   - 25% BIGGER than voxelbit's (user 2026-12-02: "make the cursor circle 25% bigger"): outer radius 15 px, 3.75 px line.
 *   - THE CLICK RING (user 2026-12-02: "when clicking, show the green circle around the cursor"): voxelbit's hit-marker
 *     ring (Hitmarker.ps.slang's ring, now the mango's orange (lime until 12-03), 3 px out from the crosshair, fading over 250 ms -- kHitMarkMs),
 *     scaled with it: 18.75..22.5 px. Fired by any mouse press (VoxelbitCursor.tick).
 *     NOW THE WEBSITE'S LED RING (user 2026-12-04, see VoxelbitLedRing): same band, the site's flowing colours + halo.
 */
public final class VoxelbitCrosshair {
    private static final Identifier RING = MeteorClient.identifier("hud/crosshair_ring");
    private static final Identifier RING_2X = MeteorClient.identifier("hud/crosshair_ring_2x");
    private static final Identifier CLICK = MeteorClient.identifier("hud/click_ring");
    private static final Identifier CLICK_2X = MeteorClient.identifier("hud/click_ring_2x");

    /** The click ring's colour: voxelbit's LIME (Hitmarker.ps.slang: 140, 255, 31) -- back from the mango's orange
     *  (user 2026-12-03: "make the orange around the cursor ring lime green like before, not orange"; orange f18c39 for
     *  a few hours that day). Used by the in-game ring here and the menu pointer (VoxelbitCursor). */
    public static final int RING_R = 140, RING_G = 255, RING_B = 31;
    public static final double CLICK_MS = 250.0;

    private VoxelbitCrosshair() {}

    private static final java.util.Map<Integer, Identifier> LED = new java.util.HashMap<>();

    /** The LED ring's image at this scale (made once), or null if it could not be made (then the old lime sprite). */
    private static Identifier ledRing(int scale) {
        if (LED.containsKey(scale)) return LED.get(scale);
        Identifier id = null;
        try {
            int side = VoxelbitLedRing.side(scale);
            com.mojang.blaze3d.platform.NativeImage img = new com.mojang.blaze3d.platform.NativeImage(side, side, false);
            for (int y = 0; y < side; y++)
                for (int x = 0; x < side; x++) img.setPixel(x, y, VoxelbitLedRing.pixel(x, y, side, scale, 0, 1f));
            id = MeteorClient.identifier("hud/led_click_ring_" + scale);
            MeteorClient.mc.getTextureManager().register(id, new LinearTexture(img));
        } catch (Throwable t) {
            MeteorClient.LOG.warn("BitClient: LED click ring at scale {} failed", scale, t);
        }
        LED.put(scale, id);
        return id;
    }

    // The ring itself (VoxelbitCursor's: outer radius 15, 3.75 px line, at 1080p), white with its coverage as alpha (4x4
    // supersampled), tinted by the backdrop's inverse.
    private static final float RADIUS = 15f, LINE = 3.75f;
    private static final java.util.Map<Integer, Identifier> WHITE = new java.util.HashMap<>();

    private static int whiteRingSide(int scale) {
        int n = (int) Math.ceil(2 * RADIUS * scale) + 2;
        return n + (n & 1);
    }

    private static Identifier whiteRing(int scale) {
        if (WHITE.containsKey(scale)) return WHITE.get(scale);
        Identifier id = null;
        try {
            int side = whiteRingSide(scale);
            float c = side / 2f, outer = RADIUS * scale, inner = (RADIUS - LINE) * scale;
            com.mojang.blaze3d.platform.NativeImage img = new com.mojang.blaze3d.platform.NativeImage(side, side, false);
            for (int y = 0; y < side; y++) {
                for (int x = 0; x < side; x++) {
                    int in = 0;
                    for (int sy = 0; sy < 4; sy++) {
                        for (int sx = 0; sx < 4; sx++) {
                            float dx = x + (sx + 0.5f) / 4 - c, dy = y + (sy + 0.5f) / 4 - c;
                            float d = (float) Math.sqrt(dx * dx + dy * dy);
                            if (d <= outer && d >= inner) in++;
                        }
                    }
                    img.setPixel(x, y, (Math.round(in / 16f * 255) << 24) | 0xFFFFFF);
                }
            }
            id = MeteorClient.identifier("hud/smooth_crosshair_ring_" + scale);
            MeteorClient.mc.getTextureManager().register(id, new LinearTexture(img));
        } catch (Throwable t) {
            MeteorClient.LOG.warn("BitClient: smooth crosshair ring at scale {} failed", scale, t);
        }
        WHITE.put(scale, id);
        return id;
    }

    private static final class LinearTexture extends net.minecraft.client.renderer.texture.DynamicTexture {
        LinearTexture(com.mojang.blaze3d.platform.NativeImage img) {
            super(() -> "BitClient LED click ring", img);
            this.sampler = com.mojang.blaze3d.systems.RenderSystem.getSamplerCache().getClampToEdge(com.mojang.renderpearl.api.textures.FilterMode.LINEAR);
        }
    }

    public static void draw(GuiGraphicsExtractor graphics) {
        if (!MeteorClient.mc.mouseHandler.isMouseGrabbed()) return; // a menu is up: the mouse pointer IS the ring now, no second one left in the middle (user 12-03)
        Window window = MeteorClient.mc.getWindow();
        int wPx = window.getWidth(), hPx = window.getHeight();
        int guiScale = Math.max(1, window.getGuiScale());

        int scale = Math.max(1, hPx / 1080);
        int size = 32 * scale, clickSize = 48 * scale;

        graphics.pose().pushMatrix();
        graphics.pose().scale(1f / guiScale, 1f / guiScale); // draw in framebuffer pixels
        // THE SMOOTH RING (user 2026-12-04: "smooth out the cursor: its very noisy"): one colour, the inverse of the average
        // frame inside it (VoxelbitBackdrop) -- per-pixel inversion only until the first sample lands, or if it cannot.
        VoxelbitBackdrop.sample(Math.max(2, (int) ((RADIUS - LINE) * scale * Math.sqrt(2)) - 2)); // (a square whose corners stay inside the ring)
        int tint = VoxelbitBackdrop.ringColor();
        Identifier smooth = tint != 0 ? whiteRing(scale) : null;
        if (smooth != null) {
            int side = whiteRingSide(scale);
            graphics.blit(RenderPipelines.GUI_TEXTURED, smooth, wPx / 2 - side / 2, hPx / 2 - side / 2, 0f, 0f, side, side, side, side, side, side, tint);
        } else {
            graphics.blitSprite(RenderPipelines.CROSSHAIR, scale >= 2 ? RING_2X : RING, wPx / 2 - size / 2, hPx / 2 - size / 2, size, size);
        }

        double age = VoxelbitCursor.clickAgeMs();
        if (age >= 0 && age < CLICK_MS) {
            // THE WEBSITE'S LED RING (VoxelbitLedRing): one image of it, turned as the gradient flows, faded as before
            int a = (int) Math.round(255 * (1 - age / CLICK_MS));
            Identifier led = ledRing(scale);
            if (led != null) {
                int side = VoxelbitLedRing.side(scale);
                graphics.pose().pushMatrix();
                graphics.pose().translate(wPx / 2f, hPx / 2f);
                graphics.pose().rotate((float) (VoxelbitLedRing.turn() * 2 * Math.PI));
                graphics.blit(RenderPipelines.GUI_TEXTURED, led, -side / 2, -side / 2, 0f, 0f, side, side, side, side, side, side, ARGB.white(a));
                graphics.pose().popMatrix();
            } else {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, scale >= 2 ? CLICK_2X : CLICK, wPx / 2 - clickSize / 2, hPx / 2 - clickSize / 2,
                    clickSize, clickSize, ARGB.color(a, RING_R, RING_G, RING_B));
            }
        }
        graphics.pose().popMatrix();
    }
}
