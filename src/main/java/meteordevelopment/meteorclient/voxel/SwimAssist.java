/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.player.Input;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * THE BOT SWIMS (user 2026-12-05: "when the bot is pathfinding through water, have it swim, vs just walking in water
 * slowly as it is currently"): Baritone crosses water by holding jump to float and walking forward -- the slow surface
 * paddle. A player swims instead: sprint with the eyes under, and the game puts you in the swimming pose at sprint-swim
 * speed; once swimming, you stay swimming for as long as you keep sprinting in water, at the surface too. So while
 * Baritone walks and there are 2+ blocks of water under the feet: sprint is held; before the swim starts, Baritone's
 * float-jump is held back so the eyes go under (the game only lets a swim START underwater); once swimming its jump goes
 * through again, which keeps the swim at the surface where its path is, and the body is levelled for the move so the
 * swim doesn't follow a downward look to the bottom. Shallow water (near the shore) is left to Baritone as before.
 * Called by LocalPlayerMixin right after the game reads this tick's input (Baritone's, when it drives).
 */
public final class SwimAssist {
    private SwimAssist() {}

    public static void afterInput(LocalPlayer p) {
        if (p != mc.player || mc.level == null || p.isPassenger() || p.getAbilities().flying) return;
        Input in = p.input.keyPresses;
        if (!in.forward() || !p.isInWater() || !botWalking() || !deep(p)) return;
        boolean swimming = p.isSwimming();
        // (jump held back only to get under for the start; sprint always)
        p.input.keyPresses = new Input(in.forward(), in.backward(), in.left(), in.right(), swimming && in.jump(), in.shift(), true);
        if (swimming) p.setXRot(0);   // (level: a swim goes where it looks)
    }

    /** Water in the feet's block and the one under it -- deep enough to swim, not a wade by the shore. */
    private static boolean deep(LocalPlayer p) {
        BlockPos feet = p.blockPosition();
        return mc.level.getFluidState(feet).is(FluidTags.WATER) && mc.level.getFluidState(feet.below()).is(FluidTags.WATER);
    }

    private static boolean botWalking() {
        try {
            return baritone.api.BaritoneAPI.getProvider().getPrimaryBaritone().getPathingBehavior().isPathing();
        } catch (Throwable t) {
            return false;
        }
    }
}
