/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalRunAway;
import baritone.api.process.IBaritoneProcess;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * THE MOB GUARD (user 2026-12-04: "what if i type /forward 1000, will it avoid mobs" -> "do the proper option"): whenever
 * Baritone is walking you -- /forward, /goto, /thisway, /explore, /mine, /find meat, /kill, anything -- hostile mobs are
 * kept away from, never fought.
 * <ul>
 * <li>ROUTES: no mob cost (BaritoneBits.safeSettings: mobAvoidanceCoefficient 1.0) -- Baritone's avoidance can't tell a mob
 *     that can reach you from one behind a wall, and dug out of a tunnel to go round one; `avoidance` on = this guard on.</li>
 * <li>RUN: a hostile coming at you within 10 blocks (a creeper 14, within 8 up or down) -> this, a TEMPORARY Baritone process above the
 *     rest, takes the wheel: GoalRunAway (40 blocks) from every hostile within 20, re-aimed every 2 s. What was running underneath
 *     (the /forward goal, the explore, the mine) is paused, not cancelled.</li>
 * <li>RESUME: none within 20 for 2 s -> it lets go and the paused job carries on where it was going (/forward 1000 still
 *     ends 1000 blocks from where you typed it).</li>
 * <li>Only a mob COMING AT YOU sets it off -- it closed 1.5 blocks on you over the last second (one step was not enough: a
 *     wandering piglin stepped your way now and then) -- or one touching you (2.5 blocks, a creeper 6). A mob wandering
 *     about or standing on your road is left to route avoidance (the nether, 2026-12-04: "the bot keeps going back and
 *     forth, essentially being stuck"). Piglins never count while you wear a piece of gold armour.</li>
 * <li>ONLY A MOB THAT CAN GET AT YOU (user 2026-12-04: "I was in a tunnel, the skeleton clearly couldnt attack me because it
 *     was outside the tunnel, but the bot still avoided it ... if theres no path for the hostile mob to attack, then the
 *     player can be near it"): it sees you (line of sight -- it could shoot, or walk straight over), or it has a walkable
 *     way to you (a short search over the blocks: floor under, two free blocks to stand in, steps of one up / three down,
 *     ~3000 blocks looked at). Flying mobs (ghast, blaze, phantom, vex) need the line of sight. Rechecked each half second.</li>
 * <li>LOOP BREAKER: a third run inside 45 s -> "can't get around them" and the walk carries on for 30 s unguarded.</li>
 * <li>30 s running and still not clear -> it gives up for 15 s and lets the job carry on (a mob as fast as you).</li>
 * <li>AFTER THE WALK: it keeps watching for 60 s after a Baritone job ends (you arrive at the end of a /forward 1000, AFK),
 *     until you touch a movement key, jump, attack or use -- then it is your game again.</li>
 * </ul>
 * Off with {@code #set avoidance false} (one switch for both halves). Hostile = a monster (Enemy), alive; endermen only
 * once provoked, zombified piglins only once angry; never the animal /find meat or /kill is after.
 */
public final class MobGuard implements IBaritoneProcess {
    private static final MobGuard INSTANCE = new MobGuard();
    private static IBaritone registeredOn;

    public static final double DANGER = 10, DANGER_CREEPER = 14, SAFE = 20, RUN_TO = 40;
    private static final int CLEAR_TICKS = 40, GIVE_UP_TICKS = 20 * 30, COOLDOWN_TICKS = 20 * 15;
    private static final double CLOSING = 1.5;          // blocks a mob must have closed on you over the last ~second
    private static final int SAMPLE_EVERY = 5, SAMPLES = 5; // (positions every 5 ticks, 5 kept: ~1 s back)
    private static final int LOOP_RUNS = 3, LOOP_WINDOW = 20 * 45, LOOP_PAUSE = 20 * 30;
    private static final Map<Integer, ArrayDeque<Vec3>> seen = new HashMap<>(); // mob id -> its recent positions, oldest first
    private static final ArrayDeque<Integer> runs = new ArrayDeque<>();          // ages the last runs started
    private static final Map<Integer, int[]> reach = new HashMap<>();             // mob id -> {age checked, 1 can get at you / 0 not}
    private static final int REACH_EVERY = 10, REACH_BUDGET = 3000;

    private static boolean fleeing;
    private static Goal runGoal;
    private static boolean repath;            // (new run-away goal this tick: re-plan now, not at the end of the segment)
    private static int ticks, calm, cooldown;
    private static int lastBusy = -1_000_000; // (age a Baritone job / hunt last had you)
    private static boolean touched;           // (you used the controls since that job ended)
    private static int age;

    private MobGuard() {}

    /** From MeteorClient's tick. */
    public static void tick() {
        age++;
        register();
        if (mc.player == null || mc.level == null) {
            fleeing = false;
            return;
        }
        if (cooldown > 0) cooldown--;
        if (age % SAMPLE_EVERY == 0) sample();
        if (!enabled()) {
            if (fleeing) letGo();
            return;
        }
        try {
            if (!fleeing) {
                if (cooldown > 0 || !armed()) return;
                List<Entity> near = threats(false);
                if (near.isEmpty()) return;
                while (!runs.isEmpty() && age - runs.peekFirst() > LOOP_WINDOW) runs.pollFirst();
                if (runs.size() + 1 >= LOOP_RUNS) { // (third run in 45 s: running isn't getting you past -- let the walk through)
                    say("Can't get around them here -- carrying on for 30 s.");
                    runs.clear();
                    cooldown = LOOP_PAUSE;
                    return;
                }
                runs.addLast(age);
                start(near);
                return;
            }
            ticks++;
            List<Entity> around = threats(true);
            if (around.isEmpty()) {
                if (++calm >= CLEAR_TICKS) {
                    if (!MeatFinder.running()) say("Clear -- carrying on.");
                    letGo();
                }
                return;
            }
            calm = 0;
            if (ticks > GIVE_UP_TICKS) {
                say("Couldn't get clear of it -- carrying on.");
                cooldown = COOLDOWN_TICKS;
                letGo();
                return;
            }
            if (ticks % 40 == 0) aim(around);
        } catch (Throwable t) {
            MeteorClient.LOG.warn("BitClient: mob guard failed", t);
            letGo();
        }
    }

    /** Running from a mob right now (the jobs underneath wait). */
    public static boolean fleeing() {
        return fleeing;
    }

    /** The one switch: Baritone's avoidance setting (#set avoidance false turns the guard off too). */
    public static boolean enabled() {
        try {
            return BaritoneAPI.getSettings().avoidance.value;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    private static void start(List<Entity> near) {
        Entity e = near.get(0);
        say(String.format("A %s is %d blocks %s -- getting away from it...", MeatFinder.name(e), Math.round(mc.player.distanceTo(e)),
            MeatFinder.compass(e.position().subtract(mc.player.position()))));
        fleeing = true;
        ticks = 0;
        calm = 0;
        aim(threats(true));
    }

    private static void aim(List<Entity> from) {
        if (from.isEmpty()) return;
        BlockPos[] at = new BlockPos[from.size()];
        for (int i = 0; i < at.length; i++) at[i] = from.get(i).blockPosition();
        boolean first = runGoal == null;
        runGoal = new GoalRunAway(RUN_TO, at); // (far: a long leg at full sprint -- 24 made 4-block legs, stop-start at half speed)
        repath = first; // (the first aim drops the job's path at once; later ones just steer the next segment -- no stop-start)
    }

    private static void letGo() {
        fleeing = false;
        runGoal = null;
    }

    /** On while a job has you, and for 60 s after one ends until you touch the controls. */
    private static boolean armed() {
        if (busy()) {
            lastBusy = age;
            touched = false;
            return true;
        }
        var o = mc.options;
        if (o.keyUp.isDown() || o.keyDown.isDown() || o.keyLeft.isDown() || o.keyRight.isDown() || o.keyJump.isDown()
            || o.keyAttack.isDown() || o.keyUse.isDown()) touched = true;
        return !touched && age - lastBusy < 20 * 60;
    }

    /** Baritone is walking you somewhere (any job but this one), or a /find meat hunt is on. */
    private static boolean busy() {
        if (MeatFinder.running()) return true;
        try {
            var in = baritone().getPathingControlManager().mostRecentInControl();
            return in.isPresent() && in.get() != INSTANCE;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Hostiles to run from, nearest first. Only a mob COMING AT YOU counts: over the last ~second it closed CLOSING blocks
     * on where you are now (your own walking doesn't count -- both distances are to your position now), within its trigger
     * ({@code all} false) or within SAFE ({@code all} true, staying clear). One touching you (2.5 blocks, a creeper 6)
     * counts whatever it is doing. The rest are left alone.
     */
    public static List<Entity> threats(boolean all) {
        List<Entity> out = new ArrayList<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!hostile(e)) continue;
            if (Math.abs(e.getY() - mc.player.getY()) > 8) continue; // (a cave under you / a ledge far above: not a threat)
            double d = mc.player.distanceTo(e);
            if (d > SAFE) continue;
            if (!canGetAt(e)) continue;                              // (behind a wall, outside your tunnel: leave it be)
            boolean creeper = e.getType() == EntityTypes.CREEPER;
            if (d <= (creeper ? 6 : 2.5)) {
                out.add(e);
                continue;
            }
            if (d > (all ? SAFE : danger(e))) continue;
            ArrayDeque<Vec3> h = seen.get(e.getId());
            if (h == null || h.size() < SAMPLES) continue; // (not watched for a second yet)
            Vec3 then = h.peekFirst(), you = mc.player.position();
            double was = Math.hypot(then.x - you.x, then.z - you.z), now = Math.hypot(e.getX() - you.x, e.getZ() - you.z);
            if (was - now >= CLOSING) out.add(e);
        }
        out.sort((a, b) -> Double.compare(mc.player.distanceTo(a), mc.player.distanceTo(b)));
        return out;
    }

    /** Every SAMPLE_EVERY ticks: where each hostile within SAFE + 8 is (the last SAMPLES kept); gone ones forgotten. */
    private static void sample() {
        java.util.Set<Integer> here = new java.util.HashSet<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!hostile(e) || mc.player.distanceTo(e) > SAFE + 8) continue;
            here.add(e.getId());
            ArrayDeque<Vec3> h = seen.computeIfAbsent(e.getId(), k -> new ArrayDeque<>());
            h.addLast(e.position());
            while (h.size() > SAMPLES) h.pollFirst();
        }
        seen.keySet().retainAll(here);
        reach.keySet().retainAll(here);
    }

    /** It can get at you: sees you, or (on foot) has a walkable way to you. Cached REACH_EVERY ticks per mob. */
    private static boolean canGetAt(Entity e) {
        int[] c = reach.get(e.getId());
        if (c != null && age - c[0] < REACH_EVERY) return c[1] == 1;
        boolean ok;
        if (e instanceof LivingEntity le && le.hasLineOfSight(mc.player)) ok = true;
        else if (e instanceof net.minecraft.world.entity.monster.Ghast || e instanceof net.minecraft.world.entity.monster.Blaze
            || e instanceof net.minecraft.world.entity.monster.Phantom || e instanceof net.minecraft.world.entity.monster.Vex) ok = false;
        else ok = walkable(e.blockPosition(), mc.player.blockPosition());
        reach.put(e.getId(), new int[]{age, ok ? 1 : 0});
        return ok;
    }

    /**
     * A walk from `from` (the mob's feet) to within a block of `to` (yours): breadth-first over standing spots -- floor under
     * (or water), feet + head free -- moving to the 4 sides, one block up (head room above you) or up to three down; inside
     * the box round both + 8, at most REACH_BUDGET spots. Blocks the client has (loaded chunks); unknown = solid.
     */
    private static boolean walkable(BlockPos from, BlockPos to) {
        var level = mc.level;
        int minX = Math.min(from.getX(), to.getX()) - 8, maxX = Math.max(from.getX(), to.getX()) + 8;
        int minZ = Math.min(from.getZ(), to.getZ()) - 8, maxZ = Math.max(from.getZ(), to.getZ()) + 8;
        int minY = Math.min(from.getY(), to.getY()) - 6, maxY = Math.max(from.getY(), to.getY()) + 6;
        java.util.function.Predicate<BlockPos> free = p -> level.getBlockState(p).getCollisionShape(level, p).isEmpty();
        java.util.function.Predicate<BlockPos> stand = p -> free.test(p) && free.test(p.above())
            && (!free.test(p.below()) || !level.getFluidState(p).isEmpty());
        BlockPos start = from;
        for (int i = 0; i < 3 && !stand.test(start); i++) start = start.below(); // (a mob mid-jump: its floor)
        if (!stand.test(start)) start = from;
        ArrayDeque<BlockPos> q = new ArrayDeque<>();
        java.util.HashSet<Long> done = new java.util.HashSet<>();
        q.add(start);
        done.add(start.asLong());
        int looked = 0;
        int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!q.isEmpty() && looked++ < REACH_BUDGET) {
            BlockPos p = q.poll();
            if (Math.abs(p.getX() - to.getX()) <= 1 && Math.abs(p.getZ() - to.getZ()) <= 1 && Math.abs(p.getY() - to.getY()) <= 1) return true;
            for (int[] s : sides) {
                BlockPos side = p.offset(s[0], 0, s[1]);
                if (side.getX() < minX || side.getX() > maxX || side.getZ() < minZ || side.getZ() > maxZ) continue;
                BlockPos next = null;
                if (stand.test(side)) next = side;                                                    // (level)
                else if (free.test(p.above(2)) && stand.test(side.above())) next = side.above();      // (a step up)
                else if (free.test(side) && free.test(side.above()))                                  // (a drop, up to 3)
                    for (int dy = 1; dy <= 3 && next == null; dy++) {
                        BlockPos down = side.below(dy);
                        if (stand.test(down)) next = down;
                        else if (!free.test(down)) break;
                    }
                if (next == null || next.getY() < minY || next.getY() > maxY || !done.add(next.asLong())) continue;
                q.add(next);
            }
        }
        return false;
    }

    /** How close this hostile may come before you run. */
    public static double danger(Entity e) {
        return e.getType() == EntityTypes.CREEPER ? DANGER_CREEPER : DANGER;
    }

    public static boolean hostile(Entity e) {
        if (!(e instanceof Enemy) || !(e instanceof LivingEntity le) || !le.isAlive() || e.isRemoved()) return false;
        if (MeatFinder.isQuarry(e)) return false;                        // (what /find meat or /kill is after)
        if (e instanceof Enderman em) return em.isCreepy();              // (only once provoked)
        if (e instanceof ZombifiedPiglin zp) return zp.isAggressive();   // (only once angry)
        if (e instanceof net.minecraft.world.entity.monster.piglin.Piglin) // (gold armour on: piglins leave you be; brutes never do)
            return !net.minecraft.world.entity.monster.piglin.PiglinAi.isWearingSafeArmor(mc.player);
        return true;
    }

    private static void register() {
        try {
            IBaritone b = baritone();
            if (b == null || b == registeredOn) return;
            b.getPathingControlManager().registerProcess(INSTANCE);
            registeredOn = b;
        } catch (Throwable t) {
            // (Baritone not up yet: next tick)
        }
    }

    private static IBaritone baritone() {
        return BaritoneAPI.getProvider().getPrimaryBaritone();
    }

    private static void say(String s) {
        ChatUtils.info("%s", "Mobs: " + s);
    }

    // --- IBaritoneProcess -------------------------------------------------------------------------------------------

    /**
     * Also THE INVENTORY HOLD (user 2026-12-04: "when the bot is running, I cant move things in my inventory"): while your
     * inventory or a chest/furnace/any container screen is open, a running job stands still -- as you would. The server's
     * anti-cheat (Grim on anarchy.ac) refuses inventory clicks made while walking or turning (vanilla can't move with a
     * screen open), so every item snapped back. Close the screen -> the job carries on. Not while gliding on an elytra
     * (stopping there drops you).
     */
    @Override
    public boolean isActive() {
        if (fleeing && runGoal != null) return true;
        if (!(mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>)) return false;
        if (mc.player == null || mc.player.isFallFlying()) return false;
        if (MeatFinder.running()) return true;
        try {
            IBaritone b = baritone();
            return b.getCustomGoalProcess().isActive() || b.getMineProcess().isActive() || b.getExploreProcess().isActive()
                || b.getFollowProcess().isActive() || b.getGetToBlockProcess().isActive() || b.getBuilderProcess().isActive()
                || b.getFarmProcess().isActive();
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        if (!(fleeing && runGoal != null) || mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>)
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE); // (inventory open: stand still)
        boolean now = repath;
        repath = false;
        return new PathingCommand(runGoal, now ? PathingCommandType.FORCE_REVALIDATE_GOAL_AND_PATH : PathingCommandType.SET_GOAL_AND_PATH);
    }

    /** Temporary: the job underneath keeps its goal and carries on once this lets go. */
    @Override
    public boolean isTemporary() {
        return true;
    }

    @Override
    public void onLostControl() {
        // (/stop -- cancelEverything -- or the guard let go itself)
        letGo();
        // /STOP STOPS THE GUARD TOO (user 2026-12-04: "when I press /stop, I want you to stop everything, the bot keeps fleeing
        // even when I say /stop"): the after-the-walk watch (armed(): 60 s after a job ends, until you touch the controls)
        // counted /stop as a job ending, so the next tick it ran again. Now it is your game at once -- the guard is back
        // with the next job. (Baritone only calls this on cancelEverything: the guard has the top priority.)
        touched = true;
        lastBusy = -1_000_000;
    }

    @Override
    public double priority() {
        return 10;
    }

    @Override
    public String displayName0() {
        if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) return "Waiting -- inventory open";
        return "Getting away from mobs";
    }
}
