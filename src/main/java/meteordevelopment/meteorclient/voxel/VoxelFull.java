/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.mojang.math.Quadrant;
import net.minecraft.client.renderer.block.dispatch.Variant;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.GrassBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;

/**
 * BitClient's FULL BLOCKS in 10 cm voxels (user 2026-12-05: the grass block, "also remake the redstone block", "also
 * remake cobblestone", "recreate the snowblock", "do ice", "create the spruce log and the spruce leaves"): each face a
 * 10 x 10 grid of voxel faces from the texture the user sees (tools/vox_assets.py grass / full / snow / spruce_log /
 * spruce_leaves -- the leaves a real voxel volume with empty voxels), bitclient:block/&lt;block&gt;_voxel;
 * {@link VoxelTorchSwap} wraps them, J swaps them with vanilla's.
 */
final class VoxelFull {
    static final Set<String> BLOCKS = Set.of("grass_block", "redstone_block", "cobblestone", "snow_block", "ice", "spruce_leaves");

    private VoxelFull() {}

    static Variant variant(BlockState s) {
        // SPRUCE LEAVES LIKE THE OTHER LEAVES (user 2026-12-05: "make the spruce leaves like the other leaves for
        // performance"): vanilla's cube with the voxel-cell texture (VoxelTextures), not the 60-plane voxel volume
        if (s.is(Blocks.SPRUCE_LEAVES)) return null;
        if (s.is(Blocks.GRASS_BLOCK) && s.getValue(GrassBlock.SNOWY)) return VoxelId.bc("grass_block_snow_voxel");
        if (s.is(Blocks.SNOW)) {   // the layers: vanilla's heights; 8 layers = the snow block
            int l = s.getValue(SnowLayerBlock.LAYERS);
            return VoxelId.bc(l >= 8 ? "snow_block_voxel" : "snow_height" + (2 * l) + "_voxel");
        }
        if (s.is(Blocks.SPRUCE_LOG)) return switch (s.getValue(RotatedPillarBlock.AXIS)) {   // (vanilla's turns)
            case X -> VoxelId.bc("spruce_log_horizontal_voxel").withXRot(Quadrant.R90).withYRot(Quadrant.R90);
            case Z -> VoxelId.bc("spruce_log_horizontal_voxel").withXRot(Quadrant.R90);
            default -> VoxelId.bc("spruce_log_voxel");
        };
        // the PLANTS, voxelized crosses (user 2026-12-05: "voxelize the short grass and fern", "voxelize the berry bush too")
        if (s.is(Blocks.SHORT_GRASS)) return VoxelId.bc("short_grass_voxel");
        if (s.is(Blocks.FERN)) return VoxelId.bc("fern_voxel");
        if (s.is(Blocks.BROWN_MUSHROOM)) return VoxelId.bc("brown_mushroom_voxel");   // ("voxelize the brown and red mushrooms")
        if (s.is(Blocks.RED_MUSHROOM)) return VoxelId.bc("red_mushroom_voxel");
        if (s.is(Blocks.SUGAR_CANE)) return VoxelId.bc("sugar_cane_voxel");   // ("redo the sugar cane ... 10cm voxels, not pixels")
        if (s.is(Blocks.LARGE_FERN))   // ("do large fern too": its two halves)
            return VoxelId.bc("large_fern_" + (s.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER ? "top" : "bottom") + "_voxel");
        if (s.is(Blocks.SWEET_BERRY_BUSH)) return VoxelId.bc("sweet_berry_bush_stage" + s.getValue(SweetBerryBushBlock.AGE) + "_voxel");
        Identifier id = BuiltInRegistries.BLOCK.getKey(s.getBlock());
        if (!id.getNamespace().equals("minecraft") || !BLOCKS.contains(id.getPath())) return null;
        return VoxelId.bc(id.getPath() + "_voxel");
    }
}
