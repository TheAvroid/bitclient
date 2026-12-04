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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * THE MOB GUARD (user 2026-12-04: "what if i type /forward 1000, will it avoid mobs" -> "do the proper option"): whenever
 * Baritone is walking you -- /forward, /goto, /thisway, /explore, /mine, /find meat, /kill, anything -- hostile mobs are
 * kept away from, never fought.
 * <ul>
 * <li>ROUTES: Baritone's own mob avoidance (avoidance on, radius 10 -- set once as a default in BaritoneBits.safeSettings)
 *     plans each path around hostiles.</li>
 * <li>RUN: a hostile within 10 blocks (a creeper 14, within 8 up or down) -> this, a TEMPORARY Baritone process above the
 *     rest, takes the wheel: GoalRunAway (40 blocks) from every hostile within 20, re-aimed every 2 s. What was running underneath
 *     (the /forward goal, the explore, the mine) is paused, not cancelled.</li>
 * <li>RESUME: none within 20 for 2 s -> it lets go and the paused job carries on where it was going (/forward 1000 still
 *     ends 1000 blocks from where you typed it).</li>
 * <li>A mob that doesn't chase (it stands on your road): when it has made you run twice in a minute without following
 *     (moved under 4 blocks while you ran), its trigger shrinks to 5 blocks for a minute, so the walk gets past it instead
 *     of running back and forth for ever. A mob that follows you never gets this.</li>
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

    public static final double DANGER = 10, DANGER_CREEPER = 14, SAFE = 20, PASSING = 5, RUN_TO = 40;
    private static final int CLEAR_TICKS = 40, GIVE_UP_TICKS = 20 * 30, COOLDOWN_TICKS = 20 * 15;

    private static boolean fleeing;
    private static Goal runGoal;
    private static boolean repath;            // (new run-away goal this tick: re-plan now, not at the end of the segment)
    private static int ticks, calm, cooldown;
    private static final Map<Integer, List<Integer>> stillRuns = new HashMap<>(); // mob id -> ages it made you run and did NOT follow
    private static Entity cause;              // (the mob that started this run, and where it stood)
    private static Vec3 causeFrom;
    private static int lastBusy = -1_000_000; // (age a Baritone job / hunt last had you)
    private static boolean touched;           // (you used the controls since that job ended)
    private static final Map<Integer, Integer> passing = new HashMap<>();       // mob id -> age until which it gets PASSING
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
        if (!enabled()) {
            if (fleeing) letGo();
            return;
        }
        try {
            if (!fleeing) {
                if (cooldown > 0 || !armed()) return;
                List<Entity> near = threats(false);
                if (!near.isEmpty()) start(near);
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
        cause = e;
        causeFrom = e.position();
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
        if (fleeing && cause != null && causeFrom != null && cause.position().distanceTo(causeFrom) < 4) {
            // (it stayed put while you ran: in the way, not after you -- twice in a minute and the walk may pass it)
            List<Integer> seen = stillRuns.computeIfAbsent(cause.getId(), k -> new ArrayList<>());
            seen.removeIf(t -> age - t > 20 * 60);
            seen.add(age);
            if (seen.size() >= 2) {
                passing.put(cause.getId(), age + 20 * 60);
                seen.clear();
            }
        }
        fleeing = false;
        runGoal = null;
        cause = null;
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

    /** Hostiles near you, nearest first: within each one's run trigger ({@code all} false), or every one within SAFE. */
    public static List<Entity> threats(boolean all) {
        List<Entity> out = new ArrayList<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!hostile(e)) continue;
            if (Math.abs(e.getY() - mc.player.getY()) > 8) continue; // (a cave under you / a ledge far above: not a threat)
            if (mc.player.distanceTo(e) <= (all ? SAFE : danger(e))) out.add(e);
        }
        out.sort((a, b) -> Double.compare(mc.player.distanceTo(a), mc.player.distanceTo(b)));
        return out;
    }

    /** How close this hostile may come before you run. */
    public static double danger(Entity e) {
        Integer until = passing.get(e.getId());
        if (until != null) {
            if (until > age) return PASSING;
            passing.remove(e.getId());
        }
        return e.getType() == EntityTypes.CREEPER ? DANGER_CREEPER : DANGER;
    }

    public static boolean hostile(Entity e) {
        if (!(e instanceof Enemy) || !(e instanceof LivingEntity le) || !le.isAlive() || e.isRemoved()) return false;
        if (MeatFinder.isQuarry(e)) return false;                        // (what /find meat or /kill is after)
        if (e instanceof Enderman em) return em.isCreepy();              // (only once provoked)
        if (e instanceof ZombifiedPiglin zp) return zp.isAggressive();   // (only once angry)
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
