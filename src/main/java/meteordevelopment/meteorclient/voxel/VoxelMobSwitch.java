/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * BitClient: THE VOXEL MOBS ON J (user 2026-12-05: "I want the j keybind to act as a texture pack switch. so everything
 * new made out of 10cm voxels put on the j toggle"). Each voxel renderer (chicken, cod, salmon, bee) is made with
 * vanilla's own renderer beside it ({@link #pair}); while J says vanilla, the voxel one fills vanilla's render state
 * too and hands the drawing to it -- vanilla's model, textures, name tag, everything. Kept out of the renderers' fields
 * (here, by renderer / by state) so it hot-swaps in.
 */
final class VoxelMobSwitch {
    private static final Map<EntityRenderer<?, ?>, EntityRenderer<?, ?>> VANILLA = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<EntityRenderState, EntityRenderState> STATES = Collections.synchronizedMap(new WeakHashMap<>());

    private VoxelMobSwitch() {}

    static void pair(EntityRenderer<?, ?> voxel, EntityRenderer<?, ?> vanilla) {
        VANILLA.put(voxel, vanilla);
    }

    /** After the voxel renderer filled its state: vanilla's too, when J says vanilla. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void extract(EntityRenderer<?, ?> voxel, Entity entity, EntityRenderState state, float partialTicks) {
        if (VoxelTorchSwap.voxel) return;
        EntityRenderer v = VANILLA.get(voxel);
        if (v != null) STATES.put(state, v.createRenderState(entity, partialTicks));
    }

    /** True when vanilla drew it (the voxel renderer then draws nothing). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static boolean submit(EntityRenderer<?, ?> voxel, EntityRenderState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (VoxelTorchSwap.voxel) return false;
        EntityRenderer v = VANILLA.get(voxel);
        EntityRenderState s = STATES.get(state);
        if (v == null || s == null) return false;
        v.submit(s, pose, collector, camera);
        return true;
    }
}
