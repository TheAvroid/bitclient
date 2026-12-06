/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HorseRenderer;
import net.minecraft.client.renderer.entity.state.HorseRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.animal.equine.Horse;
import net.minecraft.world.phys.AABB;

/**
 * BitClient: Minecraft's horses drawn as voxelbit's (user 2026-12-05: "can you replace minecrafts horses with voxelbits
 * horses"; size picked by the user: "10 cm voxels, true voxelbit size") -- WildMesh's horse as voxelbit bakes it
 * (life/horse, tools/vox_assets.py horse), every voxel 10 cm like the chickens: about 7.7 blocks nose to tail and 3.7
 * high, much bigger than Minecraft's horse and its hitbox (a rider still sits where Minecraft puts one). Foals keep
 * Minecraft's model -- voxelbit has no foal, and its rule is a voxel is never scaled. Clip: run at a gallop, walk when
 * moving, graze while Minecraft's horse eats, alert while it rears, else standing (now and then grazing, by its UUID).
 * Behaviour, sounds, saddles and riding stay vanilla (saddle and armour aren't drawn on the voxel horse).
 */
public class VoxelHorseRenderer extends VoxelAnimalRenderer<Horse> {
    private final HorseRenderer vanilla;

    public static class HorseState extends State {
        public final HorseRenderState foal = new HorseRenderState();
        public boolean isFoal;
    }

    public VoxelHorseRenderer(EntityRendererProvider.Context context) {
        super(context, 1.2F);
        this.vanilla = new HorseRenderer(context);
    }

    @Override
    public State createRenderState() {
        return new HorseState();
    }

    @Override
    public void extractRenderState(Horse horse, State state, float partialTicks) {
        super.extractRenderState(horse, state, partialTicks);
        HorseState hs = (HorseState) state;
        hs.isFoal = horse.isBaby();
        if (hs.isFoal) this.vanilla.extractRenderState(horse, hs.foal, partialTicks);
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        HorseState hs = (HorseState) state;
        if (hs.isFoal) {
            this.vanilla.submit(hs.foal, poseStack, collector, camera);
            return;
        }
        super.submit(state, poseStack, collector, camera);
    }

    @Override
    protected void choose(Horse horse, State state, double speed) {
        state.species = "horse";
        state.voxel = 0.1f;   // (voxelbit's 10 cm voxel)
        if (horse.isStanding()) state.clip = VoxelModels.ALERT;
        else if (speed > 0.25) state.clip = VoxelModels.RUN;
        else if (speed > 0.01) state.clip = VoxelModels.WALK;
        else if (horse.isEating()) state.clip = VoxelModels.GRAZE;
        else {
            long phase = (horse.tickCount / 200 + (horse.getUUID().getMostSignificantBits() & 7)) % 3;
            state.clip = phase == 2 ? VoxelModels.GRAZE : VoxelModels.IDLE;
        }
    }

    /** The voxel horse reaches far past Minecraft's hitbox: kept drawn while any of it can be in view. */
    @Override
    protected AABB getBoundingBoxForCulling(Horse horse, float partialTicks) {
        AABB box = super.getBoundingBoxForCulling(horse, partialTicks);
        return horse.isBaby() ? box : box.inflate(3.3, 0, 3.3).expandTowards(0, 2.3, 0);
    }

    private static final java.util.Map<Horse, int[]> MEMORY = new java.util.WeakHashMap<>();

    @Override
    protected int[] clipMemory(Horse horse) {
        return MEMORY.computeIfAbsent(horse, k -> new int[] {-1, 0});
    }
}
