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
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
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
 * <li>HUNT: Baritone walks to it (re-aimed each second as it wanders); in reach, it keeps you facing it with the best weapon
 *     in the hotbar (a sword, else an axe) in hand -- the hit is YOUR click (the bot never attacks).</li>
 * <li>COLLECT: once it dies, every food item lying within 6 blocks of where it fell is walked over (picked up), up to 10 s.</li>
 * <li>Then back to 1 -- the next animal -- until /stop.</li>
 * </ol>
 * Never a zombie of any kind (rotten flesh is not meat) and never a baby (they drop nothing).
 * <p>
 * HOSTILES ARE AVOIDED, never fought (user 2026-12-04): {@link MobGuard} -- the same guard every Baritone walk has --
 * plans routes around them and runs when one comes close; this hunt waits while it runs, then looks again. An animal with a
 * hostile within that hostile's run trigger + 4 blocks of it is not picked (else: walk up, run, come back, run...).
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
    private static int facedTicks;          // (ticks in a row it has been in reach)
    private static boolean toldReach;       // ("hit it" said for this target: once per animal, not each time it wanders back in)
    private static int foodBefore;          // (food in the bag as the animal fell: the pickup is told after)
    private static EntityType<?> only;      // /kill <mob>: hunt just this kind, any age, and stop once one is dead (null = /find meat)
    private static final int FLEEING = 4;   // (MobGuard is running from a mob: the hunt waits)
    private static final double TARGET_MARGIN = 4;

    /**
     * /kill squid (user 2026-12-03: "implement a command like /kill squid, then find a squid and kills it"): the same hunt
     * as /find meat -- look, explore if none is loaded, walk over, face it, hit it like a click -- for one mob of that kind;
     * done when it dies. Players are never a /kill target (that name goes to the server's own /kill instead).
     */
    public static void kill(EntityType<?> type) {
        if (mc.player == null || mc.level == null) return;
        stop(null);
        CraftBot.stop(null);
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
            if (MobGuard.fleeing()) { // (the guard has the wheel: wait)
                if (state != FLEEING) {
                    state = FLEEING;
                    ticks = 0;
                    facedTicks = 0;
                    exploring = false;
                }
                return;
            }
            switch (state) {
                case LOOKING -> looking();
                case HUNTING -> hunting();
                case COLLECTING -> collecting();
                case FLEEING -> {
                    say("Clear -- back to the hunt.");
                    look();
                }
                default -> {}
            }
        } catch (Throwable t) {
            MeteorClient.LOG.warn("BitClient: /find meat failed", t);
            stop("Stopped -- something went wrong (in the log).");
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    private static void look() {
        facedTicks = 0;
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
        if (e != target) toldReach = false;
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
        if (mc.player.distanceTo(target) <= reach) {
            // (user 2026-12-03: "remove killaura from the modules and from the commands") -- no hits from the bot: it brings
            // you here and keeps you facing it; the hit is your own click.
            if (baritone().getPathingBehavior().isPathing() || baritone().getCustomGoalProcess().isActive()) cancelBaritone(); // (Baritone lets go of the view too)
            face(target);
            weapon();
            facedTicks++;
            if (!toldReach) {
                toldReach = true;
                say("The " + name(target) + " is in reach -- hit it.");
            }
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

    /** No hostile near this animal: standing at it must stay outside every hostile's run trigger, with TARGET_MARGIN to spare. */
    private static boolean safeAround(Entity animal) {
        if (!MobGuard.enabled()) return true;
        for (Entity e : mc.level.entitiesForRendering())
            if (e != animal && MobGuard.hostile(e) && e.distanceTo(animal) <= MobGuard.danger(e) + TARGET_MARGIN) return false;
        return true;
    }

    /** What the hunt is after (MobGuard never runs from it): the target, or on /kill every mob of that kind. */
    static boolean isQuarry(Entity e) {
        if (state == IDLE) return false;
        return e == target || (only != null && e.getType() == only);
    }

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
            if (!safeAround(e)) continue;                                  // (a hostile by it: leave it)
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
        if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) return; // (leave your hands alone while you sort)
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
        // (inventory open: no turning -- the server refuses inventory clicks made while turning; see MobGuard.isActive)
        if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) return;
        Vec3 to = e.getBoundingBox().getCenter().subtract(mc.player.getEyePosition());
        double h = Math.sqrt(to.x * to.x + to.z * to.z);
        mc.player.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
        mc.player.setXRot((float) Math.toDegrees(-Math.atan2(to.y, h)));
    }

    static String compass(Vec3 d) {
        String[] dirs = {"south", "south-west", "west", "north-west", "north", "north-east", "east", "south-east"};
        double yaw = Math.toDegrees(Math.atan2(-d.x, d.z)); // (Minecraft yaw: 0 = south, 90 = west)
        int i = (int) Math.round(((yaw % 360) + 360) % 360 / 45.0) % 8;
        return dirs[i];
    }

    static String name(Entity e) {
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
