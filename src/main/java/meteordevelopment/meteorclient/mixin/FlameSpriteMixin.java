/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.mixin;

import meteordevelopment.meteorclient.mixininterface.IFlameState;
import meteordevelopment.meteorclient.voxel.FlameClock;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** BitClient: the voxel redstone torch's flame sprites get a wall-clock animation (FlameClock: 24 a second). */
@Mixin(SpriteContents.class)
public abstract class FlameSpriteMixin {
    @Shadow @Final private Identifier name;

    @Inject(method = "createAnimationState", at = @At("RETURN"))
    private void bitclient$flame(CallbackInfoReturnable<SpriteContents.AnimationState> cir) {
        if (cir.getReturnValue() != null && FlameClock.isFlame(name)) ((IFlameState) cir.getReturnValue()).bitclient$markFlame();
    }
}
