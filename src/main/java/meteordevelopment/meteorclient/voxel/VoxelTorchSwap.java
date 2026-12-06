/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.mojang.math.Quadrant;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.model.FabricBlockStateModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.block.dispatch.SingleVariant;
import net.minecraft.client.renderer.block.dispatch.Variant;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ResolvableModel;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneTorchBlock;
import net.minecraft.world.level.block.RedstoneWallTorchBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

/**
 * BitClient (user 2026-12-05: "make a redstone torch out of 10cm voxels, copy the torch from voxelbit, but instead of
 * fire color make it red" + "let me toggle between the old torch and new torch with j key"). The redstone torch and
 * wall torch keep vanilla's blockstates; every state's model is wrapped to hold BOTH vanilla's and voxelbit's
 * (bitclient:block/redstone_(wall_)torch_voxel(_off), from tools/vox_assets.py torch) and to draw whichever {@link #voxel}
 * says. J flips it and rebuilds the loaded chunks -- no resource reload. Starts on voxelbit's each launch.
 */
public final class VoxelTorchSwap {
    public static volatile boolean voxel = true;

    private VoxelTorchSwap() {}

    public static void toggle() {
        voxel = !voxel;
        Minecraft mc = Minecraft.getInstance();
        // (every block texture is voxel cells too since 12-05 -- VoxelTextures: the atlas is rebuilt, so J reloads the
        //  resources, as switching a texture pack does; that re-meshes the chunks as well)
        mc.reloadResourcePacks();
    }

    public static void register() {
        ModelLoadingPlugin.register(ctx -> ctx.modifyBlockModelOnLoad().register((root, c) -> {
            if (c.state().is(Blocks.REDSTONE_WIRE)) return VoxelDust.wrap(root, c.state());   // (J: the line too)
            Variant v = voxelVariant(c.state());
            return VoxelCarve.wrap(v == null ? root : new Root(root, v), c.state());   // (full blocks: cracks carved 1 voxel deep)
        }));
    }

    /** voxelbit's model for this state, rotated as vanilla's wall torch is (east 0, south 90, west 180, north 270). The
     *  REPEATER too (user 2026-12-05: "recreate the redstone repeater with 10cm voxels and using our just made redstone
     *  torch"): bitclient:block/repeater_voxel_<delay>tick[_on][_locked], vanilla's turn (south 0, west 90, north 180, east 270). */
    private static Variant voxelVariant(BlockState s) {
        if (s.is(Blocks.LEVER)) return VoxelLever.variant(s);
        if (s.is(Blocks.COMPARATOR)) return VoxelComparator.variant(s);
        if (s.is(Blocks.STONE_BUTTON)) return VoxelButton.variant(s);
        Variant wool = VoxelWool.variant(s);
        if (wool != null) return wool;
        Variant full = VoxelFull.variant(s);
        if (full != null) return full;
        if (s.is(Blocks.REPEATER)) {
            Variant r = new Variant(Identifier.fromNamespaceAndPath("bitclient", "block/repeater_voxel_" + s.getValue(RepeaterBlock.DELAY)
                + "tick" + (s.getValue(RepeaterBlock.POWERED) ? "_on" : "") + (s.getValue(RepeaterBlock.LOCKED) ? "_locked" : "")));
            Direction f = s.getValue(RepeaterBlock.FACING);
            if (f == Direction.WEST) return r.withYRot(Quadrant.R90);
            if (f == Direction.NORTH) return r.withYRot(Quadrant.R180);
            if (f == Direction.EAST) return r.withYRot(Quadrant.R270);
            return r;
        }
        boolean wall = s.is(Blocks.REDSTONE_WALL_TORCH);
        if (!wall && !s.is(Blocks.REDSTONE_TORCH)) return null;
        boolean lit = s.getValue(RedstoneTorchBlock.LIT);
        Variant v = new Variant(Identifier.fromNamespaceAndPath("bitclient",
            "block/redstone_" + (wall ? "wall_" : "") + "torch_voxel" + (lit ? "" : "_off")));
        if (!wall) return v;
        return switch (s.getValue(RedstoneWallTorchBlock.FACING)) {
            case SOUTH -> v.withYRot(Quadrant.R90);
            case WEST -> v.withYRot(Quadrant.R180);
            case NORTH -> v.withYRot(Quadrant.R270);
            default -> v;
        };
    }

    private record Root(BlockStateModel.UnbakedRoot vanilla, Variant voxelVariant) implements BlockStateModel.UnbakedRoot {
        @Override
        public BlockStateModel bake(BlockState state, ModelBaker baker) {
            LeverPose.bake(state, voxelVariant, baker);   // (a lever: its swing's poses too)
            RepeaterPose.bake(state, voxelVariant, baker);   // (a repeater: its delay torch's slide)
            ButtonPose.bake(state, voxelVariant, baker);     // (a stone button: its press)
            VoxelLeafLod.bake(state, voxelVariant, baker);   // (spruce leaves: the far 6-face model too)
            return new Swap(vanilla.bake(state, baker), new SingleVariant.Unbaked(voxelVariant).bake(baker));
        }

        @Override
        public Object visualEqualityGroup(BlockState state) {
            return Arrays.asList(vanilla.visualEqualityGroup(state), voxelVariant);
        }

        @Override
        public void resolveDependencies(ResolvableModel.Resolver resolver) {
            vanilla.resolveDependencies(resolver);
            voxelVariant.resolveDependencies(resolver);
            LeverPose.resolve(voxelVariant, resolver);
            RepeaterPose.resolve(voxelVariant, resolver);
            ButtonPose.resolve(voxelVariant, resolver);
            VoxelLeafLod.resolve(voxelVariant, resolver);
        }
    }

    private record Swap(BlockStateModel vanilla, BlockStateModel voxelModel) implements BlockStateModel, FabricBlockStateModel {
        private BlockStateModel cur() { return voxel ? voxelModel : vanilla; }
        private FabricBlockStateModel fab() { return (FabricBlockStateModel) cur(); }

        @Override public void collectParts(RandomSource random, List<BlockStateModelPart> parts) { cur().collectParts(random, parts); }
        @Override public Material.Baked particleMaterial() { return cur().particleMaterial(); }
        @Override public int materialFlags() { return cur().materialFlags(); }

        @Override
        public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                              Predicate<Direction> cullTest) {
            BlockStateModel pose = !voxel ? null : state.is(Blocks.REPEATER) ? RepeaterPose.model(state, pos)
                : state.is(Blocks.STONE_BUTTON) ? ButtonPose.model(state, pos) : LeverPose.model(state, pos);
            if (pose instanceof FabricBlockStateModel fb) {   // a lever mid-swing / a repeater mid-slide: this moment's pose
                fb.emitQuads(emitter, level, pos, state, random, cullTest);
                return;
            }
            if (voxel && VoxelLeafLod.handles(state) && VoxelLeafLod.emit(emitter, level, pos, state, random, cullTest)) return;   // (6 faces: far / enclosed)
            fab().emitQuads(emitter, level, pos, state, random, cullTest);
        }

        @Override
        public Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
            if (voxel && (LeverPose.model(state, pos) != null || RepeaterPose.model(state, pos) != null || ButtonPose.model(state, pos) != null)) return null;   // (mid-move: never cached)
            Object k = fab().createGeometryKey(level, pos, state, random);
            if (k == null) return null;
            return voxel && VoxelLeafLod.handles(state) ? null : Arrays.asList(voxel, k);   // (leaves, plants: by distance + neighbours -- never cached)
        }

        @Override
        public Material.Baked particleMaterial(BlockAndTintGetter level, BlockPos pos, BlockState state) {
            return fab().particleMaterial(level, pos, state);
        }

        @Override
        public int materialFlags(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
            return fab().materialFlags(level, pos, state, random);
        }
    }
}
