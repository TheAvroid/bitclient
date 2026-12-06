/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import meteordevelopment.meteorclient.mixininterface.IFlameAtlas;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.Identifier;

/**
 * BitClient (user 2026-12-05: "make sure the torches are playing at 24 fps"): the voxel redstone torch's flame
 * (bitclient:block/redstone_torch_voxel/flame*, 5 frames from voxelbit's torch.vox) plays at 24 frames a second, as
 * voxelbit's own torch does (engine kTorchFrameMs = 1000 / 24), on the wall clock -- not Minecraft's 20 ticks a
 * second. mixin/FlameSpriteMixin marks those sprites, FlameAnimationStateMixin picks their frame from frameOf, and
 * frame() (each rendered frame, MinecraftMixin.onRunTick) steps + uploads just them (FlameAtlasMixin).
 */
public final class FlameClock {
    public static final int FPS = 24;
    public static final int FRAMES = 5;
    public static volatile TextureAtlas atlas;

    private FlameClock() {}

    public static boolean isFlame(Identifier id) {
        return id.getNamespace().equals("bitclient") && id.getPath().startsWith("block/redstone_torch_voxel/flame");
    }

    public static int frameOf(int frames) {
        return (int) ((System.nanoTime() / (1_000_000_000L / FPS)) % Math.max(1, frames));
    }

    public static void frame() {
        TextureAtlas a = atlas;
        if (a != null) ((IFlameAtlas) a).bitclient$flameFrame();
    }
}
