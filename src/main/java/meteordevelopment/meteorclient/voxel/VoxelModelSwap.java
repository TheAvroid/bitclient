/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import meteordevelopment.meteorclient.MeteorClient;
import net.fabricmc.fabric.api.client.model.loading.v1.PreparableModelLoadingPlugin;
import net.minecraft.client.resources.model.UnbakedModel;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.Reader;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * BitClient: EVERYTHING FLAT IN 10 CM VOXELS (user 2026-12-05: "make these flowers out of voxels ... do this for everything
 * in the game", "make all the rails out of voxels", "when I plant carrots, nothing shows ... it should be voxel seeds /
 * voxelize all of the crops correctly"). tools/vox_assets.py flats rebuilt every block model with a flat element --
 * flowers, saplings, every crop stage, stems, vines, ladders, lily pads, chains, candles' wicks, ... -- out of 10 cm voxels,
 * and wrote the table assets/bitclient/voxel_models.json (vanilla model id -> bitclient model id; the rails map to their
 * hand-made voxel models). While J says voxel ({@link VoxelTorchSwap#voxel}; J reloads the resources) each listed vanilla
 * model loads as a model whose only content is its voxel twin as parent, so blockstates, tints and render types stay
 * vanilla's.
 */
public final class VoxelModelSwap {
    static final Identifier TABLE = Identifier.fromNamespaceAndPath("bitclient", "voxel_models.json");
    private static boolean registered;

    private VoxelModelSwap() {}

    /** A model that is only its parent. */
    record Parent(Identifier parent) implements UnbakedModel {}

    public static void register() {
        if (registered) return;
        registered = true;
        PreparableModelLoadingPlugin.register(
            (shared, executor) -> CompletableFuture.supplyAsync(() -> load(shared.resourceManager()), executor),
            (table, ctx) -> ctx.modifyModelOnLoad().register((model, c) -> {
                if (!VoxelTorchSwap.voxel || table.isEmpty()) return model;
                Identifier to = table.get(c.id());
                return to == null ? model : new Parent(to);
            }));
    }

    /** Dev (LiveCall): register in the running game and reload (the plugin is read at each resource reload). */
    public static void registerLive() {
        register();
        net.minecraft.client.Minecraft.getInstance().reloadResourcePacks();
    }

    static Map<Identifier, Identifier> load(ResourceManager rm) {
        Map<Identifier, Identifier> table = new HashMap<>();
        try (Reader r = rm.openAsReader(TABLE)) {
            JsonObject o = JsonParser.parseReader(r).getAsJsonObject();
            for (var e : o.entrySet()) table.put(Identifier.parse(e.getKey()), Identifier.parse(e.getValue().getAsString()));
        } catch (Exception e) {
            MeteorClient.LOG.warn("BitClient: no voxel model table ({})", e.toString());
        }
        return table;
    }
}
