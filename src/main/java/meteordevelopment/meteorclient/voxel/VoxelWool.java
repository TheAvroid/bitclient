/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import net.minecraft.client.renderer.block.dispatch.Variant;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.BlockState;

/**
 * BitClient's voxel WOOL (user 2026-12-05: "can you also remake the wool block out of 10cm voxels"): the 16 wool blocks
 * draw bitclient:block/&lt;colour&gt;_wool_voxel (tools/vox_assets.py wool: 10 x 10 voxel faces from vanilla's texture);
 * {@link VoxelTorchSwap} wraps them, J swaps them with vanilla's. (Their items: the item definitions, on J too.)
 */
final class VoxelWool {
    private VoxelWool() {}

    static Variant variant(BlockState s) {
        Identifier id = BuiltInRegistries.BLOCK.getKey(s.getBlock());
        if (!id.getNamespace().equals("minecraft") || !id.getPath().endsWith("_wool")) return null;
        return new Variant(Identifier.fromNamespaceAndPath("bitclient", "block/" + id.getPath() + "_voxel"));
    }
}
