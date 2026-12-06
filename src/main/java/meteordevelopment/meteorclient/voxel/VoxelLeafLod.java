/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.orbit.EventHandler;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.model.FabricBlockStateModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.SingleVariant;
import net.minecraft.client.renderer.block.dispatch.Variant;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ResolvableModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * BitClient: the voxel SPRUCE LEAVES (and, since 12-05, the voxel SHORT GRASS / FERN / SWEET BERRY BUSH within
 * {@link #PLANT_NEAR}) NEAR YOU ONLY (user 2026-12-05, after "why is my fps so bad now? is it the leaves":
 * "holes on the outside only" + "full voxel leaves near you only"; then doubled to 32). The full leaves (bitclient:block/spruce_leaves_voxel,
 * a real 10x10x10 volume in 60 planes) are 10x vanilla's faces; within {@link #NEAR} blocks of you they stay, further
 * out each leaf block is spruce_leaves_voxel_far -- the same volume as 6 outer faces with its empty voxels as holes
 * (tools/vox_assets.py spruce_leaves), vanilla's cost. The line is drawn from where you were when you last moved
 * {@link #STEP} blocks: then the chunk sections with spruce leaves on either side of the old or new line are meshed
 * again. Inside the canopy and between neighbouring leaves even less: see {@link #emit}. Only while J says voxel ({@link VoxelTorchSwap} draws vanilla's leaves otherwise).
 */
public final class VoxelLeafLod {
    static final int NEAR = 32, STEP = 4;   // (NEAR 16 -> 32: user 2026-12-05 "can you double the leaf lod")
    /** The voxel plants (short grass, fern, sweet berry bush -- user 2026-12-05): full voxels within this, 4 quads past it. */
    static final int PLANT_NEAR = 8;   // (16 -> 8, user 2026-12-05: "smaller full-voxel zone for plants")
    private static final Map<BlockState, BlockStateModel> FAR = new ConcurrentHashMap<>();
    /** The centre of the near zone (block coordinates); far everywhere until the first tick sets it. */
    private static volatile int cx, cy, cz;
    private static volatile boolean placed, hooked;

    private VoxelLeafLod() {}

    /** The voxel models with a far one beside them (bitclient:block/<x>_voxel -> <x>_voxel_far). */
    private static boolean hasFar(Variant v) {
        Identifier m = v.modelLocation();
        if (!m.getNamespace().equals("bitclient")) return false;
        String p = m.getPath();
        return p.equals("block/spruce_leaves_voxel") || p.equals("block/short_grass_voxel") || p.equals("block/fern_voxel") || p.equals("block/brown_mushroom_voxel") || p.equals("block/red_mushroom_voxel") || p.equals("block/sugar_cane_voxel")
            || p.equals("block/large_fern_bottom_voxel") || p.equals("block/large_fern_top_voxel")
            || p.startsWith("block/sweet_berry_bush_stage") && p.endsWith("_voxel");
    }

    /** THE GRASS TUFTS (user 2026-12-05 "make the grass strands like voxelbits"): short grass has 4 strand layouts
     *  (short_grass_voxel + _1.._3), one per block by its position. Read through tufts(): a field added live starts null. */
    private static Map<BlockState, BlockStateModel[]> tufts;

    private static Map<BlockState, BlockStateModel[]> tufts() {
        if (tufts == null) tufts = new ConcurrentHashMap<>();
        return tufts;
    }

    private static boolean isTufts(Variant v) {
        return v.modelLocation().getNamespace().equals("bitclient") && v.modelLocation().getPath().equals("block/short_grass_voxel");
    }

    static void resolve(Variant v, ResolvableModel.Resolver resolver) {
        if (isTufts(v)) for (int i = 1; i < 4; i++) v.withModel(Identifier.fromNamespaceAndPath("bitclient", "block/short_grass_voxel_" + i)).resolveDependencies(resolver);
        if (hasFar(v)) v.withModel(far(v)).resolveDependencies(resolver);
    }

    /** The full voxel leaves, baked again here so {@link #emit} can draw them with the inward faces hidden (lazy: a
     *  field added live starts null). */
    private static Map<BlockState, BlockStateModel> nearLeaves;

    private static Map<BlockState, BlockStateModel> nearLeaves() {
        if (nearLeaves == null) nearLeaves = new ConcurrentHashMap<>();
        return nearLeaves;
    }

    static void bake(BlockState state, Variant v, ModelBaker baker) {
        if (hasFar(v)) nearLeaves().put(state, new SingleVariant.Unbaked(v).bake(baker));   // (leaves and plants: the near model)
        if (isTufts(v)) {
            BlockStateModel[] m = new BlockStateModel[4];
            for (int i = 1; i < 4; i++)
                m[i] = new SingleVariant.Unbaked(v.withModel(Identifier.fromNamespaceAndPath("bitclient", "block/short_grass_voxel_" + i))).bake(baker);
            tufts().put(state, m);
        }
        if (!hasFar(v)) return;
        FAR.put(state, new SingleVariant.Unbaked(v.withModel(far(v))).bake(baker));
        ensure();
    }

    private static Identifier far(Variant v) {
        return Identifier.fromNamespaceAndPath("bitclient", v.modelLocation().getPath() + "_far");
    }

    /** The blocks drawn through {@link #emit} (VoxelTorchSwap asks). */
    static boolean handles(BlockState s) {
        return plant(s);   // (spruce leaves: vanilla's cube again since 12-05 -- "make the spruce leaves like the other leaves")
    }

    private static boolean plant(BlockState s) {
        return s.is(Blocks.SHORT_GRASS) || s.is(Blocks.FERN) || s.is(Blocks.LARGE_FERN) || s.is(Blocks.BROWN_MUSHROOM) || s.is(Blocks.RED_MUSHROOM) || s.is(Blocks.SUGAR_CANE) || s.is(Blocks.SWEET_BERRY_BUSH);
    }

    /**
     * Draws this spruce leaf block as the 6-face leaves when it is beyond NEAR of you, or ENCLOSED (user 2026-12-05,
     * "how can you optimize the leaves more" -> yes to 1 + 2: leaves or a full block on all 6 sides -- inside the canopy
     * you only ever see it through the holes of the leaves around it); returns false for the full voxel leaves. The
     * 6-face leaves also hide a face whose neighbour is leaves with leaves (or a full block) behind it too -- as
     * vanilla's fast leaves, but the first leaf layer behind an outside one keeps its faces, so the holes still show leaves.
     */
    static boolean emit(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                        Predicate<Direction> cullTest) {
        BlockStateModel m = FAR.get(state);
        if (!(m instanceof FabricBlockStateModel far)) return false;
        if (plant(state)) {   // (a plant: by distance only)
            // (NO DISTANCE SWITCH FOR PLANTS since 12-05, user: "remove the LOD you have on the bushes and ferns, etc, its
            //  not working properly" -- every plant is its full voxel model at any distance; the far models go unused)
            {
                BlockStateModel[] t = tufts().get(state);
                int i = (int) ((pos.asLong() * 0x9E3779B97F4A7C15L) >>> 62);   // (the block's own layout, 0..3)
                BlockStateModel m0 = t != null && i > 0 ? t[i] : nearLeaves().get(state);
                if (!(m0 instanceof FabricBlockStateModel nm)) return false;
                // ON THE 10 CM GRID (12-05, "no strands connected to each other"): Minecraft shifts grass / ferns / flowers
                // a random bit sideways per block -- undone here, so the voxels line up with the world's grid and the
                // strands of neighbouring blocks never meet.
                net.minecraft.world.phys.Vec3 off = state.getOffset(pos);
                boolean shifted = off.x != 0 || off.y != 0 || off.z != 0;
                if (shifted) {
                    float ox = (float) off.x, oy = (float) off.y, oz = (float) off.z;
                    emitter.pushTransform(q -> {
                        for (int k = 0; k < 4; k++) q.pos(k, q.x(k) - ox, q.y(k) - oy, q.z(k) - oz);
                        return true;
                    });
                }
                nm.emitQuads(emitter, level, pos, state, random, cullTest);
                if (shifted) emitter.popTransform();
                return true;
            }
        }
        boolean distant = !placed || dist2(pos) > (long) NEAR * NEAR;
        if (!distant && !enclosed(level, pos)) {
            // NEAR, ON THE OUTSIDE (user 2026-12-05: "hide inward-facing faces on the nearby leaves"): the full voxel
            // leaves, but every plane facing a neighbour that is leaves with leaves (or a full block) behind it is
            // hidden -- as the far ones: seen from that side only through two leaf blocks' holes. Every plane carries
            // its facing as cullface (tools/vox_assets.py spruce_leaves), so an outside leaf draws its open sides only.
            if (!(nearLeaves().get(state) instanceof FabricBlockStateModel near)) return false;
            near.emitQuads(emitter, level, pos, state, random, d -> cullTest.test(d) || d != null && hidden(level, pos, d));
            return true;
        }
        far.emitQuads(emitter, level, pos, state, random, d -> cullTest.test(d) || d != null && hidden(level, pos, d));   // (d null = the unculled quads)
        return true;
    }

    private static long dist2(BlockPos pos) {
        long dx = pos.getX() - cx, dy = pos.getY() - cy, dz = pos.getZ() - cz;
        return dx * dx + dy * dy + dz * dz;
    }

    private static boolean leafy(BlockState b) {
        return b.getBlock() instanceof LeavesBlock;
    }

    private static boolean enclosed(BlockAndTintGetter level, BlockPos pos) {
        BlockPos.MutableBlockPos n = new BlockPos.MutableBlockPos();
        for (Direction d : Direction.values()) {
            BlockState b = level.getBlockState(n.setWithOffset(pos, d));
            if (!leafy(b) && !b.isSolidRender()) return false;
        }
        return true;
    }

    /** Leaves next to it that way, and leaves or a full block one further (Sodium's chunk slice reaches 2 blocks out). */
    private static boolean hidden(BlockAndTintGetter level, BlockPos pos, Direction d) {
        if (!leafy(level.getBlockState(pos.relative(d)))) return false;
        BlockState beyond = level.getBlockState(pos.relative(d, 2));
        return leafy(beyond) || beyond.isSolidRender();
    }

    /** Dev: every loaded chunk meshed again (after a live change to how the leaves draw -- as J does). */
    public static void remesh() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.levelExtractor != null) mc.levelExtractor.allChanged();
    }

    private static void ensure() {
        if (hooked) return;
        hooked = true;
        Thread t = new Thread(() -> {
            try {
                while (MeteorClient.mc == null) Thread.sleep(250);
                MeteorClient.mc.execute(() -> MeteorClient.EVENT_BUS.subscribe(VoxelLeafLod.class));
            } catch (InterruptedException ignored) {}
        }, "BitClient leaf lod");
        t.setDaemon(true);
        t.start();
    }

    @EventHandler
    private static void onTick(TickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.levelExtractor == null) { placed = false; return; }
        BlockPos p = mc.player.blockPosition();
        if (placed) {
            long dx = p.getX() - cx, dy = p.getY() - cy, dz = p.getZ() - cz;
            if (dx * dx + dy * dy + dz * dz < (long) STEP * STEP) return;
        }
        boolean had = placed;
        int ox = cx, oy = cy, oz = cz;
        cx = p.getX(); cy = p.getY(); cz = p.getZ();
        placed = true;
        if (!VoxelTorchSwap.voxel) return;   // (vanilla's leaves drawn: nothing to re-mesh)

        // Only the sections the near/far line actually crossed (user 2026-12-05: "less rebuilding while you walk"): a
        // section entirely inside both the old and the new zone, or entirely outside both, draws the same -- skipped.
        // Of the rest, only those that may hold spruce leaves (or, for the plants' smaller zone, voxel plants).
        Set<Long> sections = new HashSet<>();
        addAround(sections, cx, cy, cz, NEAR);
        if (had) addAround(sections, ox, oy, oz, NEAR);   // (first placement in a world: far was drawn everywhere -- the new zone only)
        ClientLevel level = mc.level;
        for (long s : sections) {
            int sx = SectionPos.x(s), sy = SectionPos.y(s), sz = SectionPos.z(s);
            boolean leaves = false, plants = false;   // (no LOD left: plants 12-05, spruce leaves 12-05 eve -- nothing to rebuild)
            if (!leaves && !plants) continue;
            int i = level.getSectionIndexFromSectionY(sy);
            if (i < 0 || i >= level.getSectionsCount()) continue;
            LevelChunk chunk = level.getChunkSource().getChunk(sx, sz, false);
            if (chunk == null) continue;
            LevelChunkSection section = chunk.getSection(i);
            if (section.hasOnlyAir() || !section.maybeHas(b -> leaves && b.is(Blocks.SPRUCE_LEAVES) || plants && plant(b))) continue;
            mc.levelExtractor.setSectionDirty(sx, sy, sz);
        }
    }

    /** Whether some block of this section is near on one side of the move and far on the other (radius r). */
    private static boolean crossed(int sx, int sy, int sz, int r, boolean had, int ox, int oy, int oz) {
        long r2 = (long) r * r;
        boolean outNew = minD2(sx, sy, sz, cx, cy, cz) > r2, inNew = maxD2(sx, sy, sz, cx, cy, cz) <= r2;
        if (!had) return !outNew;
        boolean outOld = minD2(sx, sy, sz, ox, oy, oz) > r2, inOld = maxD2(sx, sy, sz, ox, oy, oz) <= r2;
        return !(inNew && inOld || outNew && outOld);
    }

    private static long minD2(int sx, int sy, int sz, int x, int y, int z) {
        return sq(clampDist(x, sx)) + sq(clampDist(y, sy)) + sq(clampDist(z, sz));
    }

    private static long maxD2(int sx, int sy, int sz, int x, int y, int z) {
        return sq(Math.max(Math.abs(x - (sx << 4)), Math.abs(x - (sx << 4) - 15)))
            + sq(Math.max(Math.abs(y - (sy << 4)), Math.abs(y - (sy << 4) - 15)))
            + sq(Math.max(Math.abs(z - (sz << 4)), Math.abs(z - (sz << 4) - 15)));
    }

    /** The distance from c to the section's block range on one axis (0 inside it). */
    private static long clampDist(int c, int s) {
        int lo = s << 4, hi = lo + 15;
        return c < lo ? lo - c : c > hi ? c - hi : 0;
    }

    private static long sq(long v) { return v * v; }

    private static void addAround(Set<Long> out, int x, int y, int z, int r) {
        for (int sx = (x - r) >> 4; sx <= (x + r) >> 4; sx++)
            for (int sy = (y - r) >> 4; sy <= (y + r) >> 4; sy++)
                for (int sz = (z - r) >> 4; sz <= (z + r) >> 4; sz++)
                    out.add(SectionPos.asLong(sx, sy, sz));
    }
}
