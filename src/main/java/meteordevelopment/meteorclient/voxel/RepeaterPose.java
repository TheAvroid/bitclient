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
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * BitClient: the voxel REPEATER'S DELAY TORCH SLIDES (user 2026-12-05: "make the repeater animations smoother rather
 * then instant when the torch goes back"). As {@link LeverPose}: tools/vox_assets.py repeater bakes the repeater with
 * its delay torch every 0.2 voxel from delay 1 to 4 -- bitclient:block/repeater_voxel_p0 .. p15[_on] (p0 / p5 / p10 /
 * p15 are delays 1..4 exactly) -- each baked here with the state's own turn; when the delay changes (unlocked), the
 * repeater's chunk is meshed each frame with the pose of that moment, {@link #MS_PER_VOXEL} ms a voxel of travel
 * (eased). Meshed, so lit and shaded as the still repeater.
 */
public final class RepeaterPose {
    static final float MS_PER_VOXEL = 70, MIN_MS = 120;
    static final int PER_VOXEL = 5, N = 3 * PER_VOXEL + 1;
    private static final Map<BlockState, BlockStateModel[]> POSES = new ConcurrentHashMap<>();
    private static final Map<BlockPos, Slide> slides = new ConcurrentHashMap<>();
    private static volatile boolean hooked;

    private record Slide(long start, float from, float to, float ms) {
        float t() { return Math.min(1f, (System.nanoTime() - start) / 1e6f / ms); }
        float at() { float t = t(); return from + (to - from) * (t * t * (3 - 2 * t)); }
    }

    private RepeaterPose() {}

    static boolean isRepeater(Variant v) {
        return v.modelLocation().getNamespace().equals("bitclient") && v.modelLocation().getPath().startsWith("block/repeater_voxel_");
    }

    private static Identifier pose(int k, boolean on) {
        return Identifier.fromNamespaceAndPath("bitclient", "block/repeater_voxel_p" + k + (on ? "_on" : ""));
    }

    static void resolve(Variant v, ResolvableModel.Resolver resolver) {
        if (!isRepeater(v) || v.modelLocation().getPath().endsWith("_locked")) return;
        boolean on = v.modelLocation().getPath().endsWith("_on");
        for (int k = 0; k < N; k++) v.withModel(pose(k, on)).resolveDependencies(resolver);
    }

    static void bake(BlockState state, Variant v, ModelBaker baker) {
        if (!isRepeater(v) || state.getValue(RepeaterBlock.LOCKED)) return;
        boolean on = state.getValue(RepeaterBlock.POWERED);
        BlockStateModel[] m = new BlockStateModel[N];
        for (int k = 0; k < N; k++) m[k] = new SingleVariant.Unbaked(v.withModel(pose(k, on))).bake(baker);
        POSES.put(state, m);
        ensure();
    }

    /** The repeater's pose this moment while its delay torch slides, else null (the still model). */
    static BlockStateModel model(BlockState state, BlockPos pos) {
        if (slides.isEmpty() || !state.is(Blocks.REPEATER)) return null;
        Slide s = slides.get(pos);
        BlockStateModel[] m = POSES.get(state);
        if (s == null || m == null) return null;
        int k = Math.round(s.at() * PER_VOXEL);
        return m[Math.max(0, Math.min(N - 1, k))];
    }

    private static void ensure() {
        if (hooked) return;
        hooked = true;
        Thread t = new Thread(() -> {
            try {
                while (MeteorClient.mc == null) Thread.sleep(250);
                MeteorClient.mc.execute(() -> MeteorClient.EVENT_BUS.subscribe(RepeaterPose.class));
            } catch (InterruptedException ignored) {}
        }, "BitClient repeater slide");
        t.setDaemon(true);
        t.start();
    }

    @EventHandler
    private static void onBlock(BlockUpdateEvent e) {
        if (!VoxelTorchSwap.voxel || e.newState == null || e.oldState == null) return;
        if (!e.newState.is(Blocks.REPEATER) || !e.oldState.is(Blocks.REPEATER)) return;
        if (e.newState.getValue(RepeaterBlock.LOCKED) || e.oldState.getValue(RepeaterBlock.LOCKED)) return;
        if (e.newState.getValue(RepeaterBlock.FACING) != e.oldState.getValue(RepeaterBlock.FACING)) return;
        int d0 = e.oldState.getValue(RepeaterBlock.DELAY), d1 = e.newState.getValue(RepeaterBlock.DELAY);
        BlockPos pos = e.pos.immutable();
        Slide was = slides.get(pos);
        if (d0 == d1) return;   // (powered on / off only: a running slide carries on, in the new state's colours)
        float from = was != null ? was.at() : d0 - 1, to = d1 - 1;
        slides.put(pos, new Slide(System.nanoTime(), from, to, Math.max(MIN_MS, Math.abs(to - from) * MS_PER_VOXEL)));
    }

    /** Each frame: the sliding repeaters' chunks meshed again (the last time at the end pose = the still model's). */
    @EventHandler
    private static void onRender(Render3DEvent event) {
        if (slides.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.levelExtractor == null) { slides.clear(); return; }
        for (var it = slides.entrySet().iterator(); it.hasNext(); ) {
            var en = it.next();
            mc.levelExtractor.blockChanged(en.getKey(), 8);
            if (en.getValue().t() >= 1f) it.remove();
        }
    }
}
