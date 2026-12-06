/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.FoxRenderer;
import net.minecraft.client.renderer.entity.state.FoxRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.animal.fox.Fox;
import net.minecraft.world.phys.AABB;

/**
 * BitClient: Minecraft's foxes drawn as voxelbit's (user 2026-12-05: "also bring in the fox model ... to our bitclient") --
 * the red fox as life/redfox, the snow fox as life/arcticfox (copied by tools/vox_assets.py fox), every voxel 10 cm like
 * the chickens. Clip: run when moving fast, walk when moving, alert while crouching / pouncing, else idle and now and then
 * grazing (by its UUID). Cubs, and foxes asleep, sitting or face-planted in snow keep Minecraft's model (voxelbit has no
 * cub nor those poses), as does what a fox carries in its mouth (vanilla draws it only with its own model). Behaviour and
 * sounds stay vanilla. J = vanilla's fox.
 */
public class VoxelFoxRenderer extends VoxelAnimalRenderer<Fox> {
    private final FoxRenderer vanilla;

    public static class FoxState extends State {
        public final FoxRenderState fox = new FoxRenderState();
        public boolean isVanilla;
    }

    public VoxelFoxRenderer(EntityRendererProvider.Context context) {
        super(context, 0.4F);
        this.vanilla = new FoxRenderer(context);
        VoxelMobSwitch.pair(this, new FoxRenderer(context));   // (J: vanilla's)
    }

    /** Dev (LiveCall): put the voxel fox into the running game (the entity renderers are rebuilt by the reload). */
    public static void registerLive() {
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(net.minecraft.world.entity.EntityTypes.FOX, VoxelFoxRenderer::new);
        net.minecraft.client.Minecraft.getInstance().reloadResourcePacks();
    }

    @Override
    public State createRenderState() {
        return new FoxState();
    }

    @Override
    public void extractRenderState(Fox fox, State state, float partialTicks) {
        super.extractRenderState(fox, state, partialTicks);
        FoxState fs = (FoxState) state;
        fs.isVanilla = fox.isBaby() || fox.isSleeping() || fox.isSitting() || fox.isFaceplanted();
        if (fs.isVanilla) this.vanilla.extractRenderState(fox, fs.fox, partialTicks);
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        FoxState fs = (FoxState) state;
        if (fs.isVanilla) {
            this.vanilla.submit(fs.fox, poseStack, collector, camera);
            return;
        }
        super.submit(state, poseStack, collector, camera);
    }

    @Override
    protected void choose(Fox fox, State state, double speed) {
        state.species = fox.getVariant() == Fox.Variant.SNOW ? "arcticfox" : "redfox";
        state.voxel = 0.1f;   // (voxelbit's 10 cm voxel)
        if (speed > 0.18) state.clip = VoxelModels.RUN;
        else if (speed > 0.01) state.clip = VoxelModels.WALK;
        else if (fox.isCrouching() || fox.isPouncing()) state.clip = VoxelModels.ALERT;
        else {
            long phase = (fox.tickCount / 160 + (fox.getUUID().getMostSignificantBits() & 7)) % 3;
            state.clip = phase == 2 ? VoxelModels.GRAZE : VoxelModels.IDLE;
        }
    }

    /** The voxel fox reaches past Minecraft's hitbox: kept drawn while any of it can be in view. */
    @Override
    protected AABB getBoundingBoxForCulling(Fox fox, float partialTicks) {
        AABB box = super.getBoundingBoxForCulling(fox, partialTicks);
        return fox.isBaby() ? box : box.inflate(0.6, 0, 0.6).expandTowards(0, 0.4, 0);
    }

    private static final java.util.Map<Fox, int[]> MEMORY = new java.util.WeakHashMap<>();

    @Override
    protected int[] clipMemory(Fox fox) {
        return MEMORY.computeIfAbsent(fox, k -> new int[] {-1, 0});
    }
}
