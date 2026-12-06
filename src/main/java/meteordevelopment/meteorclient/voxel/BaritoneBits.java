/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalComposite;
import baritone.api.pathing.goals.GoalXZ;
import baritone.api.utils.interfaces.IGoalRenderPos;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.utils.render.VoxelbitUi;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * BitClient's additions to Baritone (user 2026-12-03, after the bot ran into lava in the Nether: "do bullet point 5. and
 * do 4."):
 * <ul>
 * <li>SAFER SETTINGS BY DEFAULT -- {@link #safeSettings()}</li>
 * <li>A STATUS LINE while it walks -- {@link #render}: where it is going, how far, and how long</li>
 * </ul>
 * (The other half of the lava fix is in the Sprint module: hands off while Baritone walks.)
 */
public final class BaritoneBits {
    private BaritoneBits() {}

    private static boolean safeDone;

    /** Once a session, from the tick, when there is a player (Baritone is up by then). */
    public static void tick() {
        if (mc.player == null) return;
        if (!safeDone) {
            safeDone = true;
            safeSettings();
        }
        sampleSpeed();
    }

    /**
     * THE SAFER DEFAULTS: Baritone's own options that let it come off a step faster or further than it planned -- the
     * way it was carried 3.8 blocks off its path into lava. Each is changed only while it is still at Baritone's own
     * default: anything set by hand with #set (saved in baritone/settings.txt) is left as it is.
     * <ul>
     * <li>allowOvershootDiagonalDescend off -- no running on past a diagonal step down (a ledge's far side)</li>
     * <li>overshootTraverse off -- a step that ends a block too far is NOT taken as done; it walks back to the path</li>
     * <li>costVerificationLookahead 5 -> 10 -- checks twice as far ahead that the path is still safe (lava flows, blocks
     * change) and re-plans before it gets there</li>
     * <li>freeLook off -- the player TURNS to face where it walks (user 2026-12-03: "the players position doesnt rotate at
     * all, so the player will be walking backwards or sideways"). With it on, Baritone turned the player for the server
     * only and left the view and the body facing wherever they were.</li>
     * <li>SMOOTH VIEW (user 2026-12-03, once freeLook was off: "the camera is glitching out alot now.... can you smooth it
     * out when its in baritone") -- smoothLook on over 8 ticks: the view turns to the average of the last 8 aims
     * (the walking still uses the exact one); randomLooking + randomLooking113 0 -- Baritone's random wobble of the aim
     * every tick (a few degrees, to look human to anticheats), which with the view following the bot was a shake.</li>
     * <li>avoidance on, as {@link MobGuard}'s switch (#set avoidance false turns it off); mobAvoidanceCoefficient 1.0 -- no
     * mob cost in routes (it dug out of a tunnel round a mob that couldn't reach you); the guard, which checks reach, runs</li>
     * <li>A QUICKER, STEADIER SEARCH (user 2026-12-05: "its very glitchy, it will search relentlessly different paths but
     * find nothing even while at the same time its going in a straight path towards the goal"). The log of a 265-block
     * /find home: one plan-ahead search weighed 17.4 million moves (861k nodes, 4.4 s) and still came back with 24 blocks
     * -- plain A* combs every loaded block round the bot before it settles on the edge nearest the goal.
     * costHeuristic 3.563 -> 3.9: a weighted A* that leans toward the goal -- a small fraction of the nodes, paths a few
     * percent longer at most; planningTickLookahead 150 -> 300: the next leg is planned 15 s before the current one ends
     * (was 7.5 s), so it is ready on arrival instead of the bot stopping to wait; planAheadPrimaryTimeoutMS 4000 -> 2000 and
     * planAheadFailureTimeoutMS 5000 -> 3500: that background search is cut short sooner. (The flickering search lines --
     * "best so far" / "last considered" -- are no longer drawn: mixin/baritone/PathRendererMixin.)</li>
     * </ul>
     */
    private static void safeSettings() {
        try {
            Settings s = BaritoneAPI.getSettings();
            StringBuilder changed = new StringBuilder();
            if (s.allowOvershootDiagonalDescend.value.equals(s.allowOvershootDiagonalDescend.defaultValue)) {
                s.allowOvershootDiagonalDescend.value = false;
                changed.append(" allowOvershootDiagonalDescend=false");
            }
            if (s.overshootTraverse.value.equals(s.overshootTraverse.defaultValue)) {
                s.overshootTraverse.value = false;
                changed.append(" overshootTraverse=false");
            }
            if (s.costVerificationLookahead.value.equals(s.costVerificationLookahead.defaultValue)) {
                s.costVerificationLookahead.value = Math.max(10, s.costVerificationLookahead.defaultValue);
                changed.append(" costVerificationLookahead=").append(s.costVerificationLookahead.value);
            }
            if (s.freeLook.value.equals(s.freeLook.defaultValue)) {
                s.freeLook.value = false;
                changed.append(" freeLook=false");
            }
            if (s.smoothLook.value.equals(s.smoothLook.defaultValue)) {
                s.smoothLook.value = true;
                changed.append(" smoothLook=true");
            }
            if (s.smoothLookTicks.value.equals(s.smoothLookTicks.defaultValue)) {
                s.smoothLookTicks.value = 8;
                changed.append(" smoothLookTicks=8");
            }
            if (s.randomLooking.value.equals(s.randomLooking.defaultValue)) {
                s.randomLooking.value = 0.0;
                changed.append(" randomLooking=0");
            }
            if (s.randomLooking113.value.equals(s.randomLooking113.defaultValue)) {
                s.randomLooking113.value = 0.0;
                changed.append(" randomLooking113=0");
            }
            if (s.avoidance.value.equals(s.avoidance.defaultValue)) { // (MobGuard, user 2026-12-04: walks keep clear of hostiles)
                s.avoidance.value = true;
                changed.append(" avoidance=true");
            }
            if (s.mobAvoidanceCoefficient.value.equals(s.mobAvoidanceCoefficient.defaultValue)) {
                // (NO mob cost in the routes, 2026-12-04: Baritone's avoidance can't tell a mob that can reach you from one
                // behind a wall -- in a tunnel it DUG OUT round a husk outside. MobGuard, which checks reach, handles mobs;
                // `avoidance` stays on only as its switch.)
                s.mobAvoidanceCoefficient.value = 1.0;
                changed.append(" mobAvoidanceCoefficient=1.0");
            }
            if (s.costHeuristic.value.equals(s.costHeuristic.defaultValue)) {
                s.costHeuristic.value = 3.9;
                changed.append(" costHeuristic=3.9");
            }
            if (s.planningTickLookahead.value.equals(s.planningTickLookahead.defaultValue)) {
                s.planningTickLookahead.value = 300;
                changed.append(" planningTickLookahead=300");
            }
            if (s.planAheadPrimaryTimeoutMS.value.equals(s.planAheadPrimaryTimeoutMS.defaultValue)) {
                s.planAheadPrimaryTimeoutMS.value = 2000L;
                changed.append(" planAheadPrimaryTimeoutMS=2000");
            }
            if (s.planAheadFailureTimeoutMS.value.equals(s.planAheadFailureTimeoutMS.defaultValue)) {
                s.planAheadFailureTimeoutMS.value = 3500L;
                changed.append(" planAheadFailureTimeoutMS=3500");
            }
            MeteorClient.LOG.info("BitClient: Baritone safer defaults:{}", changed.length() == 0 ? " (all set by hand already)" : changed);
        } catch (Throwable t) {
            MeteorClient.LOG.warn("BitClient: Baritone safer defaults failed", t);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The status line

    private static double speed;           // blocks a second over the ground, eased (the ETA when Baritone has none)
    private static double lastX, lastZ;
    private static boolean haveLast;
    private static double shown;           // the pill's fade, 0..1
    private static long lastFrame;
    private static String lastText = "";

    private static void sampleSpeed() {
        double x = mc.player.getX(), z = mc.player.getZ();
        if (haveLast) {
            double v = Math.hypot(x - lastX, z - lastZ) * 20; // (a tick is 1/20 s)
            if (v > 60) v = speed;                              // (a teleport / rubber band is not a speed)
            speed += (v - speed) * 0.05;
        }
        lastX = x;
        lastZ = z;
        haveLast = true;
    }

    /**
     * While Baritone walks: one glass pill in the TOP-RIGHT CORNER (user 2026-12-04: "move the pill at the top center ... to
     * the right top corner"), flush right, just under Xaero's minimap when it shows there (its height read from Xaero's
     * own HUD session, by reflection -- Xaero is not on the build path) -- "X -2323  Z -81 · 1,042 BLOCKS · 3:12" -- the
     * goal (the nearest one, for a goal of many such as /goto nether_portal), the straight-line distance to it, and the
     * time left (Baritone's own estimate; else the distance over the speed you have been making). Fades in and out.
     */
    public static void render(GuiGraphicsExtractor g, int screenW, int screenH) {
        long now = System.nanoTime();
        double dt = lastFrame == 0 ? 0 : Math.min(0.1, (now - lastFrame) / 1e9);
        lastFrame = now;
        String text = null;
        if (mc.player != null) {
            try {
                text = status();
            } catch (Throwable t) {
                text = null;
            }
        }
        if (text != null) lastText = text;
        shown = Math.max(0, Math.min(1, shown + dt * (text != null ? 6 : -4)));
        if (shown <= 0.01) return;
        double top = 6;
        try { // (the minimap's foot: HudMod.INSTANCE.getHud().getModuleManager().get(xaerominimap:minimap).getCurrentSession())
            Object hm = Class.forName("xaero.common.HudMod", false, BaritoneBits.class.getClassLoader()).getField("INSTANCE").get(null);
            Object hud = hm == null ? null : hm.getClass().getMethod("getHud").invoke(hm);
            Object mm = hud == null ? null : hud.getClass().getMethod("getModuleManager").invoke(hud);
            Object mod = mm == null ? null : mm.getClass().getMethod("get", net.minecraft.resources.Identifier.class)
                .invoke(mm, net.minecraft.resources.Identifier.parse("xaerominimap:minimap"));
            Object ses = mod == null ? null : mod.getClass().getMethod("getCurrentSession").invoke(mod);
            if (ses != null && Boolean.TRUE.equals(ses.getClass().getMethod("isActive").invoke(ses)))
                top += (Integer) ses.getClass().getMethod("getHeight", double.class).invoke(ses, (double) mc.getWindow().getGuiScale());
        } catch (Throwable ignored) { // (no Xaero: the corner itself)
        }
        double pillW = VoxelbitUi.jostWidth(lastText) * 0.62 + 2 * 12; // (statusPill's own fit: Jost 0.62, pad 0.75 x 16)
        VoxelbitUi.statusPill(g, lastText, screenW - 6 - pillW / 2, top, shown * shown * (3 - 2 * shown));
    }

    private static String status() {
        IBaritone b = BaritoneAPI.getProvider().getPrimaryBaritone();
        if (!b.getPathingBehavior().isPathing()) return null;
        Goal goal = b.getPathingBehavior().getGoal();
        if (goal == null) return null;

        double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();
        String where;
        double dist;
        if (goal instanceof GoalXZ xz) {
            where = "X " + xz.getX() + "  Z " + xz.getZ();
            dist = Math.hypot(xz.getX() + 0.5 - px, xz.getZ() + 0.5 - pz);
        } else {
            BlockPos best = nearest(goal, px, py, pz);
            if (best == null) return "WALKING";
            where = "X " + best.getX() + "  Y " + best.getY() + "  Z " + best.getZ();
            dist = Math.sqrt(best.distToCenterSqr(px, py, pz));
        }

        double secs = -1;
        var eta = b.getPathingBehavior().estimatedTicksToGoal();
        if (eta.isPresent() && eta.get() > 0 && eta.get() < 20 * 60 * 60 * 10) secs = eta.get() / 20.0;
        else if (speed > 0.5) secs = dist / speed;

        StringBuilder sb = new StringBuilder(where).append("  ·  ").append(String.format("%,d", Math.round(dist))).append(" BLOCKS");
        if (secs >= 0) sb.append("  ·  ").append(clock(secs));
        return sb.toString();
    }

    /** The goal's own block (or, for a goal of many, the nearest), or null when it has none (a level, an axis...). */
    private static BlockPos nearest(Goal goal, double px, double py, double pz) {
        if (goal instanceof IGoalRenderPos rp) return rp.getGoalPos();
        if (goal instanceof GoalComposite c) {
            BlockPos best = null;
            double bd = Double.MAX_VALUE;
            for (Goal sub : c.goals()) {
                BlockPos p = nearest(sub, px, py, pz);
                if (p == null) continue;
                double d = p.distToCenterSqr(px, py, pz);
                if (d < bd) {
                    bd = d;
                    best = p;
                }
            }
            return best;
        }
        return null;
    }

    private static String clock(double secs) {
        long s = Math.round(secs);
        if (s >= 3600) return String.format("%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
        return String.format("%d:%02d", s / 60, s % 60);
    }
}
