/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.mojang.math.Quadrant;
import net.minecraft.client.renderer.block.dispatch.Variant;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;

/** BitClient's voxel LEVER's model per state, for {@link VoxelTorchSwap} (its own class so it hot-swaps in). */
final class VoxelLever {
    private VoxelLever() {}

    /** The LEVER (user 2026-12-05: "recreate the lever out of 10cm voxels ... make it rotate in the base off grid"):
     *  bitclient:block/lever_voxel[_on] (tools/vox_assets.py lever), turned exactly as vanilla's blockstate turns its
     *  own -- floor x 0 / wall x 90 / ceiling x 180; y north 0, east 90, south 180, west 270 (ceiling: south 0, west 90,
     *  north 180, east 270); and as vanilla, UNPOWERED draws the "_on" model (the handle the other way). */
    static Variant variant(BlockState s) {
        AttachFace face = s.getValue(LeverBlock.FACE);
        Direction f = s.getValue(LeverBlock.FACING);
        Variant v = new Variant(Identifier.fromNamespaceAndPath("bitclient", "block/lever_voxel" + (s.getValue(LeverBlock.POWERED) ? "" : "_on")));
        int y = switch (f) { case EAST -> 90; case SOUTH -> 180; case WEST -> 270; default -> 0; };
        if (face == AttachFace.CEILING) y = (y + 180) % 360;
        if (face == AttachFace.WALL) v = v.withXRot(Quadrant.R90);
        if (face == AttachFace.CEILING) v = v.withXRot(Quadrant.R180);
        return switch (y) { case 90 -> v.withYRot(Quadrant.R90); case 180 -> v.withYRot(Quadrant.R180); case 270 -> v.withYRot(Quadrant.R270); default -> v; };
    }

}
