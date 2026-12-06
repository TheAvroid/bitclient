/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.mixin;

import meteordevelopment.meteorclient.mixininterface.IFlameState;
import meteordevelopment.meteorclient.voxel.FlameClock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * BitClient (user 2026-12-05: "make sure the torches are playing at 24 fps"): a marked animation (the voxel torch's
 * flame) takes its frame from the wall clock -- FlameClock.frameOf, 24 a second like voxelbit's torch -- instead of
 * counting game ticks (20 a second, whole ticks a frame). Everything else animates as vanilla.
 */
@Mixin(targets = "net.minecraft.client.renderer.texture.SpriteContents$AnimationState")
public abstract class FlameAnimationStateMixin implements IFlameState {
    @Shadow private int frame;
    @Shadow private int subFrame;
    @Shadow private boolean isDirty;
    @Unique private boolean bitclient$flame;
    @Unique private int bitclient$frames = -1;

    @Override
    public void bitclient$markFlame() { bitclient$flame = true; }

    @Override
    public boolean bitclient$isFlame() { return bitclient$flame; }

    @Override
    public void bitclient$clean() { isDirty = false; }

    @Unique private int bitclient$was;

    // (NOT cancelled: Sodium's "animate only visible textures" notes the sprite's visibility in this same tick -- skipping
    //  it left the flame marked unseen and never drawn again, user 2026-12-05: "the redstone repeater animation is stuck")
    @Inject(method = "tick", at = @At("HEAD"))
    private void bitclient$before(CallbackInfo ci) {
        bitclient$was = frame;
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void bitclient$wallClock(CallbackInfo ci) {
        if (!bitclient$flame) return;
        if (bitclient$frames < 0) bitclient$frames = FlameClock.FRAMES;
        int f = FlameClock.frameOf(bitclient$frames);
        isDirty = f != bitclient$was;
        frame = f;
        subFrame = 0;
    }
}
