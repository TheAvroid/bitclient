/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import baritone.api.BaritoneAPI;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * /down DIGS STRAIGHT DOWN (user 2026-12-05: "add a command to bitclient called /down. it digs straight down"): the
 * block under the feet is dug (every column the body stands on), the player drops into the hole, again. TopClimb's dig
 * (Meteor's breakBlock on the block itself, so freecam works). Safe like a careful player digging down by hand: it stops
 * BEFORE the dig that would open onto water or lava (in the block, beside it or under it), a cave or any drop (it only
 * digs when there is solid ground one block further down to land on), bedrock, or the bottom of the world. /stop and
 * left Alt end it.
 */
public final class DigDown {
    private static boolean running;
    private static int dug, digTicks, lastFeet;

    private DigDown() {}

    public static boolean running() {
        return running;
    }

    public static void start() {
        if (mc.player == null || mc.level == null) return;
        MeatFinder.stop(null);
        CraftBot.stop(null);
        TopClimb.stop(null);
        try {
            BaritoneAPI.getProvider().getPrimaryBaritone().getPathingBehavior().cancelEverything();
        } catch (Throwable ignored) {
        }
        String why = blocked(mc.player.getBlockY());
        if (why != null) {
            say("Not digging -- " + why + ".");
            return;
        }
        running = true;
        dug = digTicks = 0;
        lastFeet = mc.player.getBlockY();
        say("Digging down -- /stop or left Alt to end.");
    }

    public static void stop(String why) {
        if (!running) return;
        running = false;
        mc.options.keyAttack.setDown(false);
        if (why != null) say(why + (dug > 0 ? " (" + dug + " blocks down)" : ""));
    }

    /** Every client tick (MeteorClient.onTick). */
    public static void tick() {
        if (!running) return;
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            running = false;
            return;
        }
        // (an inventory or chest open: hands off until it closes; ESC, chat and settings keep it digging, as /top)
        if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) {
            mc.options.keyAttack.setDown(false);
            return;
        }
        int feet = mc.player.getBlockY();
        if (feet < lastFeet) {
            dug += lastFeet - feet;
            lastFeet = feet;
            digTicks = 0;
        }
        if (!mc.player.onGround()) return;   // (still dropping into the hole)

        List<BlockPos> floor = columns(feet - 1);
        BlockPos next = null;
        for (BlockPos p : floor) {
            if (!mc.level.getBlockState(p).getCollisionShape(mc.level, p).isEmpty()) {
                next = p;
                break;
            }
        }
        if (next == null) return;   // (all dug: the fall starts next tick)

        // checked before EVERY block, not once a layer: the next dig is the one that can open onto lava
        String why = blocked(feet);
        if (why != null) {
            stop("Stopped -- " + why + ".");
            return;
        }
        BlockState s = mc.level.getBlockState(next);
        bestTool(s);
        look(Vec3.atCenterOf(next).add(0, 0.5, 0));
        meteordevelopment.meteorclient.utils.world.BlockUtils.breakBlock(next.immutable(), true);
        if (++digTicks > 600) stop("Stopped -- couldn't dig through.");
    }

    // -----------------------------------------------------------------------------------------------------------------

    /** Why the layer under feet must not be dug, or null when it is safe. */
    private static String blocked(int feet) {
        int y = feet - 1;
        if (y - 1 < mc.level.getMinY()) return "the bottom of the world";
        List<BlockPos> floor = columns(y);
        for (BlockPos p : floor) {
            BlockState s = mc.level.getBlockState(p);
            if (!s.getCollisionShape(mc.level, p).isEmpty() && s.getDestroySpeed(mc.level, p) < 0)
                return s.getBlock().getName().getString().toLowerCase(Locale.ROOT) + " below";
            // the block itself, the four beside it (they become the shaft's walls) and the one under it
            String f = fluid(p);
            if (f == null) f = fluid(p.below());
            for (Direction d : Direction.Plane.HORIZONTAL) {
                if (f != null) break;
                BlockPos side = p.relative(d);
                if (!floor.contains(side)) f = fluid(side);
            }
            if (f != null) return f + " below";
            // somewhere to land: solid ground straight under the dug block (no caves, no drops)
            BlockPos land = p.below();
            if (mc.level.getBlockState(land).getCollisionShape(mc.level, land).isEmpty()) return "open space below (a cave or a drop)";
        }
        return null;
    }

    private static String fluid(BlockPos p) {
        var f = mc.level.getFluidState(p);
        if (f.isEmpty()) return null;
        return f.is(FluidTags.LAVA) ? "lava" : "water";
    }

    /** The block positions at height y the player's body spans (1, 2 or 4 when it stands across an edge). */
    private static List<BlockPos> columns(int y) {
        AABB bb = mc.player.getBoundingBox();
        List<BlockPos> out = new ArrayList<>();
        for (int x = (int) Math.floor(bb.minX + 1e-3); x <= (int) Math.floor(bb.maxX - 1e-3); x++)
            for (int z = (int) Math.floor(bb.minZ + 1e-3); z <= (int) Math.floor(bb.maxZ - 1e-3); z++)
                out.add(new BlockPos(x, y, z));
        return out;
    }

    private static void bestTool(BlockState s) {
        int best = -1;
        float speed = 1;
        for (int i = 0; i < 9; i++) {
            ItemStack st = mc.player.getInventory().getItem(i);
            float v = st.getDestroySpeed(s);
            if (v > speed) {
                speed = v;
                best = i;
            }
        }
        if (best >= 0) meteordevelopment.meteorclient.utils.player.InvUtils.swap(best, false);
    }

    private static void look(Vec3 at) {
        Vec3 d = at.subtract(mc.player.getEyePosition());
        double h = Math.sqrt(d.x * d.x + d.z * d.z);
        if (h > 1e-3) mc.player.setYRot((float) Math.toDegrees(Math.atan2(d.z, d.x)) - 90f);
        mc.player.setXRot((float) Math.toDegrees(-Math.atan2(d.y, h)));
    }

    private static void say(String s) {
        ChatUtils.info("%s", "Down: " + s);
    }
}
