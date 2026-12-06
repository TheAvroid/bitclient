/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.world.entity.animal.bee.Bee;

/**
 * BitClient: Minecraft's bees drawn as voxelbit's (user 2026-12-04: "can you replace minecrafts bees with voxelbits
 * bees") -- game/assets/life/bee/00..03.vox, the bee voxelbit's hives send out (ai/bees.cpp): five voxels in a 3 x 3 x 3
 * box at its 10 cm voxel, the four frames its buzz, played at voxelbit's 24 fps the whole time (a bee never stops).
 */
public class VoxelBeeRenderer extends VoxelAnimalRenderer<Bee> {
    private final java.util.Map<Bee, int[]> memory = new java.util.WeakHashMap<>();

    public VoxelBeeRenderer(EntityRendererProvider.Context context) {
        super(context, 0.15F);
        VoxelMobSwitch.pair(this, new net.minecraft.client.renderer.entity.BeeRenderer(context));   // (J: vanilla's)
    }

    @Override
    protected void choose(Bee bee, State state, double speed) {
        state.species = "bee";
        state.voxel = 0.1f;
        state.clip = VoxelModels.IDLE;
    }

    @Override
    protected int[] clipMemory(Bee bee) {
        return this.memory.computeIfAbsent(bee, k -> new int[] {-1, 0});
    }
}
