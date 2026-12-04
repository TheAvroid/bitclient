/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.mixin.baritone;

import baritone.utils.pathing.Favoring;
import meteordevelopment.meteorclient.voxel.TunnelMining;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Baritone's per-path cost multipliers (what its mob avoidance uses): open air underground costs more while mining -- see TunnelMining. */
@Mixin(value = Favoring.class, remap = false)
public abstract class FavoringMixin {
    @Inject(method = "<init>(Lbaritone/api/utils/IPlayerContext;Lbaritone/api/pathing/calc/IPath;Lbaritone/pathing/movement/CalculationContext;)V", at = @At("RETURN"), remap = false)
    private void bitclient$tunnelMining(CallbackInfo ci) {
        // (no constructor arguments: Baritone's build reuses their slots, so they are gone by RETURN -- a VerifyError)
        TunnelMining.apply(((Favoring) (Object) this).a);
    }
}
