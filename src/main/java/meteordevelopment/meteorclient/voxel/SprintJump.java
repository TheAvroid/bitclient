/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.pathing.path.IPathExecutor;
import baritone.api.utils.BetterBlockPos;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * SPRINT-JUMPING (user 2026-12-05: "when the bot is moving across terrain, have it jump at the same time while sprinting
 * to increase speed"): a jump while sprinting gives the game's sprint-jump push, faster than sprinting alone. Jump is
 * held while Baritone walks, sprinting, on the ground -- but only on a STRAIGHT, LEVEL stretch of its path (the next
 * {@link #AHEAD} steps the same direction and height, so a jump never overshoots a turn, a step up or down, or the end),
 * with room over the head all along (no ceiling bonks in BitClient's 2-high tunnels) and no farmland to land on (a
 * landing jump tramples crops). Not in water, on ladders, sneaking, eating, or while the bot digs or places.
 * Called by LocalPlayerMixin right after the game reads this tick's input (Baritone's, when it drives).
 */
public final class SprintJump {
    private static final int AHEAD = 5;
    /** OFF (user 2026-12-05: "actually just turn off jumping while sprinting"): the bot no longer sprint-jumps; true brings it back. */
    private static final boolean ON = false;

    private SprintJump() {}

    public static void afterInput(LocalPlayer p) {
        if (!ON) return;
        if (p != mc.player || mc.level == null || p.isPassenger() || p.getAbilities().flying) return;
        Input in = p.input.keyPresses;
        if (!in.forward() || in.jump() || in.shift() || !p.isSprinting() || !p.onGround()) return;
        if (p.isInWater() || p.isInLava() || p.onClimbable() || p.isUsingItem() || p.isSwimming()) return;
        if (!straightRun(p)) return;
        p.input.keyPresses = new Input(in.forward(), in.backward(), in.left(), in.right(), true, in.shift(), in.sprint());
    }

    private static boolean straightRun(LocalPlayer p) {
        try {
            IBaritone b = BaritoneAPI.getProvider().getPrimaryBaritone();
            if (!b.getPathingBehavior().isPathing()) return false;
            var keys = b.getInputOverrideHandler();
            if (keys.isInputForcedDown(baritone.api.utils.input.Input.CLICK_LEFT) || keys.isInputForcedDown(baritone.api.utils.input.Input.CLICK_RIGHT)) return false;
            IPathExecutor ex = b.getPathingBehavior().getCurrent();
            if (ex == null) return false;
            List<BetterBlockPos> pos = ex.getPath().positions();
            int i = ex.getPosition();
            if (i < 0 || i + AHEAD >= pos.size()) return false;
            BlockPos feet = p.blockPosition();
            BetterBlockPos a = pos.get(i);
            if (feet.getY() != a.getY() || Math.abs(feet.getX() - a.getX()) > 1 || Math.abs(feet.getZ() - a.getZ()) > 1) return false;
            int dx = pos.get(i + 1).getX() - a.getX(), dz = pos.get(i + 1).getZ() - a.getZ();
            if (Math.abs(dx) > 1 || Math.abs(dz) > 1 || (dx == 0 && dz == 0)) return false;
            for (int k = 0; k <= AHEAD; k++) {
                BetterBlockPos q = pos.get(i + k);
                if (q.getY() != a.getY()) return false;
                if (k > 0) {
                    BetterBlockPos prev = pos.get(i + k - 1);
                    if (q.getX() - prev.getX() != dx || q.getZ() - prev.getZ() != dz) return false;
                }
                if (!clear(q)) return false;
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Room over the head for a jump, nothing to trample, no water or lava. */
    private static boolean clear(BlockPos q) {
        BlockPos top = q.above(2);
        if (!mc.level.getBlockState(top).getCollisionShape(mc.level, top).isEmpty()) return false;
        if (mc.level.getBlockState(q.below()).is(Blocks.FARMLAND)) return false;
        return mc.level.getFluidState(q).isEmpty() && mc.level.getFluidState(q.above()).isEmpty();
    }
}
