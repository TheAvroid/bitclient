/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;

/**
 * BitClient (user 2026-12-05, a screenshot of sky showing at a voxel repeater's cut corners: "make sure the texture under
 * the corners are correct ... it should be the grass texture"): Minecraft culls the top face of the block under a
 * repeater -- vanilla's covers the whole square. The voxel repeater (bitclient/vox/repeater.vox) may not, so while it
 * is drawn (VoxelTorchSwap.voxel; J) that face is drawn. Called from mixin/sodium/AbstractBlockRenderContextMixin.
 */
public final class VoxelCull {
    private VoxelCull() {}

    public static boolean drawUnder(BlockAndTintGetter level, BlockPos pos, Direction facing) {
        return facing == Direction.UP && VoxelTorchSwap.voxel && (level.getBlockState(pos.above()).is(Blocks.REPEATER) || level.getBlockState(pos.above()).is(Blocks.COMPARATOR));
    }
}
