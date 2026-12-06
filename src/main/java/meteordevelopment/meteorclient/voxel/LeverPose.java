/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.BlockUpdateEvent;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.SingleVariant;
import net.minecraft.client.renderer.block.dispatch.Variant;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ResolvableModel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * BitClient: the voxel LEVER SWINGS (user 2026-12-05: "make the lever on and off animation smooth instead of instant";
 * then "the voxels on the handle seem to change when its being animated ... investigate this and fix it"). The first
 * try drew the moving handle itself, lit by guess -- its voxels changed shade against the meshed ones. Now every frame
 * of the swing IS a meshed model: tools/vox_assets.py lever bakes the whole lever at every {@link #STEP} degrees,
 * bitclient:block/lever_voxel_a&lt;angle&gt; (-45 .. 45; the ends are the still models' own angles), each baked here with
 * the state's own turn; while a lever swings, {@link VoxelTorchSwap}'s model draws the pose of this moment and the
 * lever's chunk is meshed again each frame (an "important" rebuild: the next frame). Same mesher, same light, same
 * shade as the still lever -- and as any shader pack draws it.
 */
public final class LeverPose {
    static final long MS = 220;
    static final int STEP = 5, MIN = -45, MAX = 45, N = (MAX - MIN) / STEP + 1;
    private static final Map<BlockState, BlockStateModel[]> POSES = new ConcurrentHashMap<>();
    private static final Map<BlockPos, Swing> swings = new ConcurrentHashMap<>();
    private static volatile boolean hooked;

    private record Swing(long start, float from, float to) {
        float t() { return Math.min(1f, (System.nanoTime() - start) / 1e6f / MS); }
        float angle() { float t = t(); return from + (to - from) * (t * t * (3 - 2 * t)); }
    }

    private LeverPose() {}

    static boolean isLever(Variant v) {
        return v.modelLocation().getNamespace().equals("bitclient") && v.modelLocation().getPath().startsWith("block/lever_voxel");
    }

    private static Identifier pose(int i) {
        return Identifier.fromNamespaceAndPath("bitclient", "block/lever_voxel_a" + (MIN + i * STEP));
    }

    static void resolve(Variant v, ResolvableModel.Resolver resolver) {
        if (!isLever(v)) return;
        for (int i = 0; i < N; i++) v.withModel(pose(i)).resolveDependencies(resolver);
    }

    static void bake(BlockState state, Variant v, ModelBaker baker) {
        if (!isLever(v)) return;
        BlockStateModel[] m = new BlockStateModel[N];
        for (int i = 0; i < N; i++) m[i] = new SingleVariant.Unbaked(v.withModel(pose(i))).bake(baker);
        POSES.put(state, m);
        ensure();
    }

    /** The lever's pose this moment while it swings, else null (the still model). */
    static BlockStateModel model(BlockState state, BlockPos pos) {
        if (swings.isEmpty() || !state.is(Blocks.LEVER)) return null;
        Swing s = swings.get(pos);
        BlockStateModel[] m = POSES.get(state);
        if (s == null || m == null) return null;
        int i = Math.round((s.angle() - MIN) / STEP);
        return m[Math.max(0, Math.min(N - 1, i))];
    }

    private static void ensure() {
        if (hooked) return;
        hooked = true;
        Thread t = new Thread(() -> {
            try {
                while (MeteorClient.mc == null) Thread.sleep(250);
                MeteorClient.mc.execute(() -> MeteorClient.EVENT_BUS.subscribe(LeverPose.class));
            } catch (InterruptedException ignored) {}
        }, "BitClient lever swing");
        t.setDaemon(true);
        t.start();
    }

    /** vanilla's (and ours): POWERED draws "lever" (-45), unpowered "lever_on" (+45). */
    private static float angle(BlockState s) {
        return s.getValue(LeverBlock.POWERED) ? MIN : MAX;
    }

    @EventHandler
    private static void onBlock(BlockUpdateEvent e) {
        if (!VoxelTorchSwap.voxel || e.newState == null || e.oldState == null) return;
        if (!e.newState.is(Blocks.LEVER) || !e.oldState.is(Blocks.LEVER)) return;
        if (e.newState.getValue(LeverBlock.POWERED) == e.oldState.getValue(LeverBlock.POWERED)) return;
        if (e.newState.getValue(LeverBlock.FACE) != e.oldState.getValue(LeverBlock.FACE)
            || e.newState.getValue(LeverBlock.FACING) != e.oldState.getValue(LeverBlock.FACING)) return;
        BlockPos pos = e.pos.immutable();
        Swing was = swings.get(pos);
        float from = was != null ? was.angle() : angle(e.oldState);   // flipped mid-swing: from where it is
        swings.put(pos, new Swing(System.nanoTime(), from, angle(e.newState)));
    }

    /** Each frame: the swinging levers' chunks meshed again (the last time at the end pose = the still model's). */
    @EventHandler
    private static void onRender(Render3DEvent event) {
        if (swings.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.levelExtractor == null) { swings.clear(); return; }
        for (var it = swings.entrySet().iterator(); it.hasNext(); ) {
            var en = it.next();
            mc.levelExtractor.blockChanged(en.getKey(), 8);   // (8 = important: rebuilt for the next frame)
            if (en.getValue().t() >= 1f) it.remove();
        }
    }
}
