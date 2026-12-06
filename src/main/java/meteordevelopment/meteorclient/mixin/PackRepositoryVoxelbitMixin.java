/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.mixin;

import meteordevelopment.meteorclient.voxel.VoxelbitAssets;
import net.minecraft.client.resources.ClientPackSource;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.RepositorySource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.LinkedHashSet;
import java.util.Set;

/** BitClient: the client's resource packs include voxelbit-assets.zip, required ({@link VoxelbitAssets}). */
@Mixin(PackRepository.class)
public abstract class PackRepositoryVoxelbitMixin {
    @Shadow @Final @Mutable private Set<RepositorySource> sources;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void bitclient$voxelbitAssets(RepositorySource[] given, CallbackInfo ci) {
        boolean client = false;
        for (RepositorySource s : given) client |= s instanceof ClientPackSource;
        if (!client) return;   // (data packs: not ours)
        Set<RepositorySource> s = new LinkedHashSet<>(this.sources);
        s.add(VoxelbitAssets::loadPacks);
        this.sources = s;
    }
}
