/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.mojang.blaze3d.platform.NativeImage;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import meteordevelopment.meteorclient.MeteorClient;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.model.FabricBlockStateModel;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.state.level.BlockBreakingRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ResolvableModel;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * BitClient: CRACKS ONE VOXEL DEEP (user 2026-12-05: "when I dig into a block, make the break voxels 1 voxel deep into
 * the block its breaking into"). While a full, opaque block is being broken, its chunk mesh is rebuilt with every crack
 * cell of the current destroy stage (the 10 x 10 voxel cells of textures/block/destroy_stage_N, the same cells
 * {@link VoxelTextures#cracks} draws) CARVED OUT: the 10 cm voxel under that cell on each visible face is removed, and the
 * pit's floor and walls are drawn with the block's own face textures (each wall with the texture of the face it looks
 * like), shaded {@link #PIT_SHADE} and lit by the air outside the face (inside an opaque block Sodium's own light is 0).
 * Carving is in the terrain mesh, so shaders, shadows and fog treat the pits like any other block face. The flat crack
 * overlay is left off the carved blocks; blocks that can't be carved (not a full opaque cube, or a model whose faces aren't
 * whole quads) keep the flat 10 cm cracks. Only while J says voxel ({@link VoxelTorchSwap#voxel}).
 * <p>
 * How it hangs together: {@link #wrap} (from VoxelTorchSwap's model loading plugin) wraps every full opaque block's model
 * in {@link Model}, which draws the carved block at a position in {@link #carving} and the plain model everywhere else.
 * {@link #extractOverlay} runs each frame from the break-overlay extraction: it refreshes {@link #carving} from the
 * level's destroy progress, re-meshes the sections whose carving changed, and fills the frame's flat crack list without
 * the carved blocks.
 */
public final class VoxelCarve {
    static final int N = 10;                    // voxels a block side (10 cm)
    static final int PIT_SHADE = 0xFFB8B8B8;    // the pit floor and walls, darker than the face (~72%)
    static final float EPS = 1e-3f;

    /** Block pos (asLong) -> destroy stage 0..9, of the carved blocks. Replaced whole, never changed: the meshing threads read it. */
    private static volatile Long2IntOpenHashMap carving = new Long2IntOpenHashMap();
    /** [stage][row * 10 + col]: the crack cells of each destroy stage; null until read (and after a resource reload). */
    private static volatile boolean[][] masks;
    private static volatile boolean masksFailed;   // (unreadable: flat cracks until the next reload, no retry each frame)
    /** Set once a {@link Model} is baked: until the models are wrapped there is nothing that could carve. */
    private static volatile boolean wrapped;
    /** Whether a state's model can be carved (6 whole faces, nothing else), per model set. */
    private static final Map<BlockState, Boolean> carvable = new ConcurrentHashMap<>();
    private static Object carvableFor;

    private VoxelCarve() {}

    // ---------------------------------------------------------------- the model wrap

    /** VoxelTorchSwap's modifyBlockModelOnLoad: full opaque cubes get the carving wrapper, everything else is returned as is. */
    public static BlockStateModel.UnbakedRoot wrap(BlockStateModel.UnbakedRoot root, BlockState state) {
        return candidate(state) ? new Root(root) : root;
    }

    static boolean candidate(BlockState s) {
        try {
            return s.getRenderShape() == RenderShape.MODEL && s.canOcclude()
                && Block.isShapeFullBlock(s.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
        } catch (Throwable t) {
            return false;
        }
    }

    record Root(BlockStateModel.UnbakedRoot inner) implements BlockStateModel.UnbakedRoot {
        @Override
        public BlockStateModel bake(BlockState state, ModelBaker baker) {
            wrapped = true;
            masks = null;   // (a reload: the crack textures may have changed too)
            masksFailed = false;
            return new Model(inner.bake(state, baker));
        }

        @Override
        public Object visualEqualityGroup(BlockState state) {
            return inner.visualEqualityGroup(state);
        }

        @Override
        public void resolveDependencies(ResolvableModel.Resolver resolver) {
            inner.resolveDependencies(resolver);
        }
    }

    record Model(BlockStateModel inner) implements BlockStateModel, FabricBlockStateModel {
        private FabricBlockStateModel fab() { return (FabricBlockStateModel) inner; }

        @Override public void collectParts(RandomSource random, List<BlockStateModelPart> parts) { inner.collectParts(random, parts); }
        @Override public Material.Baked particleMaterial() { return inner.particleMaterial(); }
        @Override public int materialFlags() { return inner.materialFlags(); }

        @Override
        public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                              Predicate<Direction> cullTest) {
            int stage = stageAt(pos);
            if (stage >= 0) {
                try {
                    if (emitCarved(inner, emitter, level, pos, random, cullTest, stage)) return;
                } catch (Throwable t) {   // (a meshing thread: never let it take the game down -- the plain block instead)
                    MeteorClient.LOG.warn("BitClient: voxel cracks at {} ({})", pos, t.toString());
                }
                random.setSeed(state.getSeed(pos));   // (the try drew a variant: the plain model must draw the same one)
            }
            fab().emitQuads(emitter, level, pos, state, random, cullTest);
        }

        @Override
        public Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
            return stageAt(pos) >= 0 ? null : fab().createGeometryKey(level, pos, state, random);   // (carved: never cached)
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

    static int stageAt(BlockPos pos) {
        if (!VoxelTorchSwap.voxel) return -1;
        Long2IntOpenHashMap m = carving;
        return m.isEmpty() ? -1 : m.getOrDefault(pos.asLong(), -1);
    }

    // ---------------------------------------------------------------- the carved mesh

    /** The model's quads by face (index = Direction.get3DDataValue), or null when it isn't 6 whole faces and nothing else. */
    @SuppressWarnings("unchecked")
    static List<BakedQuad>[] faces(BlockStateModel model, RandomSource random) {
        List<BlockStateModelPart> parts = new ArrayList<>();
        model.collectParts(random, parts);
        List<BakedQuad>[] by = new List[6];
        for (int i = 0; i < 6; i++) by[i] = new ArrayList<>();
        for (BlockStateModelPart part : parts)
            for (int i = 0; i <= 6; i++)
                for (BakedQuad q : part.getQuads(i < 6 ? Direction.from3DDataValue(i) : null)) {
                    if (!wholeFace(q)) return null;
                    by[q.direction().get3DDataValue()].add(q);
                }
        for (List<BakedQuad> l : by) if (l.isEmpty()) return null;
        return by;
    }

    /** A quad covering its whole block face: on the face's plane, corners at 0 / 1 on the two other axes. */
    static boolean wholeFace(BakedQuad q) {
        Direction d = q.direction();
        int a = d.getAxis().ordinal();
        float plane = d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0;
        boolean[] lo = new boolean[3], hi = new boolean[3];
        for (int i = 0; i < 4; i++) {
            var p = q.position(i);
            float[] c = {p.x(), p.y(), p.z()};
            for (int k = 0; k < 3; k++) {
                if (k == a) { if (Math.abs(c[k] - plane) > EPS) return false; continue; }
                if (Math.abs(c[k]) <= EPS) lo[k] = true;
                else if (Math.abs(c[k] - 1) <= EPS) hi[k] = true;
                else return false;
            }
        }
        for (int k = 0; k < 3; k++) if (k != a && !(lo[k] && hi[k])) return false;
        return true;
    }

    /** The outer voxel (x, y, z) under crack cell (col, row) of face d -- the cell layout of vanilla's face uv. */
    static int[] voxelUnder(Direction d, int c, int r) {
        int m = N - 1;
        return switch (d) {
            case UP -> new int[] {c, m, r};
            case DOWN -> new int[] {c, 0, m - r};
            case NORTH -> new int[] {m - c, m - r, 0};
            case SOUTH -> new int[] {c, m - r, m};
            case WEST -> new int[] {0, m - r, c};
            case EAST -> new int[] {m, m - r, m - c};
        };
    }

    static int idx(int x, int y, int z) { return x + N * (y + N * z); }

    static int maxLight(int a, int b) {
        return LightCoordsUtil.pack(Math.max(LightCoordsUtil.block(a), LightCoordsUtil.block(b)),
            Math.max(LightCoordsUtil.sky(a), LightCoordsUtil.sky(b)));
    }

    /** Emits the block with this stage's crack cells carved 1 voxel deep. false = nothing emitted (draw it plainly). */
    static boolean emitCarved(BlockStateModel model, QuadEmitter e, BlockAndTintGetter level, BlockPos pos, RandomSource random,
                              Predicate<Direction> cullTest, int stage) {
        boolean[][] mk = masks;
        if (mk == null || stage >= mk.length) return false;
        boolean[] mask = mk[stage];
        List<BakedQuad>[] faces = faces(model, random);
        if (faces == null) return false;

        Direction[] dirs = Direction.values();
        boolean[] open = new boolean[6];
        int[] outside = new int[6];
        boolean anyOpen = false;
        for (Direction d : dirs) {
            int i = d.get3DDataValue();
            open[i] = !cullTest.test(d);
            if (!open[i]) continue;
            anyOpen = true;
            BlockPos p = pos.relative(d);
            outside[i] = LightCoordsUtil.pack(level.getBrightness(LightLayer.BLOCK, p), level.getBrightness(LightLayer.SKY, p));
        }
        if (!anyOpen) return false;

        // the carved voxels: the outer layer under each crack cell of each visible face -- never on the border of a hidden
        // side (that side's neighbour hides its own face against ours, so a notch there would be a hole into the world)
        boolean[] carved = new boolean[N * N * N];
        int[] light = new int[N * N * N];
        boolean any = false;
        for (Direction d : dirs) {
            int di = d.get3DDataValue();
            if (!open[di]) continue;
            for (int r = 0; r < N; r++)
                for (int c = 0; c < N; c++) {
                    if (!mask[r * N + c]) continue;
                    int[] v = voxelUnder(d, c, r);
                    boolean ok = true;
                    for (Direction o : dirs) {
                        if (o == d || open[o.get3DDataValue()]) continue;
                        int a = o.getAxis().ordinal();
                        if (v[a] == (o.getAxisDirection() == Direction.AxisDirection.POSITIVE ? N - 1 : 0)) { ok = false; break; }
                    }
                    if (!ok) continue;
                    int k = idx(v[0], v[1], v[2]);
                    light[k] = carved[k] ? maxLight(light[k], outside[di]) : outside[di];
                    carved[k] = true;
                    any = true;
                }
        }
        if (!any) return false;

        // every face of a solid voxel that has air beside it: the block's surface (open sides) and the pits' floors + walls
        int[] v = new int[3];
        for (Direction d : dirs) {
            int di = d.get3DDataValue(), a = d.getAxis().ordinal(), s = d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : -1;
            int pa = a == 0 ? 1 : 0, qa = a == 2 ? 1 : 2;   // the two other axes: x -> (y, z), y -> (x, z), z -> (x, y)
            for (int layer = 0; layer < N; layer++) {
                boolean[] surf = new boolean[N * N], pit = new boolean[N * N];
                int[] pitLight = new int[N * N];
                boolean anySurf = false, anyPit = false;
                for (int p = 0; p < N; p++)
                    for (int q = 0; q < N; q++) {
                        v[a] = layer; v[pa] = p; v[qa] = q;
                        if (carved[idx(v[0], v[1], v[2])]) continue;
                        int n = layer + s;
                        if (n < 0 || n >= N) {
                            if (open[di]) { surf[p * N + q] = true; anySurf = true; }
                            continue;
                        }
                        v[a] = n;
                        int k = idx(v[0], v[1], v[2]);
                        if (carved[k]) { pit[p * N + q] = true; pitLight[p * N + q] = light[k]; anyPit = true; }
                    }
                float plane = (s > 0 ? layer + 1 : layer) / (float) N;
                if (anySurf) greedy(surf, null, (p0, q0, p1, q1, lt) -> rect(e, faces[di], d, a, pa, qa, plane, p0, q0, p1, q1, true, 0));
                if (anyPit) greedy(pit, pitLight, (p0, q0, p1, q1, lt) -> rect(e, faces[di], d, a, pa, qa, plane, p0, q0, p1, q1, false, lt));
            }
        }
        return true;
    }

    interface RectSink { void rect(int p0, int q0, int p1, int q1, int light); }

    /** Greedy merge of a 10 x 10 cell grid into rectangles (cells of one rectangle share their light, when given). */
    static void greedy(boolean[] cells, int[] lights, RectSink sink) {
        boolean[] used = new boolean[N * N];
        for (int p = 0; p < N; p++)
            for (int q = 0; q < N; q++) {
                int i = p * N + q;
                if (!cells[i] || used[i]) continue;
                int lt = lights == null ? 0 : lights[i];
                int q1 = q + 1;
                while (q1 < N && cells[p * N + q1] && !used[p * N + q1] && (lights == null || lights[p * N + q1] == lt)) q1++;
                int p1 = p + 1;
                grow:
                while (p1 < N) {
                    for (int qq = q; qq < q1; qq++) {
                        int j = p1 * N + qq;
                        if (!cells[j] || used[j] || lights != null && lights[j] != lt) break grow;
                    }
                    p1++;
                }
                for (int pp = p; pp < p1; pp++) for (int qq = q; qq < q1; qq++) used[pp * N + qq] = true;
                sink.rect(p, q, p1, q1, lt);
            }
    }

    /** One rectangle [p0, p1) x [q0, q1) (voxels) on the plane at 'plane' facing d, once per source quad of face d (a grass
     *  block's side is two: the dirt and the tinted overlay), its uv taken from that quad's own mapping of the face. */
    static void rect(QuadEmitter e, List<BakedQuad> src, Direction d, int a, int pa, int qa, float plane,
                     int p0, int q0, int p1, int q1, boolean surface, int light) {
        float[] sp = new float[4], sq = new float[4], su = new float[4], sv = new float[4];
        float[] xyz = new float[3];
        for (BakedQuad bq : src) {
            e.fromBakedQuad(bq);
            for (int i = 0; i < 4; i++) {
                sp[i] = e.posByIndex(i, pa); sq[i] = e.posByIndex(i, qa);
                su[i] = e.u(i); sv[i] = e.v(i);
            }
            // u, v = A + B p + C q, from three of the corners
            float det = (sp[1] - sp[0]) * (sq[2] - sq[0]) - (sp[2] - sp[0]) * (sq[1] - sq[0]);
            if (Math.abs(det) < 1e-6f) continue;
            float bu = ((su[1] - su[0]) * (sq[2] - sq[0]) - (su[2] - su[0]) * (sq[1] - sq[0])) / det;
            float cu = ((sp[1] - sp[0]) * (su[2] - su[0]) - (sp[2] - sp[0]) * (su[1] - su[0])) / det;
            float bv = ((sv[1] - sv[0]) * (sq[2] - sq[0]) - (sv[2] - sv[0]) * (sq[1] - sq[0])) / det;
            float cv = ((sp[1] - sp[0]) * (sv[2] - sv[0]) - (sp[2] - sp[0]) * (sv[1] - sv[0])) / det;
            float au = su[0] - bu * sp[0] - cu * sq[0], av = sv[0] - bv * sp[0] - cv * sq[0];
            for (int i = 0; i < 4; i++) {   // each corner keeps its side of the face: the winding stays the quad's
                float np = (sp[i] < 0.5f ? p0 : p1) / (float) N, nq = (sq[i] < 0.5f ? q0 : q1) / (float) N;
                xyz[a] = plane; xyz[pa] = np; xyz[qa] = nq;
                e.pos(i, xyz[0], xyz[1], xyz[2]);
                e.uv(i, au + bu * np + cu * nq, av + bv * np + cv * nq);
            }
            e.nominalFace(d);
            if (surface) {
                e.cullFace(d);
            } else {
                e.cullFace(null);
                e.ambientOcclusion(TriState.FALSE);
                e.multiplyColor(PIT_SHADE);
                for (int i = 0; i < 4; i++) e.lightmap(i, light);
            }
            e.emit();
        }
    }

    // ---------------------------------------------------------------- which blocks, which cells

    /**
     * Each frame, from the break-overlay extraction (LevelExtractorMixin -> NoRender.noBlockBreakOverlay): the blocks being
     * broken within 32 blocks (vanilla's reach for the overlay) are read; the carvable ones go to {@link #carving} (their
     * sections re-meshed when that changes), the rest into the frame's flat crack list as vanilla would put them. true =
     * done, vanilla's extraction is skipped; false (J off, or anything failed) = vanilla's runs.
     */
    public static boolean extractOverlay() {
        try {
            Minecraft mc = Minecraft.getInstance();
            ClientLevel level = mc.level;
            boolean on = VoxelTorchSwap.voxel && wrapped && level != null;
            if (on && masks == null && !masksFailed) {
                masks = loadMasks(mc);
                masksFailed = masks == null;
            }
            if (!on || masks == null) {
                if (!carving.isEmpty()) publish(mc, new Long2IntOpenHashMap());
                return false;
            }
            Object set = mc.getModelManager().getBlockStateModelSet();
            if (set != carvableFor) { carvable.clear(); carvableFor = set; }

            LevelRenderState rs = mc.gameRenderer.gameRenderState().levelRenderState;
            rs.blockBreakingRenderStates.clear();
            Long2IntOpenHashMap now = new Long2IntOpenHashMap();
            Long2ObjectMap<SortedSet<BlockDestructionProgress>> progress = level.destructionProgress();
            if (progress.isEmpty() && carving.isEmpty()) return true;   // (nothing breaking: the common frame)
            if (!progress.isEmpty()) {
                Vec3 cam = mc.gameRenderer.mainCamera().position();
                for (Long2ObjectMap.Entry<SortedSet<BlockDestructionProgress>> entry : progress.long2ObjectEntrySet()) {
                    BlockPos p = BlockPos.of(entry.getLongKey());
                    if (p.distToCenterSqr(cam.x(), cam.y(), cam.z()) > 1024.0) continue;
                    SortedSet<BlockDestructionProgress> ps = entry.getValue();
                    if (ps == null || ps.isEmpty()) continue;
                    int stage = ps.last().getProgress();
                    BlockState st = level.getBlockState(p);
                    if (canCarve(mc, st)) now.put(entry.getLongKey(), stage);
                    else rs.blockBreakingRenderStates.add(new BlockBreakingRenderState(p, st, stage));
                }
            }
            publish(mc, now);
            return true;
        } catch (Throwable t) {
            MeteorClient.LOG.warn("BitClient: voxel cracks ({}), flat cracks this frame", t.toString());
            return false;
        }
    }

    static boolean canCarve(Minecraft mc, BlockState st) {
        if (!candidate(st)) return false;
        return carvable.computeIfAbsent(st, s -> {
            BlockStateModel m = mc.getModelManager().getBlockStateModelSet().get(s);
            return m instanceof Model w && faces(w.inner(), RandomSource.create(42)) != null;
        });
    }

    /** The new carving goes live; every block whose stage changed (or that started / stopped) has its section re-meshed. */
    static void publish(Minecraft mc, Long2IntOpenHashMap now) {
        Long2IntOpenHashMap old = carving;
        if (now.equals(old)) return;
        carving = now;
        if (mc.levelExtractor == null) return;
        for (Long2IntMap.Entry en : old.long2IntEntrySet())
            if (now.getOrDefault(en.getLongKey(), -1) != en.getIntValue()) dirty(mc, en.getLongKey());
        for (Long2IntMap.Entry en : now.long2IntEntrySet())
            if (!old.containsKey(en.getLongKey())) dirty(mc, en.getLongKey());
    }

    static void dirty(Minecraft mc, long key) {
        BlockPos p = BlockPos.of(key);
        mc.levelExtractor.setSectionDirty(p.getX() >> 4, p.getY() >> 4, p.getZ() >> 4);
    }

    /** destroy_stage_0..9 of the winning pack as 10 x 10 cells: a cell is a crack where more than half of it is covered. */
    static boolean[][] loadMasks(Minecraft mc) {
        boolean[][] m = new boolean[10][N * N];
        for (int s = 0; s < 10; s++) {
            Identifier id = Identifier.withDefaultNamespace("textures/block/destroy_stage_" + s + ".png");
            try (InputStream in = mc.getResourceManager().open(id); NativeImage img = NativeImage.read(in)) {
                int w = img.getWidth(), h = Math.min(img.getHeight(), w);   // (an animated strip: its first frame)
                for (int r = 0; r < N; r++)
                    for (int c = 0; c < N; c++) {
                        int x0 = c * w / N, x1 = Math.max(x0 + 1, (c + 1) * w / N);
                        int y0 = r * h / N, y1 = Math.max(y0 + 1, (r + 1) * h / N);
                        double cover = 0;
                        for (int y = y0; y < y1; y++)
                            for (int x = x0; x < x1; x++) cover += ARGB.alpha(img.getPixel(x, y)) / 255.0;
                        m[s][r * N + c] = cover / ((x1 - x0) * (y1 - y0)) > 0.5;
                    }
            } catch (Exception ex) {
                MeteorClient.LOG.warn("BitClient: voxel cracks could not read {} ({})", id, ex.toString());
                return null;
            }
        }
        return m;
    }

    /** Dev (LiveCall): reload the resources so the models are re-baked with the carving wrapper (after a live swap). */
    public static void reloadLive() {
        Minecraft.getInstance().reloadResourcePacks();
    }
}
