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
 * <li>ROUTES: Baritone's own mob avoidance (avoidance on, radius 10 -- set once as a default in BaritoneBits.safeSettings)
 *     plans each path around hostiles.</li>
 * <li>RUN: a hostile coming at you within 10 blocks (a creeper 14, within 8 up or down) -> this, a TEMPORARY Baritone process above the
 *     rest, takes the wheel: GoalRunAway (40 blocks) from every hostile within 20, re-aimed every 2 s. What was running underneath
 *     (the /forward goal, the explore, the mine) is paused, not cancelled.</li>
 * <li>RESUME: none within 20 for 2 s -> it lets go and the paused job carries on where it was going (/forward 1000 still
 *     ends 1000 blocks from where you typed it).</li>
 * <li>Only a mob COMING AT YOU sets it off -- it closed 1.5 blocks on you over the last second (one step was not enough: a
 *     wandering piglin stepped your way now and then) -- or one touching you (2.5 blocks, a creeper 6). A mob wandering
 *     about or standing on your road is left to route avoidance (the nether, 2026-12-04: "the bot keeps going back and
 *     forth, essentially being stuck"). Piglins never count while you wear a piece of gold armour.</li>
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
     * counts whatever it is doing. The rest are left to route avoidance.
     */
    public static List<Entity> threats(boolean all) {
        List<Entity> out = new ArrayList<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!hostile(e)) continue;
            if (Math.abs(e.getY() - mc.player.getY()) > 8) continue; // (a cave under you / a ledge far above: not a threat)
            double d = mc.player.distanceTo(e);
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

    @Override
    public boolean isActive() {
        return fleeing && runGoal != null;
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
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
    }

    @Override
    public double priority() {
        return 10;
    }

    @Override
    public String displayName0() {
        return "Getting away from mobs";
    }
}
