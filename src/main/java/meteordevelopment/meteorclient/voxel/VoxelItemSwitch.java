/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.mojang.serialization.MapCodec;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.properties.conditional.ConditionalItemModelProperties;
import net.minecraft.client.renderer.item.properties.conditional.ConditionalItemModelProperty;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * BitClient: ITEMS ON J (user 2026-12-05: "I want the j keybind to act as a texture pack switch. so everything new made
 * out of 10cm voxels put on the j toggle"). An item model condition, "bitclient:voxel" = {@link VoxelTorchSwap#voxel}:
 * an item's definition (assets/minecraft/items/*.json, tools/vox_assets.py J_ITEM) draws the voxel model while it is
 * true, vanilla's while not -- asked every frame, so J flips held / dropped / framed items at once. Registered into
 * Minecraft's own list of condition properties (private: by reflection) before the item models load.
 */
public final class VoxelItemSwitch {
    private static boolean done;

    private VoxelItemSwitch() {}

    public record VoxelOn() implements ConditionalItemModelProperty {
        public static final MapCodec<VoxelOn> MAP_CODEC = MapCodec.unit(new VoxelOn());

        @Override
        public boolean get(ItemStack stack, ClientLevel level, LivingEntity entity, int seed, ItemDisplayContext context) {
            return VoxelTorchSwap.voxel;
        }

        @Override
        public MapCodec<VoxelOn> type() {
            return MAP_CODEC;
        }
    }

    public static void register() {
        if (done) return;
        try {
            Field f = ConditionalItemModelProperties.class.getDeclaredField("ID_MAPPER");
            f.setAccessible(true);
            Object mapper = f.get(null);
            Method put = mapper.getClass().getMethod("put", Object.class, Object.class);
            put.invoke(mapper, Identifier.fromNamespaceAndPath("bitclient", "voxel"), VoxelOn.MAP_CODEC);
            done = true;
            System.out.println("BitClient: item condition bitclient:voxel registered (J)");
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.out.println("BitClient: item condition bitclient:voxel NOT registered -- " + e);
        }
    }
}
