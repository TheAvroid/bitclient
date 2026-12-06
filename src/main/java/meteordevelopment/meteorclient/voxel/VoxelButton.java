/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.mojang.math.Quadrant;
import net.minecraft.client.renderer.block.dispatch.Variant;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;

/**
 * BitClient's voxel STONE BUTTON (user 2026-12-05: "can you voxelize the stone button"): bitclient:block/
 * stone_button_voxel[_pressed] (tools/vox_assets.py stone_button, from bitclient/vox/stone_button.vox), turned as
 * vanilla's blockstate turns its own -- floor x 0 / wall x 90 / ceiling x 180; y north 0, east 90, south 180, west 270
 * (ceiling: +180). {@link VoxelTorchSwap} wraps the states, J swaps it with vanilla's.
 */
final class VoxelButton {
    private VoxelButton() {}

    static Variant variant(BlockState s) {
        AttachFace face = s.getValue(ButtonBlock.FACE);
        Direction f = s.getValue(ButtonBlock.FACING);
        Variant v = new Variant(Identifier.fromNamespaceAndPath("bitclient", "block/stone_button_voxel" + (s.getValue(ButtonBlock.POWERED) ? "_pressed" : "")));
        int y = switch (f) { case EAST -> 90; case SOUTH -> 180; case WEST -> 270; default -> 0; };
        if (face == AttachFace.CEILING) y = (y + 180) % 360;
        if (face == AttachFace.WALL) v = v.withXRot(Quadrant.R90);
        if (face == AttachFace.CEILING) v = v.withXRot(Quadrant.R180);
        return switch (y) { case 90 -> v.withYRot(Quadrant.R90); case 180 -> v.withYRot(Quadrant.R180); case 270 -> v.withYRot(Quadrant.R270); default -> v; };
    }
}
