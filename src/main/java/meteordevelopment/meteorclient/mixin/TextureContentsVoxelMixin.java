/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import meteordevelopment.meteorclient.voxel.VoxelTextures;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** BitClient: the block-breaking cracks (standalone textures) load as 10 cm voxel cells ({@link VoxelTextures#cracks}, J). */
@Mixin(TextureContents.class)
public abstract class TextureContentsVoxelMixin {
    @ModifyReturnValue(method = "load", at = @At("RETURN"))
    private static TextureContents bitclient$voxelCracks(TextureContents original, @Local(argsOnly = true) Identifier location) {
        return VoxelTextures.cracks(location, original);
    }
}
