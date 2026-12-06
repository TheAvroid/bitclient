/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.pathing.path.IPathExecutor;
import baritone.api.utils.BetterBlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * BOT CAMERA LOOKS STRAIGHT AHEAD (user 2026-12-05: "you keep moving the camera around while you should just be looking
 * straight. fix the camera positionings when in bot mode"). While Baritone walks, it turns the PLAYER to every block it
 * steps to, digs or places -- down at the feet, up a step, left-right on a diagonal -- and the view followed all of it.
 * Now only the VIEW is changed (CameraMixin, alignWithEntity): level (pitch 0), aimed a few steps ahead along the path,
 * eased. The player's real rotation stays Baritone's, so its digging, placing and walking are untouched. When the walk
 * ends the view eases back onto the player's real rotation and lets go. Off in the mirrored (front) third-person view.
 */
public final class BotCamera {
    private static final int LOOK_AHEAD = 4;          // (path steps ahead the view aims at)
    private static final double YAW_S = 0.22, PITCH_S = 0.30, RELEASE_S = 0.12;   // (ease time constants, seconds)
    private static final double HOLD_S = 0.6;         // (a gap between two paths: hold the view, don't hand back)

    private static boolean on;
    private static float yaw, pitch;
    private static long lastNs, lastDriveNs;

    private BotCamera() {}

    /** The view's {yaw, pitch} this frame, or null to leave the camera alone. Called from CameraMixin every frame. */
    public static float[] view(float partialTicks) {
        long now = System.nanoTime();
        double dt = lastNs == 0 ? 0 : Math.min(0.1, (now - lastNs) / 1e9);
        lastNs = now;
        if (mc.player == null || mc.getCameraEntity() != mc.player || mc.options.getCameraType().isMirrored()) {
            on = false;
            return null;
        }
        float py = mc.player.getYRot(partialTicks), pp = mc.player.getXRot(partialTicks);
        boolean driving = driving();
        if (driving) lastDriveNs = now;
        boolean holding = !driving && on && (now - lastDriveNs) / 1e9 < HOLD_S;
        if (!on) {
            if (!driving) return null;
            on = true;          // (starts from where the view is now: no jump)
            yaw = py;
            pitch = pp;
        }
        if (driving || holding) {
            Float ahead = driving ? aheadYaw(partialTicks) : null;
            if (ahead != null) yaw = ease(yaw, ahead, dt, YAW_S);   // (no point to steer by: hold the heading)
            pitch = (float) (pitch + (0 - pitch) * k(dt, PITCH_S));
        } else { // (walk over: back onto the player's real rotation, then let go)
            yaw = ease(yaw, py, dt, RELEASE_S);
            pitch = (float) (pitch + (pp - pitch) * k(dt, RELEASE_S));
            if (Math.abs(Mth.wrapDegrees(py - yaw)) < 0.3f && Math.abs(pp - pitch) < 0.3f) {
                on = false;
                return null;
            }
        }
        return new float[] {yaw, pitch};
    }

    private static boolean driving() {
        try {
            return BaritoneAPI.getProvider().getPrimaryBaritone().getPathingBehavior().isPathing();
        } catch (Throwable t) {
            return false;
        }
    }

    /** The heading to a point LOOK_AHEAD steps along the path (null: no path, or that point is right here). */
    private static Float aheadYaw(float partialTicks) {
        try {
            IBaritone b = BaritoneAPI.getProvider().getPrimaryBaritone();
            IPathExecutor ex = b.getPathingBehavior().getCurrent();
            if (ex == null) return null;
            List<BetterBlockPos> pos = ex.getPath().positions();
            int i = Math.max(0, ex.getPosition());
            if (pos.isEmpty()) return null;
            BetterBlockPos q = pos.get(Math.min(pos.size() - 1, i + LOOK_AHEAD));
            Vec3 at = mc.player.getPosition(partialTicks);
            double dx = q.getX() + 0.5 - at.x, dz = q.getZ() + 0.5 - at.z;
            if (dx * dx + dz * dz < 1.5 * 1.5) return null;   // (too close to steer by: keep the heading)
            return (float) Math.toDegrees(Math.atan2(-dx, dz));
        } catch (Throwable t) {
            return null;
        }
    }

    private static float ease(float from, float to, double dt, double tau) {
        return (float) (from + Mth.wrapDegrees(to - from) * k(dt, tau));
    }

    private static double k(double dt, double tau) {
        return 1 - Math.exp(-dt / tau);
    }
}
