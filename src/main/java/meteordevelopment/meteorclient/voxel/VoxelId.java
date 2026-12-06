/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import net.minecraft.client.renderer.block.dispatch.Variant;
import net.minecraft.resources.Identifier;

/** BitClient: a voxel block model's variant, bitclient:block/&lt;path&gt;. */
final class VoxelId {
    private VoxelId() {}

    static Variant bc(String path) {
        return new Variant(Identifier.fromNamespaceAndPath("bitclient", "block/" + path));
    }
}
