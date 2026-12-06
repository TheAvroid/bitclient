/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.mixin;

import meteordevelopment.meteorclient.mixininterface.IFlameAtlas;
import meteordevelopment.meteorclient.mixininterface.IFlameState;
import meteordevelopment.meteorclient.voxel.FlameClock;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * BitClient: the atlas that holds the voxel torch's flame (FlameClock) steps and uploads ONLY those animations once a
 * rendered frame (from MinecraftMixin.onRunTick, before the frame draws), so they run at 24 a second; the others were
 * already drawn by the tick's own cycleAnimationFrames and are not drawn again.
 */
@Mixin(TextureAtlas.class)
public abstract class FlameAtlasMixin implements IFlameAtlas {
    @Shadow private List<SpriteContents.AnimationState> animatedTexturesStates;

    @Shadow protected abstract void uploadAnimationFrames();

    @Inject(method = "upload", at = @At("TAIL"))
    private void bitclient$findFlames(SpriteLoader.Preparations preparations, CallbackInfo ci) {
        if (animatedTexturesStates == null) return;
        for (SpriteContents.AnimationState s : animatedTexturesStates) {
            if (((IFlameState) s).bitclient$isFlame()) { FlameClock.atlas = (TextureAtlas) (Object) this; return; }
        }
    }

    @Override
    public void bitclient$flameFrame() {
        if (animatedTexturesStates == null) return;
        boolean any = false;
        for (SpriteContents.AnimationState s : animatedTexturesStates) {
            IFlameState f = (IFlameState) s;
            if (f.bitclient$isFlame()) { s.tick(); any = true; }
            else f.bitclient$clean();   // (drawn already by this tick's cycleAnimationFrames)
        }
        if (any) uploadAnimationFrames();
    }
}
