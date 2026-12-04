/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalComposite;
import baritone.api.pathing.goals.GoalTwoBlocks;
import baritone.api.process.IBaritoneProcess;
import baritone.api.process.IMineProcess;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import baritone.api.utils.BlockOptionalMetaLookup;
import meteordevelopment.meteorclient.MeteorClient;
import net.minecraft.core.BlockPos;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * THE WHOLE VEIN (user 2026-12-04: "sometimes baritone doesnt mine th whole vein of ore, and just goes onto a different one.
 * make sure the bot gets the entire vein before moving on"). Baritone's /mine heads for whichever known ore is cheapest
 * to reach, so after a few blocks of a vein it may go off to another one. While /mine runs, this watches the blocks round
 * the bot: when what it is mining is within 3 blocks, the vein -- every touching block of it (corners count), up to 12
 * blocks away -- is taken over and mined to the last block before /mine picks its next one. Also /mine log: the whole
 * tree. A block that can't be reached (lava next to it, no way in) is let go after 10 s without progress.
 */
public final class VeinFinish implements IBaritoneProcess {
    private static final VeinFinish INSTANCE = new VeinFinish();
    private static final int SEED = 3;        // what is mined, this close -> its vein is finished first
    private static final int REACH = 12;      // how far a vein is followed from the bot
    private static final int MAX = 64;        // blocks in one vein at most
    private static final int STALL_TICKS = 200;

    private static IBaritone registeredOn;
    private static Field filterField;
    private static boolean filterLooked;
    private static List<BlockPos> vein = List.of();
    private static final Set<BlockPos> skip = new HashSet<>();
    private static int bestLeft = Integer.MAX_VALUE, stall;
    private static boolean wasMining;

    private VeinFinish() {}

    public static void tick() {
        register();
        if (mc.player == null || mc.level == null) {
            vein = List.of();
            return;
        }
        IMineProcess mine;
        try {
            mine = BaritoneAPI.getProvider().getPrimaryBaritone().getMineProcess();
        } catch (Throwable t) {
            return;
        }
        boolean mining = mine.isActive();
        if (!mining) {
            if (wasMining) {
                vein = List.of();
                skip.clear();
            }
            wasMining = false;
            return;
        }
        wasMining = true;
        BlockOptionalMetaLookup filter = filter(mine);
        if (filter == null) return;

        // the vein: what is left of the one being mined, plus any target block right by the bot, flood-filled
        BlockPos feet = mc.player.blockPosition();
        ArrayDeque<BlockPos> todo = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        for (BlockPos p : vein) if (match(filter, p, feet)) { todo.add(p); seen.add(p); }
        for (BlockPos p : BlockPos.betweenClosed(feet.offset(-SEED, -SEED, -SEED), feet.offset(SEED, SEED + 1, SEED))) {
            BlockPos q = p.immutable();
            if (!seen.contains(q) && match(filter, q, feet)) { todo.add(q); seen.add(q); }
        }
        List<BlockPos> found = new ArrayList<>();
        while (!todo.isEmpty() && found.size() < MAX) {
            BlockPos p = todo.poll();
            found.add(p);
            for (int dx = -1; dx <= 1; dx++)
                for (int dy = -1; dy <= 1; dy++)
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos q = p.offset(dx, dy, dz);
                        if (seen.add(q) && match(filter, q, feet)) todo.add(q);
                    }
        }
        if (found.isEmpty()) {
            vein = List.of();
            bestLeft = Integer.MAX_VALUE;
            stall = 0;
            return;
        }
        if (found.size() < bestLeft) {
            bestLeft = found.size();
            stall = 0;
        } else if (++stall > STALL_TICKS) {
            skip.addAll(found); // (no progress in 10 s: can't be got at -- leave it to /mine)
            vein = List.of();
            bestLeft = Integer.MAX_VALUE;
            stall = 0;
            return;
        }
        vein = found;
    }

    private static boolean match(BlockOptionalMetaLookup filter, BlockPos p, BlockPos feet) {
        if (Math.abs(p.getX() - feet.getX()) > REACH || Math.abs(p.getY() - feet.getY()) > REACH || Math.abs(p.getZ() - feet.getZ()) > REACH) return false;
        if (skip.contains(p)) return false;
        return filter.has(mc.level.getBlockState(p));
    }

    /** What /mine is after (Baritone keeps it in a private field of its mine process). */
    private static BlockOptionalMetaLookup filter(IMineProcess mine) {
        try {
            if (!filterLooked) {
                filterLooked = true;
                for (Class<?> c = mine.getClass(); c != null && filterField == null; c = c.getSuperclass())
                    for (Field f : c.getDeclaredFields())
                        if (f.getType() == BlockOptionalMetaLookup.class) {
                            f.setAccessible(true);
                            filterField = f;
                            break;
                        }
                if (filterField == null) MeteorClient.LOG.warn("BitClient: whole-vein mining off -- Baritone's mine filter not found");
            }
            return filterField == null ? null : (BlockOptionalMetaLookup) filterField.get(mine);
        } catch (Throwable t) {
            return null;
        }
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
        return !vein.isEmpty();
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        if (calcFailed) {
            skip.addAll(vein); // (no path in at all)
            vein = List.of();
            return new PathingCommand(null, PathingCommandType.DEFER);
        }
        // the same goal /mine gives an ore: stand in it (feet or head), which means mining it out
        Goal g = new GoalComposite(vein.stream().map(GoalTwoBlocks::new).toArray(Goal[]::new));
        return new PathingCommand(g, PathingCommandType.SET_GOAL_AND_PATH);
    }

    /** Temporary: /mine keeps its own state underneath and carries on when the vein is done. */
    @Override
    public boolean isTemporary() {
        return true;
    }

    @Override
    public void onLostControl() {
        // (/stop: cancelEverything)
        vein = List.of();
        skip.clear();
    }

    @Override
    public double priority() {
        return 5; // (above /mine, below the mob guard's 10)
    }

    @Override
    public String displayName0() {
        return "Finishing the vein (" + vein.size() + " left)";
    }
}
