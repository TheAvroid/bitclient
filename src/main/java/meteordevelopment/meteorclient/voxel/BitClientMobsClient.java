/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.world.entity.EntityTypes;

/**
 * BitClient's animals: voxelbit's chicken (hen / rooster / chick), cod, salmon and bee in place of Minecraft's, every voxel
 * 10 cm. (Taken out again 12-02: the deer -- "remove the deer actually" -- and the cow -- "restore the cows to the
 * original mobs".)
 */
public class BitClientMobsClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        GamemodeShortcuts.register(); // (/survival, /creative)
        VoxelTorchSwap.register();    // the redstone torch: voxelbit's or vanilla's, J swaps
        VoxelModelSwap.register();    // every flat block model (flowers, crops, rails, ...) as 10 cm voxels while J says voxel
        VoxelItemSwitch.register();   // items too: "bitclient:voxel" = J, for the item model definitions
        GameRestart.register();       // after the game menu's Restart: straight back into that world / server
        VoxWatch.register();          // dev: a saved bitclient/vox/*.vox rebuilds + reloads its model live
        VoxEdit.register();           // dev: a feather's right-click takes a voxel out of its .vox
        EntityRendererRegistry.register(EntityTypes.CHICKEN, VoxelChickenRenderer::new);
        EntityRendererRegistry.register(EntityTypes.COD, c -> new VoxelFishRenderer<>(c, "cod_wm"));
        EntityRendererRegistry.register(EntityTypes.SALMON, c -> new VoxelFishRenderer<>(c, "salmon_wm"));
        EntityRendererRegistry.register(EntityTypes.BEE, VoxelBeeRenderer::new);   // (user 2026-12-04: voxelbit's bees)
        EntityRendererRegistry.register(EntityTypes.FOX, VoxelFoxRenderer::new);   // (user 2026-12-05: voxelbit's red + arctic fox)
        // (voxelbit's pink pig -- VoxelPigRenderer -- taken out again the same day, user 2026-12-05: "restore the pig in
        //  bitclient": Minecraft's pigs as they were. Class + assets/bitclient/voxel/pig kept.)
        // (voxelbit's horse -- VoxelHorseRenderer -- taken out again the same day, user 2026-12-05: "go ahead and remove
        //  voxelbits horse from the game": Minecraft's horses as they were. Class + assets/bitclient/voxel/horse kept.)
        VoxelModels.preload("chicken", "rooster", "chick", "cod_wm", "salmon_wm", "bee", "redfox", "arcticfox");
    }
}
