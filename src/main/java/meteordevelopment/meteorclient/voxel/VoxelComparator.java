/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.mojang.math.Quadrant;
import net.minecraft.client.renderer.block.dispatch.Variant;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.ComparatorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ComparatorMode;

/**
 * BitClient's voxel COMPARATOR (user 2026-12-05: "make me a version of the comparator using our 10cm voxels. use the
 * repeater as an example"): bitclient:block/comparator_voxel[_on][_subtract] (tools/vox_assets.py comparator, from
 * bitclient/vox/comparator.vox), turned as vanilla's blockstate turns its own (south 0, west 90, north 180, east 270).
 * Its own class so it hot-swaps in; {@link VoxelTorchSwap} wraps the states, J swaps it with vanilla's like the rest.
 */
final class VoxelComparator {
    private VoxelComparator() {}

    static Variant variant(BlockState s) {
        Variant v = new Variant(Identifier.fromNamespaceAndPath("bitclient", "block/comparator_voxel"
            + (s.getValue(ComparatorBlock.POWERED) ? "_on" : "") + (s.getValue(ComparatorBlock.MODE) == ComparatorMode.SUBTRACT ? "_subtract" : "")));
        return switch (s.getValue(ComparatorBlock.FACING)) {
            case WEST -> v.withYRot(Quadrant.R90);
            case NORTH -> v.withYRot(Quadrant.R180);
            case EAST -> v.withYRot(Quadrant.R270);
            default -> v;
        };
    }
}
