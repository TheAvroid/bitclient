/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.systems.modules.render;

import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.hud.HudRenderer;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.util.Mth;

/**
 * BitClient: voxelbit's coordinates readout (engine ui/app_gui.cpp, the showCoords_ block), top centre of the screen:
 *   - a sleek COMPASS TAPE in the modern text: 120 degrees across, a tick every 5 (taller every 15, a mark at each of
 *     the eight points), N E S W large and the four between small, N in voxelbit's red (255,64,64), the ends fading;
 *   - under it the COORDINATES "x  y  z" (the block your feet are in), light grey;
 *   - everything with voxelbit's SOFT shadow: nine faint copies round a small drop.
 *   - INVERTING like voxelbit's (2026-12-04): the ticks and every letter but the red N are the inverse of what is under them.
 * Sizes follow the screen height like voxelbit's (its U = height / 1080).
 */
public class Coordinates extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> compass = sgGeneral.add(new BoolSetting.Builder()
        .name("compass")
        .description("Shows voxelbit's compass tape above the coordinates.")
        .defaultValue(true)
        .build()
    );

    private static final String[] POINTS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
    private static final double ARC = 60; // degrees either side of the heading

    private final Color color = new Color();

    public Coordinates() {
        super(Categories.Render, "coordinates", "Shows where you are and which way you face, like voxelbit.");
    }

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        if (mc.player == null || mc.gameRenderer.gameRenderState().guiRenderState.isHudHidden || mc.debugEntries.isOverlayVisible()) return;

        HudRenderer r = HudRenderer.INSTANCE;
        double fbW = mc.getWindow().getWidth(), fbH = mc.getWindow().getHeight();
        double u = fbH / 1080.0;
        double cx = fbW / 2;
        double y = 12 * u;

        r.begin(event.graphics);

        if (compass.get()) {
            double halfW = 210 * u;
            double labY = y, tickB = y + 30 * u;
            double lw = Math.max(1, Math.round(u));
            // Bearing you face: 0 = north, 90 = east (Minecraft's yaw is 0 = south).
            double heading = Mth.wrapDegrees(mc.player.getYRot() + 180);

            for (int b = 0; b < 360; b += 5) {
                double off = Mth.wrapDegrees(b - heading);
                if (Math.abs(off) > ARC) continue;
                double x = cx + off / ARC * halfW;
                double a = fade(off);

                // INVERTING, as voxelbit's (ui/compass.h + Compass.ps.slang, user 2026-12-04: "make it match voxelbits
                // compass"): every tick and letter but the N is the inverse of what is under it -- the crosshair's blend --
                // at voxelbit's strengths; the N stays the switches' red with its soft shadow
                if (b % 45 == 0) {
                    int k = b / 45;
                    boolean card = k % 2 == 0;
                    double top = card ? labY : labY + 5 * u, px = (card ? 22 : 15) * u;
                    // (the N: the same Jost image, size and height as E/S/W -- user 2026-12-04: "put north as the same size
                    //  as the other letters... up top like the other letters, keep it red" -- tinted red, not inverted)
                    if (k == 0 && redLabel(event.graphics, POINTS[k], x, top, px, a, u)) {
                    } else if (k == 0 || !invertLabel(event.graphics, POINTS[k], x, top, px, (card ? 0.95 : 0.7) * a)) {
                        if (k == 0) color.set(255, 64, 64, (int) (255 * a));
                        else color.set(238, 240, 244, (int) (255 * (card ? 0.95 : 0.7) * a));
                        label(r, POINTS[k], x, top, px, a);
                    }
                    invertTick(event.graphics, x, tickB, lw, 5 * u, 0.8 * a);
                } else {
                    invertTick(event.graphics, x, tickB, lw, (b % 15 == 0 ? 6 : 3) * u, (b % 15 == 0 ? 0.6 : 0.3) * a);
                }
            }
            y = tickB + 10 * u;
        }

        // The coordinates: the block your feet are in.
        String where = Mth.floor(mc.player.getX()) + "  " + Mth.floor(mc.player.getY()) + "  " + Mth.floor(mc.player.getZ());
        // (25% smaller -- user 2026-12-04: "make these numbers 25% smaller"; was 18 u)
        double scale = 13.5 * u / Math.max(1, r.textHeight(false, 1));
        double w = r.textWidth(where, false, scale);
        double tx = Math.floor(cx - w / 2);
        shadow(r, where, tx, y, scale, 1.35 * u, 20);
        color.set(196, 204, 214, (int) (255 * 0.95));
        r.text(where, tx, Math.floor(y), color, false, scale);

        r.end();
    }

    /** A tick that inverts what is under it, `a` of the way (voxelbit's tick quad). */
    private static void invertTick(net.minecraft.client.gui.GuiGraphicsExtractor g, double x, double bottom, double lw, double h, double a) {
        int x0 = (int) Math.floor(x - lw / 2), y1 = (int) Math.round(bottom), y0 = (int) Math.round(bottom - h);
        int v = (int) Math.round(255 * Mth.clamp(a, 0, 1));
        if (v <= 0) return;
        g.fill(net.minecraft.client.renderer.RenderPipelines.GUI_INVERT, x0, y0, x0 + (int) lw, y1, net.minecraft.util.ARGB.color(255, v, v, v));
    }

    /**
     * A compass word that inverts what is under it, `a` of the way: voxelbit's Jost at ImGui's size (px = ascent - descent),
     * tracked 0.26 px a px after each letter as voxelbit's big Jost face, CENTRED ON ITS INK over x. Each word is drawn once
     * into an image (coverage as grey, for the crosshair's blend) and kept. False if it could not be made.
     */
    private static boolean invertLabel(net.minecraft.client.gui.GuiGraphicsExtractor g, String text, double x, double top, double px, double a) {
        Label l = labelImage(text, (int) Math.round(px), false);
        if (l == null) return false;
        int v = (int) Math.round(255 * Mth.clamp(a, 0, 1));
        if (v <= 0) return true;
        int lx = (int) Math.floor(x - l.inkMid + 0.5), ly = (int) Math.floor(top) - PAD;
        g.blit(net.minecraft.client.renderer.RenderPipelines.CROSSHAIR, l.id, lx, ly, 0f, 0f, l.w, l.h, l.w, l.h, l.w, l.h,
            net.minecraft.util.ARGB.color(255, v, v, v));
        return true;
    }

    /** The N: its Jost image (white, alpha = coverage) tinted the switches' red over a soft dark drop. */
    private static boolean redLabel(net.minecraft.client.gui.GuiGraphicsExtractor g, String text, double x, double top, double px, double a, double u) {
        Label l = labelImage(text, (int) Math.round(px), true);
        if (l == null) return false;
        int al = (int) Math.round(255 * Mth.clamp(a, 0, 1));
        if (al <= 0) return true;
        int lx = (int) Math.floor(x - l.inkMid + 0.5), ly = (int) Math.floor(top) - PAD;
        int d = Math.max(1, (int) Math.round(1.4 * u));
        g.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, l.id, lx + d / 2, ly + d, 0f, 0f, l.w, l.h, l.w, l.h, l.w, l.h,
            net.minecraft.util.ARGB.color((int) (al * 0.35), 0, 0, 0));
        g.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, l.id, lx, ly, 0f, 0f, l.w, l.h, l.w, l.h, l.w, l.h,
            net.minecraft.util.ARGB.color(al, 255, 64, 64));
        return true;
    }

    private record Label(net.minecraft.resources.Identifier id, int w, int h, double inkMid) {}

    private static final int PAD = 2;
    private static final java.util.Map<String, Label> LABELS = new java.util.HashMap<>();
    private static java.awt.Font jost;
    private static boolean jostFailed;

    private static Label labelImage(String text, int px, boolean solid) {
        String key = text + "@" + px + (solid ? "s" : "");
        if (LABELS.containsKey(key)) return LABELS.get(key);
        Label out = null;
        try {
            if (jost == null && !jostFailed) {
                try (var in = Coordinates.class.getResourceAsStream("/assets/bitclient/fonts/Jost Medium.ttf")) {
                    jost = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, in);
                } catch (Throwable t) {
                    jostFailed = true;
                    meteordevelopment.meteorclient.MeteorClient.LOG.warn("BitClient compass: Jost not loaded", t);
                }
            }
            if (jost != null) {
                var frc = new java.awt.font.FontRenderContext(null, true, true);
                var lm100 = jost.deriveFont(100f).getLineMetrics("NESW", frc);
                java.awt.Font f = jost.deriveFont(px * 100f / (lm100.getAscent() + lm100.getDescent()));
                var lm = f.getLineMetrics("NESW", frc);
                double extra = 0.26 * px, pen = 0;
                double[] at = new double[text.length()];
                for (int i = 0; i < text.length(); i++) {
                    at[i] = pen;
                    pen += f.getStringBounds(String.valueOf(text.charAt(i)), frc).getWidth() + extra;
                }
                int w = (int) Math.ceil(pen) + 2 * PAD, h = (int) Math.ceil(lm.getAscent() + lm.getDescent()) + 2 * PAD;
                var img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                var g2 = img.createGraphics();
                g2.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(java.awt.RenderingHints.KEY_FRACTIONALMETRICS, java.awt.RenderingHints.VALUE_FRACTIONALMETRICS_ON);
                g2.setFont(f);
                g2.setColor(java.awt.Color.WHITE);
                for (int i = 0; i < text.length(); i++) g2.drawString(String.valueOf(text.charAt(i)), (float) (PAD + at[i]), (float) (PAD + lm.getAscent()));
                g2.dispose();
                com.mojang.blaze3d.platform.NativeImage ni = new com.mojang.blaze3d.platform.NativeImage(w, h, false);
                int ink0 = Integer.MAX_VALUE, ink1 = -1;
                for (int y = 0; y < h; y++)
                    for (int x = 0; x < w; x++) {
                        int c = (img.getRGB(x, y) >>> 24) & 255;
                        if (c > 8) { ink0 = Math.min(ink0, x); ink1 = Math.max(ink1, x); }
                        // (grey = coverage: the invert blend reads the colour; a SOLID one is white with alpha = coverage, to tint)
                        ni.setPixel(x, y, solid ? (c << 24) | 0xFFFFFF : (c << 24) | (c << 16) | (c << 8) | c);
                    }
                if (ink1 < 0) { ink0 = 0; ink1 = w - 1; }
                var id = meteordevelopment.meteorclient.MeteorClient.identifier("hud/compass_" + text.toLowerCase(java.util.Locale.ROOT) + "_" + px + (solid ? "_s" : ""));
                net.minecraft.client.Minecraft.getInstance().getTextureManager().register(id, new net.minecraft.client.renderer.texture.DynamicTexture(() -> "BitClient compass " + key, ni));
                out = new Label(id, w, h, (ink0 + ink1 + 1) / 2.0);
            }
        } catch (Throwable t) {
            meteordevelopment.meteorclient.MeteorClient.LOG.warn("BitClient compass: label {} failed", key, t);
        }
        LABELS.put(key, out);
        return out;
    }

    /** A label centred on x, its glyphs about {@code px} tall, with the soft shadow. */
    private void label(HudRenderer r, String text, double x, double top, double px, double alpha) {
        double scale = px / Math.max(1, r.textHeight(false, 1));
        double w = r.textWidth(text, false, scale);
        double lx = Math.floor(x - w / 2);
        Color c = new Color(color);
        shadow(r, text, lx, top, scale, 1.6 * px / 22, (int) (18 * alpha));
        r.text(text, lx, Math.floor(top), c, false, scale);
        color.set(c);
    }

    /** voxelbit's soft drop shadow: eight faint copies round a small drop, plus one on it. */
    private void shadow(HudRenderer r, String text, double x, double y, double scale, double radius, int alpha) {
        Color s = new Color(0, 0, 0, alpha);
        double u = radius / 1.8;
        for (int i = 0; i < 9; i++) {
            double ang = Math.PI * 2 * i / 8.0, rr = i == 8 ? 0 : radius;
            r.text(text, x + u + rr * Math.cos(ang), y + 1.4 * u + rr * Math.sin(ang), s, false, scale);
        }
    }

    /** 1 in the middle of the tape, easing to 0 at its ends. */
    private static double fade(double off) {
        double e = Mth.clamp((Math.abs(off) / ARC - 0.55) / 0.45, 0, 1);
        return 1 - e * e * (3 - 2 * e);
    }
}
