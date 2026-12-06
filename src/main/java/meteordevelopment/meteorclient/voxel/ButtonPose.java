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
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * BitClient: the voxel STONE BUTTON PRESSES SMOOTHLY (user 2026-12-05: "make the button have the smooth animation
 * mechanics"). As {@link LeverPose} / {@link RepeaterPose}: tools/vox_assets.py stone_button bakes the button at 9
 * depths, bitclient:block/stone_button_voxel_p0 (out = the still model) .. p8 (in = _pressed), each baked here with the
 * state's own turn; when it is pressed or let go, its chunk is meshed each frame with the depth of that moment --
 * {@link #IN_MS} going in, {@link #OUT_MS} coming back (eased). Meshed: lit and shaded as the still button.
 */
public final class ButtonPose {
    static final float IN_MS = 60, OUT_MS = 120;
    static final int N = 9;
    private static final Map<BlockState, BlockStateModel[]> POSES = new ConcurrentHashMap<>();
    private static final Map<BlockPos, Press> presses = new ConcurrentHashMap<>();
    private static volatile boolean hooked;

    private record Press(long start, float from, float to, float ms) {
        float t() { return Math.min(1f, (System.nanoTime() - start) / 1e6f / ms); }
        float at() { float t = t(); return from + (to - from) * (t * t * (3 - 2 * t)); }
    }

    private ButtonPose() {}

    static boolean isButton(Variant v) {
        return v.modelLocation().getNamespace().equals("bitclient") && v.modelLocation().getPath().startsWith("block/stone_button_voxel");
    }

    private static Identifier pose(int k) {
        return Identifier.fromNamespaceAndPath("bitclient", "block/stone_button_voxel_p" + k);
    }

    static void resolve(Variant v, ResolvableModel.Resolver resolver) {
        if (!isButton(v)) return;
        for (int k = 0; k < N; k++) v.withModel(pose(k)).resolveDependencies(resolver);
    }

    static void bake(BlockState state, Variant v, ModelBaker baker) {
        if (!isButton(v)) return;
        BlockStateModel[] m = new BlockStateModel[N];
        for (int k = 0; k < N; k++) m[k] = new SingleVariant.Unbaked(v.withModel(pose(k))).bake(baker);
        POSES.put(state, m);
        ensure();
    }

    /** The button's depth this moment while it moves, else null (the still model). */
    static BlockStateModel model(BlockState state, BlockPos pos) {
        if (presses.isEmpty() || !state.is(Blocks.STONE_BUTTON)) return null;
        Press p = presses.get(pos);
        BlockStateModel[] m = POSES.get(state);
        if (p == null || m == null) return null;
        return m[Math.max(0, Math.min(N - 1, Math.round(p.at() * (N - 1))))];
    }

    private static void ensure() {
        if (hooked) return;
        hooked = true;
        Thread t = new Thread(() -> {
            try {
                while (MeteorClient.mc == null) Thread.sleep(250);
                MeteorClient.mc.execute(() -> MeteorClient.EVENT_BUS.subscribe(ButtonPose.class));
            } catch (InterruptedException ignored) {}
        }, "BitClient button press");
        t.setDaemon(true);
        t.start();
    }

    @EventHandler
    private static void onBlock(BlockUpdateEvent e) {
        if (!VoxelTorchSwap.voxel || e.newState == null || e.oldState == null) return;
        if (!e.newState.is(Blocks.STONE_BUTTON) || !e.oldState.is(Blocks.STONE_BUTTON)) return;
        boolean was = e.oldState.getValue(ButtonBlock.POWERED), now = e.newState.getValue(ButtonBlock.POWERED);
        if (was == now || e.newState.getValue(ButtonBlock.FACE) != e.oldState.getValue(ButtonBlock.FACE)
            || e.newState.getValue(ButtonBlock.FACING) != e.oldState.getValue(ButtonBlock.FACING)) return;
        BlockPos pos = e.pos.immutable();
        Press cur = presses.get(pos);
        float from = cur != null ? cur.at() : (was ? 1f : 0f), to = now ? 1f : 0f;   // 0 = out, 1 = in
        presses.put(pos, new Press(System.nanoTime(), from, to, Math.max(20f, Math.abs(to - from) * (now ? IN_MS : OUT_MS))));
    }

    /** Each frame: the moving buttons' chunks meshed again (the last time at the end depth = the still model's). */
    @EventHandler
    private static void onRender(Render3DEvent event) {
        if (presses.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.levelExtractor == null) { presses.clear(); return; }
        for (var it = presses.entrySet().iterator(); it.hasNext(); ) {
            var en = it.next();
            mc.levelExtractor.blockChanged(en.getKey(), 8);
            if (en.getValue().t() >= 1f) it.remove();
        }
    }
}
