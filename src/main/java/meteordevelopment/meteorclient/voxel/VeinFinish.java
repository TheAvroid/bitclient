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
    // TREES (user 2026-12-04: "make sure when mining logs in trees, you get the whole tree"): a tree is followed much
    // higher (a jungle or mega spruce trunk runs 30 blocks up), may be far bigger (a 2x2 jungle trunk + branches), and is
    // picked up from further off (Baritone fells the bottom log from 4.5 blocks away, then wanders).
    private static final int LOG_SEED = 5, LOG_REACH_UP = 40, LOG_MAX = 320;

    private static IBaritone registeredOn;
    private static Field filterField;
    private static boolean filterLooked;
    private static List<BlockPos> vein = List.of();
    private static final Set<BlockPos> skip = new HashSet<>();
    private static int stall;
    /** each ore's deepslate twin (iron_ore <-> deepslate_iron_ore), or itself -- see match() */
    private static final java.util.Map<net.minecraft.world.level.block.Block, net.minecraft.world.level.block.Block> TWIN = new java.util.HashMap<>();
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
        boolean logs = miningLogs(filter);
        int seed = logs ? LOG_SEED : SEED, max = logs ? LOG_MAX : MAX;
        ArrayDeque<BlockPos> todo = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        for (BlockPos p : vein) if (match(filter, p, feet)) { todo.add(p); seen.add(p); }
        for (BlockPos p : BlockPos.betweenClosed(feet.offset(-seed, -seed, -seed), feet.offset(seed, seed + 1, seed))) {
            BlockPos q = p.immutable();
            if (!seen.contains(q) && match(filter, q, feet)) { todo.add(q); seen.add(q); }
        }
        List<BlockPos> found = new ArrayList<>();
        while (!todo.isEmpty() && found.size() < max) {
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
            if (!vein.isEmpty()) MeteorClient.LOG.info("BitClient vein: finished");
            vein = List.of();
            stall = 0;
            return;
        }
        // PROGRESS = a block of the vein got mined (user 2026-12-04: "your still skipping over iron when mining a vein of
        // iron"): it was "fewer blocks left than ever", but each block broken can uncover more of the vein (the server
        // hides ore that touches no air), so a big vein never got smaller for 10 s and was dropped half mined.
        boolean mined = false;
        for (BlockPos p : vein) if (!filterHas(filter, mc.level.getBlockState(p))) { mined = true; break; }
        // (a HARD block gets 30 s more -- user 2026-12-04, /mine obsidian: one takes 9.4 s even with a diamond pickaxe,
        //  and the vein was dropped at 10 s, just before the first one broke)
        float hardest = 0;
        for (BlockPos p : found) hardest = Math.max(hardest, mc.level.getBlockState(p).getDestroySpeed(mc.level, p));
        int limit = STALL_TICKS + (hardest >= 10 ? 600 : 0);
        if (mined || (mc.gameMode != null && mc.gameMode.isDestroying())) stall = 0;
        else if (++stall > limit) {
            skip.addAll(found); // (nothing mined in 10 s: can't be got at -- leave it to /mine)
            MeteorClient.LOG.info("BitClient vein: gave up on {} blocks near {} (nothing mined in {} s)", found.size(), found.get(0), limit / 20);
            vein = List.of();
            stall = 0;
            return;
        }
        if (vein.isEmpty()) MeteorClient.LOG.info("BitClient vein: {} {} to finish, from {}", found.size(), logs ? "logs" : "blocks", found.get(0).toShortString());
        vein = found;
    }

    private static boolean match(BlockOptionalMetaLookup filter, BlockPos p, BlockPos feet) {
        if (Math.abs(p.getX() - feet.getX()) > REACH || Math.abs(p.getZ() - feet.getZ()) > REACH) return false;
        int dy = p.getY() - feet.getY();
        if (dy < -REACH) return false;
        if (skip.contains(p)) return false;
        var state = mc.level.getBlockState(p);
        if (!filterHas(filter, state)) return false;
        return dy <= (state.is(net.minecraft.tags.BlockTags.LOGS) ? LOG_REACH_UP : REACH); // (a tree: all the way up)
    }

    private static Object logsFilter;
    private static boolean logsAnswer;

    /** Is /mine after logs (any wood)? Asked of the filter once per /mine. */
    private static boolean miningLogs(BlockOptionalMetaLookup filter) {
        if (filter != logsFilter) {
            logsFilter = filter;
            logsAnswer = false;
            for (var h : net.minecraft.core.registries.BuiltInRegistries.BLOCK.getTagOrEmpty(net.minecraft.tags.BlockTags.LOGS))
                if (filter.has(h.value().defaultBlockState())) { logsAnswer = true; break; }
        }
        return logsAnswer;
    }

    /** TunnelMining: no straight-tunnel rule while felling trees (leaves overhead are not rock). */
    public static boolean miningLogsNow() {
        try {
            BlockOptionalMetaLookup f = filter(BaritoneAPI.getProvider().getPrimaryBaritone().getMineProcess());
            return f != null && miningLogs(f);
        } catch (Throwable t) {
            return false;
        }
    }

    /** What /mine is after, or its ore's deepslate twin (a vein near y 0 is both: iron_ore + deepslate_iron_ore). */
    static boolean filterHas(BlockOptionalMetaLookup filter, net.minecraft.world.level.block.state.BlockState state) {
        if (filter.has(state)) return true;
        net.minecraft.world.level.block.Block twin = TWIN.computeIfAbsent(state.getBlock(), b -> {
            String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getPath();
            if (!id.endsWith("_ore")) return b;
            String t = id.startsWith("deepslate_") ? id.substring("deepslate_".length()) : "deepslate_" + id;
            net.minecraft.resources.Identifier r = net.minecraft.resources.Identifier.withDefaultNamespace(t);
            return net.minecraft.core.registries.BuiltInRegistries.BLOCK.containsKey(r) ? net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(r) : b;
        });
        return twin != state.getBlock() && filter.has(twin.defaultBlockState());
    }

    /** What /mine is after (Baritone keeps it in a private field of its mine process). */
    static BlockOptionalMetaLookup filter(IMineProcess mine) {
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
        // MINE WHAT IS IN REACH (user 2026-12-05: "when you are mining trees, you are still not mining the whole tree before
        // moving onto the next one ... also fix this for the ores"): the goal below only WALKS -- Baritone breaks just the
        // blocks in its way, and the rest of the vein in reach (a trunk's top, a branch, ore beside the tunnel) was never
        // dug; with no way to stand in them the bot gave up and /mine took it to the next tree. Now every block of the vein
        // that can be hit from here is mined first, the way /mine itself does it (look, then hold the click; best tool),
        // standing still -- and only then does the bot walk on to the rest.
        try {
            IBaritone b = BaritoneAPI.getProvider().getPrimaryBaritone();
            baritone.api.utils.IPlayerContext ctx = b.getPlayerContext();
            double reach = ctx.playerController().getBlockReachDistance();
            BlockPos best = null;
            baritone.api.utils.Rotation bestRot = null;
            double bestD = Double.MAX_VALUE;
            net.minecraft.world.phys.Vec3 eye = mc.player.getEyePosition();
            for (BlockPos p : vein) {
                if (mc.level.getBlockState(p).isAir()) continue;   // (broken this tick: the vein catches up next tick)
                java.util.Optional<baritone.api.utils.Rotation> r = baritone.api.utils.RotationUtils.reachable(ctx, p, reach);
                if (r.isEmpty()) continue;
                double d = eye.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(p));
                if (d < bestD) {
                    bestD = d;
                    best = p;
                    bestRot = r.get();
                }
            }
            if (best != null) {
                b.getLookBehavior().updateTarget(bestRot, true);
                bestTool(best);
                if (ctx.isLookingAt(best) || ctx.playerRotations().isReallyCloseTo(bestRot))
                    b.getInputOverrideHandler().setInputForceState(baritone.api.utils.input.Input.CLICK_LEFT, true);
                return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
            }
        } catch (Throwable t) {
            MeteorClient.LOG.warn("BitClient vein: mining in reach failed", t);
        }
        if (calcFailed) {
            MeteorClient.LOG.info("BitClient vein: no path to {} blocks near {} -- left to /mine", vein.size(), vein.isEmpty() ? null : vein.get(0));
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

    /** The hotbar's fastest item for this block into the hand (as Baritone's autoTool, when that is on). */
    private static void bestTool(BlockPos p) {
        try {
            if (!BaritoneAPI.getSettings().autoTool.value) return;
        } catch (Throwable t) {
            return;
        }
        net.minecraft.world.level.block.state.BlockState st = mc.level.getBlockState(p);
        var inv = mc.player.getInventory();
        int slot = inv.getSelectedSlot();
        float speed = inv.getItem(slot).getDestroySpeed(st);
        for (int i = 0; i < 9; i++) {
            float sp = inv.getItem(i).getDestroySpeed(st);
            if (sp > speed + 0.01f) {
                speed = sp;
                slot = i;
            }
        }
        if (slot != inv.getSelectedSlot()) meteordevelopment.meteorclient.utils.player.InvUtils.swap(slot, false);
    }
}
