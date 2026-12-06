/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.mojang.math.Quadrant;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.model.FabricBlockStateModel;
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
import net.minecraft.world.level.block.RedstoneWireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.RedstoneSide;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

/**
 * BitClient: the REDSTONE LINE on J (user 2026-12-05: "I want the j keybind to act as a texture pack switch ...
 * currently the redstone line doesnt switch for example"). The voxel dust was a blockstate that replaced vanilla's
 * outright; now vanilla's blockstate stays and each state's model holds both looks, as the torch / repeater / lever do:
 * voxel = the multipart tools/vox_assets.py redstone used to write, picked here -- the dot always; per side an arm
 * when it is "side" or "up" and a climb up the wall when "up" (north 0, east 90, south 180, west 270).
 */
final class VoxelDust {
    private VoxelDust() {}

    private static final Object[][] SIDES = {
        {RedstoneWireBlock.NORTH, Quadrant.R0}, {RedstoneWireBlock.EAST, Quadrant.R90},
        {RedstoneWireBlock.SOUTH, Quadrant.R180}, {RedstoneWireBlock.WEST, Quadrant.R270}};

    private static Variant v(String name, Quadrant y) {
        return new Variant(Identifier.fromNamespaceAndPath("bitclient", "block/redstone_voxel_" + name)).withYRot(y);
    }

    @SuppressWarnings("unchecked")
    static List<Variant> parts(BlockState s) {
        List<Variant> out = new ArrayList<>();
        out.add(v("dot", Quadrant.R0));
        for (Object[] side : SIDES) {
            RedstoneSide r = s.getValue((EnumProperty<RedstoneSide>) side[0]);
            if (r != RedstoneSide.NONE) out.add(v("arm", (Quadrant) side[1]));
            if (r == RedstoneSide.UP) out.add(v("up", (Quadrant) side[1]));
        }
        return out;
    }

    static BlockStateModel.UnbakedRoot wrap(BlockStateModel.UnbakedRoot vanilla, BlockState s) {
        return s.is(Blocks.REDSTONE_WIRE) ? new Root(vanilla, parts(s)) : vanilla;
    }

    private record Root(BlockStateModel.UnbakedRoot vanilla, List<Variant> parts) implements BlockStateModel.UnbakedRoot {
        @Override
        public BlockStateModel bake(BlockState state, ModelBaker baker) {
            List<BlockStateModel> baked = new ArrayList<>();
            for (Variant p : parts) baked.add(new SingleVariant.Unbaked(p).bake(baker));
            return new Swap(vanilla.bake(state, baker), new Group(baked));
        }

        @Override
        public Object visualEqualityGroup(BlockState state) {
            return Arrays.asList(vanilla.visualEqualityGroup(state), parts);
        }

        @Override
        public void resolveDependencies(ResolvableModel.Resolver resolver) {
            vanilla.resolveDependencies(resolver);
            for (Variant p : parts) p.resolveDependencies(resolver);
        }
    }

    /** Several baked parts drawn as one (a multipart's chosen pieces). */
    record Group(List<BlockStateModel> parts) implements BlockStateModel, FabricBlockStateModel {
        @Override public void collectParts(RandomSource random, List<BlockStateModelPart> out) { for (BlockStateModel m : parts) m.collectParts(random, out); }
        @Override public Material.Baked particleMaterial() { return parts.get(0).particleMaterial(); }
        @Override public int materialFlags() { int f = 0; for (BlockStateModel m : parts) f |= m.materialFlags(); return f; }

        @Override
        public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random, Predicate<Direction> cullTest) {
            for (BlockStateModel m : parts) ((FabricBlockStateModel) m).emitQuads(emitter, level, pos, state, random, cullTest);
        }

        @Override
        public Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
            List<Object> keys = new ArrayList<>();
            for (BlockStateModel m : parts) {
                Object k = ((FabricBlockStateModel) m).createGeometryKey(level, pos, state, random);
                if (k == null) return null;
                keys.add(k);
            }
            return keys;
        }

        @Override
        public Material.Baked particleMaterial(BlockAndTintGetter level, BlockPos pos, BlockState state) {
            return ((FabricBlockStateModel) parts.get(0)).particleMaterial(level, pos, state);
        }

        @Override
        public int materialFlags(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
            int f = 0;
            for (BlockStateModel m : parts) f |= ((FabricBlockStateModel) m).materialFlags(level, pos, state, random);
            return f;
        }
    }

    /** J's pick between vanilla's model and the voxel one ({@link VoxelTorchSwap#voxel}). */
    record Swap(BlockStateModel vanilla, BlockStateModel voxelModel) implements BlockStateModel, FabricBlockStateModel {
        private BlockStateModel cur() { return VoxelTorchSwap.voxel ? voxelModel : vanilla; }
        private FabricBlockStateModel fab() { return (FabricBlockStateModel) cur(); }

        @Override public void collectParts(RandomSource random, List<BlockStateModelPart> parts) { cur().collectParts(random, parts); }
        @Override public Material.Baked particleMaterial() { return cur().particleMaterial(); }
        @Override public int materialFlags() { return cur().materialFlags(); }

        @Override
        public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random, Predicate<Direction> cullTest) {
            fab().emitQuads(emitter, level, pos, state, random, cullTest);
        }

        @Override
        public Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
            Object k = fab().createGeometryKey(level, pos, state, random);
            return k == null ? null : Arrays.asList(VoxelTorchSwap.voxel, k);
        }

        @Override
        public Material.Baked particleMaterial(BlockAndTintGetter level, BlockPos pos, BlockState state) { return fab().particleMaterial(level, pos, state); }

        @Override
        public int materialFlags(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) { return fab().materialFlags(level, pos, state, random); }
    }
}
