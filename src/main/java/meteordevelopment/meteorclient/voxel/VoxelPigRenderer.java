/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.PigRenderer;
import net.minecraft.client.renderer.entity.state.PigRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.phys.AABB;

/**
 * BitClient: Minecraft's pigs drawn as voxelbit's pink pig (user 2026-12-05: "put our pink pig from asset.bat into
 * bitclient and replace our current pig in minecraft") -- the WildMesh wild boar repainted pink (life/pig, baked by
 * bake_animals.py, copied by tools/vox_assets.py pig), every voxel 10 cm like the chickens: about 2.9 blocks nose to
 * tail and 1.7 high. Piglets keep Minecraft's model -- voxelbit has no piglet, and a voxel is never scaled. Clip: run
 * when moving fast (a struck pig's panic), walk when moving, else standing and now and then grazing (by its UUID).
 * Behaviour, sounds, saddles and riding stay vanilla (the saddle isn't drawn on the voxel pig). J = vanilla's pig.
 */
public class VoxelPigRenderer extends VoxelAnimalRenderer<Pig> {
    private final PigRenderer vanilla;

    public static class PigState extends State {
        public final PigRenderState piglet = new PigRenderState();
        public boolean isPiglet;
    }

    public VoxelPigRenderer(EntityRendererProvider.Context context) {
        super(context, 0.7F);
        this.vanilla = new PigRenderer(context);
        VoxelMobSwitch.pair(this, new PigRenderer(context));   // (J: vanilla's)
    }

    @Override
    public State createRenderState() {
        return new PigState();
    }

    @Override
    public void extractRenderState(Pig pig, State state, float partialTicks) {
        super.extractRenderState(pig, state, partialTicks);
        PigState ps = (PigState) state;
        final boolean restored = true;   // (user 2026-12-05 "restore the pig": vanilla's pig for all -- false = voxel adults)
        ps.isPiglet = restored || pig.isBaby();
        if (ps.isPiglet) this.vanilla.extractRenderState(pig, ps.piglet, partialTicks);
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        PigState ps = (PigState) state;
        if (ps.isPiglet) {
            this.vanilla.submit(ps.piglet, poseStack, collector, camera);
            return;
        }
        super.submit(state, poseStack, collector, camera);
    }

    @Override
    protected void choose(Pig pig, State state, double speed) {
        state.species = "pig";
        state.voxel = 0.1f;   // (voxelbit's 10 cm voxel)
        if (speed > 0.18) state.clip = VoxelModels.RUN;
        else if (speed > 0.01) state.clip = VoxelModels.WALK;
        else {
            long phase = (pig.tickCount / 160 + (pig.getUUID().getMostSignificantBits() & 7)) % 3;
            state.clip = phase == 2 ? VoxelModels.IDLE : VoxelModels.GRAZE;
        }
    }

    /** The voxel pig reaches past Minecraft's hitbox: kept drawn while any of it can be in view. */
    @Override
    protected AABB getBoundingBoxForCulling(Pig pig, float partialTicks) {
        AABB box = super.getBoundingBoxForCulling(pig, partialTicks);
        return pig.isBaby() ? box : box.inflate(1.1, 0, 1.1).expandTowards(0, 0.9, 0);
    }

    private static final java.util.Map<Pig, int[]> MEMORY = new java.util.WeakHashMap<>();

    @Override
    protected int[] clipMemory(Pig pig) {
        return MEMORY.computeIfAbsent(pig, k -> new int[] {-1, 0});
    }
}
