/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.systems.modules.render;

import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.text.TextRenderer;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.NametagUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * BitClient ENTITY COUNT (user 2026-12-04: "make it a module, and display how many entities in one spot with a number
 * above the area/block" + "call it entity count"): entities are grouped by the block they stand in (or a bigger square
 * "area", area-size blocks a side), and every spot holding at least `minimum` of them gets its count floating above it --
 * a mob farm's kill chamber, a pile of dropped items, a crowded pen. Counted once a tick, drawn every frame.
 */
public class EntityCount extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range")
        .description("How far away spots are counted (blocks).")
        .defaultValue(64)
        .min(4)
        .sliderRange(8, 256)
        .build()
    );

    private final Setting<Integer> minimum = sgGeneral.add(new IntSetting.Builder()
        .name("minimum")
        .description("Only show a number where at least this many entities share the spot.")
        .defaultValue(2)
        .min(1)
        .sliderRange(1, 50)
        .build()
    );

    private final Setting<Integer> areaSize = sgGeneral.add(new IntSetting.Builder()
        .name("area-size")
        .description("The size of one spot, in blocks: 1 = each block, bigger = squares that many blocks a side (and tall).")
        .defaultValue(1)
        .min(1)
        .sliderRange(1, 16)
        .build()
    );

    private final Setting<Boolean> merge = sgGeneral.add(new BoolSetting.Builder()
        .name("merge-touching")
        .description("Spots that touch count as one (a whole pen or farm gets one number), instead of a number per block.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> items = sgGeneral.add(new BoolSetting.Builder()
        .name("items")
        .description("Count dropped items.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> xp = sgGeneral.add(new BoolSetting.Builder()
        .name("xp-orbs")
        .description("Count experience orbs.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> players = sgGeneral.add(new BoolSetting.Builder()
        .name("players")
        .description("Count other players.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Double> scale = sgRender.add(new DoubleSetting.Builder()
        .name("scale")
        .description("The size of the numbers.")
        .defaultValue(1.25)
        .min(0.5)
        .sliderRange(0.5, 3)
        .build()
    );

    private final Setting<SettingColor> textColor = sgRender.add(new ColorSetting.Builder()
        .name("text-color")
        .description("The number's colour.")
        .defaultValue(new SettingColor(255, 255, 255))
        .build()
    );

    private final Setting<Integer> warnAt = sgRender.add(new IntSetting.Builder()
        .name("warn-at")
        .description("From this many on, the number turns the warn colour (0 = never).")
        .defaultValue(50)
        .min(0)
        .sliderRange(0, 200)
        .build()
    );

    private final Setting<SettingColor> warnColor = sgRender.add(new ColorSetting.Builder()
        .name("warn-color")
        .description("The number's colour from warn-at on.")
        .defaultValue(new SettingColor(255, 90, 90))
        .build()
    );

    private static final class Spot {
        int cx, cy, cz;          // the cell
        double x, z, top;        // where the number goes: over the middle of its entities, above the tallest
        double sumX, sumZ;
        int count;
        String text;
    }

    private final List<Spot> spots = new ArrayList<>();
    private final Map<Long, Spot> byCell = new HashMap<>();
    private static final Vector3d pos = new Vector3d();

    public EntityCount() {
        super(Categories.Render, "entity-count", "Shows how many entities share a spot, as a number above it.");
    }

    @Override
    public void onDeactivate() {
        spots.clear();
    }

    private static long key(int cx, int cy, int cz) {
        return ((long) (cx & 0x3FFFFF) << 42) | ((long) (cz & 0x3FFFFF) << 20) | (cy & 0xFFFFF);
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        spots.clear();
        byCell.clear();
        if (mc.level == null || mc.player == null) return;
        int size = areaSize.get();
        double r2 = range.get() * range.get();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e == mc.player || e.isRemoved()) continue;
            // NOT REAL THINGS IN THE SPOT: what servers stack by the hundred for holograms, NPC names and click boxes --
            // text / block / item displays, markers, interaction boxes, invisible or marker armour stands, potion clouds
            if (e instanceof net.minecraft.world.entity.Display || e instanceof net.minecraft.world.entity.Marker
                || e instanceof net.minecraft.world.entity.Interaction || e instanceof net.minecraft.world.entity.AreaEffectCloud
                || e instanceof net.minecraft.world.entity.OminousItemSpawner) continue;
            if (e instanceof net.minecraft.world.entity.decoration.ArmorStand stand && (stand.isInvisible() || stand.isMarker())) continue;
            if (e.isInvisible() && !(e instanceof net.minecraft.world.entity.LivingEntity)) continue;
            if (e instanceof ItemEntity && !items.get()) continue;
            if (e instanceof ExperienceOrb && !xp.get()) continue;
            if (e instanceof Player && !players.get()) continue;
            if (e.distanceToSqr(mc.player) > r2) continue;
            int cx = Math.floorDiv(e.getBlockX(), size), cy = Math.floorDiv(e.getBlockY(), size), cz = Math.floorDiv(e.getBlockZ(), size);
            Spot s = byCell.computeIfAbsent(key(cx, cy, cz), k -> new Spot());
            s.cx = cx; s.cy = cy; s.cz = cz;
            s.count++;
            s.sumX += e.getX();
            s.sumZ += e.getZ();
            s.top = Math.max(s.top == 0 ? Double.NEGATIVE_INFINITY : s.top, e.getBoundingBox().maxY);
        }

        // ONE NUMBER PER GROUP (user 12-04: "I see 166 floating over the cow pen" -- a number per block, side by side,
        // read as one): cells that touch (any of the 26 around) are one spot -- a pen, a farm's chamber, a pile.
        List<Spot> groups = new ArrayList<>();
        if (merge.get()) {
            java.util.Set<Long> seen = new java.util.HashSet<>();
            java.util.ArrayDeque<Spot> queue = new java.util.ArrayDeque<>();
            for (Map.Entry<Long, Spot> en : byCell.entrySet()) {
                if (!seen.add(en.getKey())) continue;
                Spot g = new Spot();
                g.top = Double.NEGATIVE_INFINITY;
                queue.add(en.getValue());
                while (!queue.isEmpty()) {
                    Spot c = queue.poll();
                    g.count += c.count;
                    g.sumX += c.sumX;
                    g.sumZ += c.sumZ;
                    g.top = Math.max(g.top, c.top);
                    for (int dx = -1; dx <= 1; dx++)
                        for (int dy = -1; dy <= 1; dy++)
                            for (int dz = -1; dz <= 1; dz++) {
                                long k = key(c.cx + dx, c.cy + dy, c.cz + dz);
                                Spot n = byCell.get(k);
                                if (n != null && seen.add(k)) queue.add(n);
                            }
                }
                groups.add(g);
            }
        } else {
            groups.addAll(byCell.values());
        }

        int min = minimum.get();
        for (Spot g : groups) {
            if (g.count < min) continue;
            g.x = g.sumX / g.count;
            g.z = g.sumZ / g.count;
            g.text = Integer.toString(g.count);
            spots.add(g);
        }
    }

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        if (spots.isEmpty()) return;
        TextRenderer text = TextRenderer.get();
        int warn = warnAt.get();
        for (Spot s : spots) {
            pos.set(s.x, s.top + 0.5, s.z);
            // (user 12-04: "expand the number by twice its current size, remove the box around it")
            // A REAL SIZE IN THE WORLD (user 12-04: "it should decrease in size when walking away from it"): shrinks as
            // 1 / distance like a sign would -- this size at 8 blocks, half at 16, a quarter at 32.
            var cam = mc.gameRenderer.mainCamera().position();
            double dist = Math.max(1.0, Math.sqrt((pos.x - cam.x) * (pos.x - cam.x) + (pos.y - cam.y) * (pos.y - cam.y) + (pos.z - cam.z) * (pos.z - cam.z)));
            if (!NametagUtils.to2D(pos, scale.get() * 2 * 8 / dist, false)) continue;
            NametagUtils.begin(pos, event.graphics);
            double w = text.getWidth(s.text, true);
            text.beginBig(event.graphics);
            text.render(s.text, -w / 2, 0, warn > 0 && s.count >= warn ? warnColor.get() : textColor.get(), true);
            text.end();
            NametagUtils.end(event.graphics);
        }
    }

    @Override
    public String getInfoString() {
        int total = 0;
        for (Spot s : spots) total += s.count;
        return spots.isEmpty() ? null : Integer.toString(total);
    }
}
