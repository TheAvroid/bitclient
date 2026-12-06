/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import meteordevelopment.meteorclient.voxel.VoxelTextures;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.atlas.SpriteResourceLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Set;

/** BitClient: the block atlas loads every block texture as 10 x 10 voxel cells ({@link VoxelTextures}, J). */
@Mixin(SpriteLoader.class)
public abstract class VoxelTextureLoaderMixin {
    @Shadow @Final private Identifier location;

    @ModifyExpressionValue(method = "loadAndStitch", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/texture/atlas/SpriteResourceLoader;create(Ljava/util/Set;)Lnet/minecraft/client/renderer/texture/atlas/SpriteResourceLoader;"))
    private SpriteResourceLoader bitclient$voxelTextures(SpriteResourceLoader original, @com.llamalad7.mixinextras.sugar.Local(argsOnly = true) Set<MetadataSectionType<?>> additional) {
        return VoxelTextures.wrap(original, location, additional);
    }
}
