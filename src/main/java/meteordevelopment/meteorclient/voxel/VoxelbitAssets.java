/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import meteordevelopment.meteorclient.MeteorClient;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * BitClient: VOXELBIT'S ASSETS IN THEIR OWN FILE (user 2026-12-05: "did you ship voxelbit assets in their own seperate
 * file?" -- "yes"). Every voxel model and texture, voxelbit's animals and the voxel model table live in
 * &lt;game dir&gt;/bitclient/voxelbit-assets.zip (built by gradle's voxelbitAssets task, not in the jar), loaded as a
 * REQUIRED resource pack: always on, not in the pack list to switch off (PackRepositoryVoxelbitMixin adds it to the
 * client's packs only). The animals' frames read straight from the zip when the packs are not loaded yet (client start).
 */
public final class VoxelbitAssets {
    public static final String FILE = "voxelbit-assets.zip";
    private static ZipFile zip;

    private VoxelbitAssets() {}

    public static Path path() {
        return FabricLoader.getInstance().getGameDir().resolve("bitclient").resolve(FILE);
    }

    /** The client's pack source: the zip as a required pack (just above vanilla), if it is there. */
    public static void loadPacks(Consumer<Pack> out) {
        Path p = path();
        if (!Files.isRegularFile(p)) {
            MeteorClient.LOG.error("BitClient: {} is missing -- the voxel models, textures and animals will not show", p);
            return;
        }
        Pack pack = Pack.readMetaAndCreate(
            new PackLocationInfo("bitclient_voxelbit_assets", Component.literal("voxelbit assets"), PackSource.BUILT_IN, Optional.empty()),
            new FilePackResources.FileResourcesSupplier(p), PackType.CLIENT_RESOURCES,
            new PackSelectionConfig(true, Pack.Position.BOTTOM, false));
        if (pack == null) MeteorClient.LOG.error("BitClient: {} is not a valid resource pack", p);
        else out.accept(pack);
    }

    /** One file of the zip ("assets/bitclient/..."), or null. */
    public static synchronized InputStream open(String path) {
        try {
            if (zip == null) {
                Path p = path();
                if (!Files.isRegularFile(p)) return null;
                zip = new ZipFile(p.toFile());
            }
            ZipEntry e = zip.getEntry(path.startsWith("/") ? path.substring(1) : path);
            return e == null ? null : zip.getInputStream(e);
        } catch (Exception ex) {
            return null;
        }
    }
}
