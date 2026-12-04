/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalNear;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.entity.Target;
import meteordevelopment.meteorclient.utils.player.SwingMode;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * /find meat -- THE HUNT (user 2026-12-03: "implement a new mechanic in the bot. /find meat. this commands tries to locate
 * any form of life that drops food, such as chickens, pigs, cows, etc. ignore zombies" + "once the life is found, kill it and
 * collect the meat drop" + "then it moves onto another life form"):
 * <ol>
 * <li>LOOK: the nearest grown animal whose drops are food -- cow, mooshroom, pig, chicken, sheep, rabbit, hoglin; cod,
 *     salmon, tropical fish counted twice as far (land first) -- among the loaded entities. None: Baritone explores outward
 *     until one shows up (3 minutes, then it gives up).</li>
 * <li>HUNT: Baritone walks to it (re-aimed each second as it wanders); in reach, you face it and hit it whenever the attack
 *     has recharged, with the best weapon in the hotbar (a sword, else an axe).</li>
 * <li>COLLECT: once it dies, every food item lying within 6 blocks of where it fell is walked over (picked up), up to 10 s.</li>
 * <li>Then back to 1 -- the next animal -- until /stop.</li>
 * </ol>
 * Never a zombie of any kind (rotten flesh is not meat) and never a baby (they drop nothing).
 */
public final class MeatFinder {
    private MeatFinder() {}

    private static final int IDLE = 0, LOOKING = 1, HUNTING = 2, COLLECTING = 3;
    private static int state = IDLE;
    private static int ticks;          // ticks in this state
    private static Entity target;
    private static Vec3 fellAt;
    private static boolean exploring;
    private static int kills;
    private static Set<Integer> skipped;   // (entities it could not reach this hunt)
    private static boolean hitQueued;       // (a hit waiting for its rotation to reach the server)
    private static int queuedAt;
    private static int facedTicks;          // (ticks in a row you have faced it: from 2 on, the server has that aim)
    private static boolean subscribed;
    private static int hitAt = -1000;       // (diagnosis: the tick a hit went out, to read the animal 6 ticks later)
    private static float hpAtHit;
    private static int foodBefore;          // (food in the bag as the animal fell: the pickup is told after)
    private static EntityType<?> only;      // /kill <mob>: hunt just this kind, any age, and stop once one is dead (null = /find meat)

    /**
     * /kill squid (user 2026-12-03: "implement a command like /kill squid, then find a squid and kills it"): the same hunt
     * as /find meat -- look, explore if none is loaded, walk over, face it, hit it like a click -- for one mob of that kind;
     * done when it dies. Players are never a /kill target (that name goes to the server's own /kill instead).
     */
    public static void kill(EntityType<?> type) {
        if (mc.player == null || mc.level == null) return;
        stop(null);
        CraftBot.stop(null);
        if (!subscribed) {
            subscribed = true;
            MeteorClient.EVENT_BUS.subscribe(MeatFinder.class);
        }
        only = type;
        kills = 0;
        skipped = new HashSet<>();
        say("Looking for a " + type.getDescription().getString().toLowerCase(java.util.Locale.ROOT) + " to kill -- /stop to end.");
        look();
    }

    private static Set<EntityType<?>> LAND() {
        return Set.of(EntityTypes.COW, EntityTypes.MOOSHROOM, EntityTypes.PIG, EntityTypes.CHICKEN, EntityTypes.SHEEP, EntityTypes.RABBIT, EntityTypes.HOGLIN);
    }

    private static Set<EntityType<?>> FISH() {
        return Set.of(EntityTypes.COD, EntityTypes.SALMON, EntityTypes.TROPICAL_FISH);
    }

    public static void command(String what) {
        if (mc.player == null || mc.level == null) return;
        if (!what.strip().equalsIgnoreCase("meat")) {
            say("Try /find meat.");
            return;
        }
        stop(null);
        CraftBot.stop(null);
        only = null;
        if (!subscribed) { // (the hit goes out in the tick's PRE -- see onPreTick)
            subscribed = true;
            MeteorClient.EVENT_BUS.subscribe(MeatFinder.class);
        }
        kills = 0;
        skipped = new HashSet<>();
        say("Hunting for meat -- /stop to end.");
        look();
    }

    public static void stop(String why) {
        if (state == IDLE) return;
        state = IDLE;
        target = null;
        exploring = false;
        cancelBaritone();
        if (why != null) say(why + (kills > 0 ? " (" + kills + " hunted)" : ""));
    }

    public static boolean running() {
        return state != IDLE;
    }

    public static void tick() {
        if (state == IDLE) return;
        if (mc.player == null || mc.level == null) {
            state = IDLE;
            return;
        }
        if (mc.player.isDeadOrDying()) {
            stop("Stopped -- you died.");
            return;
        }
        try {
            ticks++;
            switch (state) {
                case LOOKING -> looking();
                case HUNTING -> hunting();
                case COLLECTING -> collecting();
                default -> {}
            }
        } catch (Throwable t) {
            MeteorClient.LOG.warn("BitClient: /find meat failed", t);
            stop("Stopped -- something went wrong (in the log).");
        }
    }

    /**
     * THE HIT, AS A CLICK IS (user 2026-12-03, anarchy.ac: "find meat still doesnt work, the animals are not taking damage";
     * the log: every hit sent, health never moved): a hit sent AFTER the tick's movement packet -- Meteor's Rotations
     * callback, and before that our own tick (Post) -- is a "post" packet to anti-cheat (Grim) and is thrown away. A
     * player's click goes out BEFORE it, aimed by the rotation the server already has. So: face it each tick (Post), and
     * once you have faced it 2 ticks running (that aim has reached the server) hit it here, in the tick's PRE.
     */
    @EventHandler
    private static void onPreTick(TickEvent.Pre event) {
        if (state != HUNTING || mc.player == null || mc.gameMode == null || target == null || !target.isAlive() || target.isRemoved()) return;
        if (facedTicks < 2 || mc.player.distanceTo(target) > mc.player.entityInteractionRange() - 0.2) return;
        if (mc.player.getAttackStrengthScale(0.5f) < 1f) return;
        MeteorClient.LOG.info("BitClient find: HIT {} at dist {} (pre-tick, faced {} ticks)", name(target), String.format("%.2f", mc.player.distanceTo(target)), facedTicks);
        if (target instanceof LivingEntity le) hpAtHit = le.getHealth();
        hitAt = ticks;
        mc.gameMode.attack(mc.player, target);
        SwingMode.of(true).attackSwing(InteractionHand.MAIN_HAND);
    }

    // ---------------------------------------------------------------------------------------------------------------

    private static void look() {
        facedTicks = 0;
        hitQueued = false;
        state = LOOKING;
        ticks = 0;
        target = null;
        exploring = false;
    }

    private static void looking() {
        Entity e = nearest();
        if (e != null) {
            if (exploring) cancelBaritone();
            exploring = false;
            hunt(e);
            return;
        }
        if (!exploring) {
            exploring = true;
            say(only != null ? "No " + only.getDescription().getString().toLowerCase(java.util.Locale.ROOT) + " in sight -- exploring until one turns up..."
                : "No meat in sight -- exploring until some turns up...");
            baritone().getExploreProcess().explore(mc.player.getBlockX(), mc.player.getBlockZ());
        }
        if (ticks > 20 * 180) stop(only != null ? "Stopped -- none found in 3 minutes of looking." : "Stopped -- no meat found in 3 minutes of looking.");
    }

    private static void hunt(Entity e) {
        target = e;
        state = HUNTING;
        ticks = 0;
        say(String.format("Found a %s, %d blocks %s -- hunting it...", name(e), Math.round(mc.player.distanceTo(e)),
            compass(e.position().subtract(mc.player.position()))));
        baritone().getCustomGoalProcess().setGoalAndPath(new GoalNear(e.blockPosition(), 1));
    }

    private static void hunting() {
        if (target == null || target.isRemoved() || !target.isAlive()) {
            Vec3 at = target != null ? target.position() : mc.player.position();
            boolean died = target != null && (!target.isAlive() || (target instanceof LivingEntity le && le.isDeadOrDying()));
            if (died && only != null) { // (/kill: one is enough)
                say("Killed the " + name(target) + ".");
                kills = 0;
                stop(null);
                return;
            }
            if (died) {
                kills++;
                say("Got the " + name(target) + " -- picking up the meat...");
                fellAt = at;
                foodBefore = foodCount();
                state = COLLECTING;
                ticks = 0;
                cancelBaritone();
            } else look(); // (gone out of range / despawned)
            return;
        }
        double reach = mc.player.entityInteractionRange() - 0.2;
        // DIAGNOSIS (user 2026-12-03: "find meat still doesnt work, the animals are not taking damage" on anarchy.ac): each
        // second the distance / swing / queue / path state, and 6 ticks after each hit whether it hurt -- in latest.log
        if (target instanceof LivingEntity tle) {
            if (ticks % 20 == 0) MeteorClient.LOG.info("BitClient find: {} dist {} reach {} swing {} queued {} pathing {} hp {}", name(target),
                String.format("%.2f", mc.player.distanceTo(target)), String.format("%.2f", reach), String.format("%.2f", mc.player.getAttackStrengthScale(0.5f)),
                hitQueued, baritone().getPathingBehavior().isPathing(), tle.getHealth());
            if (ticks == hitAt + 6) MeteorClient.LOG.info("BitClient find: 6 ticks after the hit -- hp {} -> {}, hurtTime {}", hpAtHit, tle.getHealth(), tle.hurtTime);
        }
        if (mc.player.distanceTo(target) <= reach) {
            if (baritone().getPathingBehavior().isPathing() || baritone().getCustomGoalProcess().isActive()) cancelBaritone(); // (Baritone lets go of the view too)
            face(target);
            weapon();
            facedTicks++; // (the hit itself goes out in onPreTick, before the next movement packet)
        } else {
            facedTicks = 0;
            if (ticks % 20 == 1 || !baritone().getPathingBehavior().isPathing()) {
                if (ticks % 20 == 1) { // (another one much closer now? take that one)
                    Entity e = nearest();
                    if (e != null && e != target && mc.player.distanceTo(e) + 4 < mc.player.distanceTo(target)) {
                        hunt(e);
                        return;
                    }
                }
                baritone().getCustomGoalProcess().setGoalAndPath(new GoalNear(target.blockPosition(), 1));
            }
        }
        if (ticks > 20 * 90) { // (90 s on one animal: it can't be reached -- leave it, try another)
            say("Couldn't reach the " + name(target) + " -- trying another...");
            skipped.add(target.getId());
            cancelBaritone();
            look();
        }
    }

    private static void collecting() {
        ItemEntity best = null;
        double bd = Double.MAX_VALUE;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof ItemEntity it) || it.isRemoved() || !it.getItem().has(DataComponents.FOOD)) continue;
            if (it.position().distanceTo(fellAt) > 6) continue;
            double d = mc.player.distanceTo(it);
            if (d < bd) {
                bd = d;
                best = it;
            }
        }
        if (best == null && ticks < 15) return; // (the drop spawns a moment after the death)
        if (best == null || ticks > 20 * 10) {
            int got = foodCount() - foodBefore;
            if (got > 0) say("Picked up " + got + " food.");
            if (best != null) say("Left some meat behind (couldn't get to it).");
            cancelBaritone();
            look(); // -> the next animal
            return;
        }
        if (ticks % 10 == 1 || !baritone().getPathingBehavior().isPathing())
            baritone().getCustomGoalProcess().setGoalAndPath(new GoalBlock(best.blockPosition()));
    }

    // ---------------------------------------------------------------------------------------------------------------

    /** The nearest grown food animal loaded (a fish counts as twice as far, so land wins unless it is much further). */
    private static Entity nearest() {
        Set<EntityType<?>> land = LAND(), fish = FISH();
        Entity best = null;
        double bd = Double.MAX_VALUE;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof LivingEntity le) || !le.isAlive() || e.isRemoved()) continue;
            boolean isLand, isFish;
            if (only != null) {          // (/kill <mob>: that kind only, any age)
                if (e.getType() != only) continue;
                isLand = true;
                isFish = false;
            } else {
                isLand = land.contains(e.getType());
                isFish = fish.contains(e.getType());
                if (!isLand && !isFish) continue;                         // (zombies and everything else: no)
                if (e instanceof AgeableMob am && am.isBaby()) continue;   // (babies drop nothing)
            }
            if (skipped != null && skipped.contains(e.getId())) continue;
            double d = mc.player.distanceTo(e) * (isFish ? 2 : 1);
            if (d < bd) {
                bd = d;
                best = e;
            }
        }
        return best;
    }

    private static int foodCount() {
        int n = 0;
        var inv = mc.player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).has(DataComponents.FOOD)) n += inv.getItem(i).getCount();
        return n;
    }

    /** The best weapon in the hotbar into the hand: a sword, else an axe; otherwise whatever is held. */
    private static void weapon() {
        if (mc.player.getMainHandItem().is(ItemTags.SWORDS)) return;
        FindItemResult sword = InvUtils.findInHotbar(s -> s.is(ItemTags.SWORDS));
        if (sword.found()) {
            InvUtils.swap(sword.slot(), false);
            return;
        }
        if (mc.player.getMainHandItem().is(ItemTags.AXES)) return;
        FindItemResult axe = InvUtils.findInHotbar(s -> s.is(ItemTags.AXES));
        if (axe.found()) InvUtils.swap(axe.slot(), false);
    }

    private static void face(Entity e) {
        Vec3 to = e.getBoundingBox().getCenter().subtract(mc.player.getEyePosition());
        double h = Math.sqrt(to.x * to.x + to.z * to.z);
        mc.player.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
        mc.player.setXRot((float) Math.toDegrees(-Math.atan2(to.y, h)));
    }

    private static String compass(Vec3 d) {
        String[] dirs = {"south", "south-west", "west", "north-west", "north", "north-east", "east", "south-east"};
        double yaw = Math.toDegrees(Math.atan2(-d.x, d.z)); // (Minecraft yaw: 0 = south, 90 = west)
        int i = (int) Math.round(((yaw % 360) + 360) % 360 / 45.0) % 8;
        return dirs[i];
    }

    private static String name(Entity e) {
        return e.getType().getDescription().getString().toLowerCase(java.util.Locale.ROOT);
    }

    private static void cancelBaritone() {
        try {
            baritone().getPathingBehavior().cancelEverything();
        } catch (Throwable ignored) {
        }
    }

    private static void say(String s) {
        ChatUtils.info("%s", (only != null ? "Kill: " : "Find: ") + s);
    }

    private static IBaritone baritone() {
        return BaritoneAPI.getProvider().getPrimaryBaritone();
    }
}
