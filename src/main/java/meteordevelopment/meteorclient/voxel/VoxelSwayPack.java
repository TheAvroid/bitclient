/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import meteordevelopment.meteorclient.MeteorClient;

/**
 * BitClient: VOXEL PLANTS STAY IN ONE PIECE IN THE WIND (user 2026-12-05: "when plants are swaying in the wind, the pixels
 * that make up the voxel, disconnect ... fix this ... across the game"). Complementary Unbound sways a plant vertex only
 * when it is in the top half of its own texture (or above the block's lowest quarter) -- fine for a flat cross, but a voxel
 * plant is big planes with small caps, and a cap moved the full sway while the plane under it moved part of it: they came
 * apart. shaderpacks/ComplementaryUnbound_r5.10_bitclient is that pack with one rule changed: a plant vertex sways by its
 * height in the block (Iris' at_midBlock: 0 at the bottom, 1 at the top), so every vertex at one spot moves alike and the
 * voxels stay joined (leaves already sway every vertex by its place alone). The user's pack settings were copied over.
 */
public final class VoxelSwayPack {
    static final String FROM = "ComplementaryUnbound_r5.10.zip", TO = "ComplementaryUnbound_r5.10_bitclient";

    private VoxelSwayPack() {}

    /** Dev (LiveCall): the running game onto the patched pack (if it is on the original), saved, shaders reloaded. */
    public static void use() {
        try {
            var cfg = net.irisshaders.iris.Iris.getIrisConfig();
            String now = cfg.getShaderPackName().orElse("");
            if (!now.equals(FROM) && !now.equals(TO)) {
                MeteorClient.LOG.info("BitClient: shader pack is {}, left as it is", now);
                return;
            }
            cfg.setShaderPackName(TO);
            cfg.save();
            net.irisshaders.iris.Iris.reload();
            MeteorClient.LOG.info("BitClient: shaders now {}", TO);
        } catch (Exception e) {
            MeteorClient.LOG.warn("BitClient: could not switch the shader pack ({})", e.toString());
        }
    }
}
