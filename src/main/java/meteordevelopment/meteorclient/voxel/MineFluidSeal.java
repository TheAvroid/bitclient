/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.pathing.goals.GoalNear;
import baritone.api.process.IBaritoneProcess;
import baritone.api.process.IMineProcess;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import baritone.api.utils.BlockOptionalMetaLookup;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * WET TARGETS (user 2026-12-04: "im typing /mine obsidian but its taking me in the opposite direction of the obsidian"):
 * Baritone never breaks a block with water or lava beside it or on top (the liquid would pour into its path), so the
 * obsidian of a lava pool -- nearly always touching lava or water -- doesn't count for /mine at all: it walked off to
 * the nearest DRY one, wherever that was, or went exploring. While /mine runs, when the nearest block it is after is a
 * wet one, this walks up to it and seals the liquid off the way a player does -- a throwaway block (cobblestone, dirt...)
 * placed into each liquid cell beside or above it, by right-clicking the block's own face on that side. Dry, it is an
 * ordinary target and /mine takes it. One that can't be got at (no path, no blocks, 15 s without sealing) is left alone.
 * The liquid BELOW a block doesn't matter to Baritone and is left as it is.
 */
public final class MineFluidSeal implements IBaritoneProcess {
    private static final MineFluidSeal INSTANCE = new MineFluidSeal();
    private static final int R = 24, RY = 12;   // the search round the bot
    private static final int SCAN_EVERY = 10, GIVE_UP = 300;
    private static final double REACH = 4.4;    // eye to the block's centre
    private static final Direction[] SIDES = {Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};

    private static IBaritone registeredOn;
    private static BlockPos target;
    private static final Set<BlockPos> skip = new HashSet<>();
    private static int scanTimer, useTimer, stall;
    private static boolean wasMining;

    private MineFluidSeal() {}

    /** Every client tick (MeteorClient). */
    public static void tick() {
        register();
        // TEMP DIAG 2026-12-05 (user: "im trying to mine obsidian but it keeps resetting"): one line a tick while a block
        // is being dug -- what, how far, the progress, the held slot / item and what else is going on. REMOVE when found.
        if (mc.player != null && mc.level != null && mc.gameMode != null && mc.gameMode.isDestroying()) {
            meteordevelopment.meteorclient.mixin.MultiPlayerGameModeAccessor g = (meteordevelopment.meteorclient.mixin.MultiPlayerGameModeAccessor) mc.gameMode;
            BlockPos at = g.meteor$getCurrentBreakingBlockPos();
            MeteorClient.LOG.info("BitClient DIAG dig {} {} dist {} reach {} progress {} slot {} item {} using {} ground {} water {} attackKey {} freecam {}",
                at.toShortString(), mc.level.getBlockState(at).getBlock().getName().getString(),
                String.format("%.2f", mc.player.getEyePosition().distanceTo(Vec3.atCenterOf(at))),
                String.format("%.2f", mc.player.blockInteractionRange()),
                String.format("%.3f", g.meteor$getBreakingProgress()),
                mc.player.getInventory().getSelectedSlot(), mc.player.getMainHandItem().getItem().toString(),
                mc.player.isUsingItem(), mc.player.onGround(), mc.player.isInWater(), mc.options.keyAttack.isDown(),
                meteordevelopment.meteorclient.systems.modules.Modules.get().isActive(meteordevelopment.meteorclient.systems.modules.render.Freecam.class));
        }
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            target = null;
            return;
        }
        IMineProcess mine;
        try {
            mine = BaritoneAPI.getProvider().getPrimaryBaritone().getMineProcess();
        } catch (Throwable t) {
            return;
        }
        if (!mine.isActive()) {
            if (wasMining) {
                target = null;
                skip.clear();
            }
            wasMining = false;
            return;
        }
        wasMining = true;
        if (useTimer > 0) useTimer--;
        BlockOptionalMetaLookup filter = VeinFinish.filter(mine);
        if (filter == null) {
            target = null;
            return;
        }
        if (target != null) {
            if (!VeinFinish.filterHas(filter, mc.level.getBlockState(target))) {   // (gone: mined, or changed)
                target = null;
            } else if (wet(target).isEmpty()) {
                MeteorClient.LOG.info("BitClient mine: sealed the liquid round {} -- /mine can take it now", target.toShortString());
                target = null;
                scanTimer = 0;
            } else if (++stall > GIVE_UP) {
                MeteorClient.LOG.info("BitClient mine: couldn't seal {} in 15 s -- left alone", target.toShortString());
                skip.add(target);
                target = null;
            }
        }
        if (--scanTimer > 0 || target != null) return;
        scanTimer = SCAN_EVERY;

        // the nearest block /mine is after; if it is a wet one, it is sealed first
        BlockPos feet = mc.player.blockPosition();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        boolean bestWet = false;
        for (BlockPos p : BlockPos.betweenClosed(feet.offset(-R, -RY, -R), feet.offset(R, RY, R))) {
            double d = p.distSqr(feet);
            if (d >= bestD || !VeinFinish.filterHas(filter, mc.level.getBlockState(p))) continue;
            BlockPos q = p.immutable();
            boolean w = !wet(q).isEmpty();
            if (w && skip.contains(q)) continue;
            best = q;
            bestD = d;
            bestWet = w;
        }
        if (best == null || !bestWet) return;
        if (!TopClimb.blocks().found()) {
            skip.add(best);
            MeteorClient.LOG.info("BitClient mine: {} has liquid beside it and there are no blocks to seal it with", best.toShortString());
            return;
        }
        target = best;
        stall = 0;
        MeteorClient.LOG.info("BitClient mine: nearest target {} has water/lava beside it -- sealing it first", best.toShortString());
    }

    /** The liquid cells beside or on top of p (the ones Baritone won't break next to). */
    private static List<BlockPos> wet(BlockPos p) {
        List<BlockPos> out = new ArrayList<>(0);
        for (Direction d : SIDES) {
            BlockPos q = p.relative(d);
            if (!mc.level.getFluidState(q).isEmpty()) out.add(q);
        }
        return out;
    }

    private static void seal(BlockPos t) {
        List<BlockPos> w = wet(t);
        if (w.isEmpty()) return;
        FindItemResult b = TopClimb.blocks();
        if (!b.found()) {
            skip.add(t);
            target = null;
            return;
        }
        useTimer = 4;
        if (!b.isHotbar()) {   // (from the bag into the hotbar first)
            int to = 8;
            for (int i = 0; i < 9; i++) if (mc.player.getInventory().getItem(i).isEmpty()) { to = i; break; }
            InvUtils.move().from(b.slot()).toHotbar(to);
            return;
        }
        InvUtils.swap(b.slot(), false);
        BlockPos f = w.get(0);
        Direction dir = Direction.getApproximateNearest(f.getX() - t.getX(), f.getY() - t.getY(), f.getZ() - t.getZ());
        Vec3 hit = Vec3.atCenterOf(t).add(dir.getStepX() * 0.5, dir.getStepY() * 0.5, dir.getStepZ() * 0.5);
        Rotations.rotate(Rotations.getYaw(hit), Rotations.getPitch(hit), () -> {
            // (the target's own face on the liquid's side: the block goes into the liquid cell, as a placed block does)
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(hit, dir, t, false));
            mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getMainHandItem().getInteractAnimation(), false);
        });
    }

    private static void register() {
        try {
            IBaritone b = BaritoneAPI.getProvider().getPrimaryBaritone();
            if (b == null || b == registeredOn) return;
            b.getPathingControlManager().registerProcess(INSTANCE);
            registeredOn = b;
        } catch (Throwable t) {
            // (Baritone not up yet: next tick)
        }
    }

    // --- IBaritoneProcess -------------------------------------------------------------------------------------------

    @Override
    public boolean isActive() {
        return target != null;
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        if (target == null) return new PathingCommand(null, PathingCommandType.DEFER);
        if (calcFailed) {
            MeteorClient.LOG.info("BitClient mine: no path to {} to seal it -- left alone", target.toShortString());
            skip.add(target);
            target = null;
            return new PathingCommand(null, PathingCommandType.DEFER);
        }
        if (mc.player.getEyePosition().distanceTo(Vec3.atCenterOf(target)) <= REACH) {
            if (useTimer <= 0 && isSafeToCancel) seal(target);
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }
        return new PathingCommand(new GoalNear(target, 2), PathingCommandType.SET_GOAL_AND_PATH);
    }

    /** Temporary: /mine keeps its own state underneath and takes the block once it is dry. */
    @Override
    public boolean isTemporary() {
        return true;
    }

    @Override
    public void onLostControl() {
        target = null;
        skip.clear();
    }

    @Override
    public double priority() {
        return 6; // (above /mine and the vein's 5, below the mob guard's 10)
    }

    @Override
    public String displayName0() {
        return "Sealing the water / lava round " + (target == null ? "a target" : target.toShortString());
    }
}
