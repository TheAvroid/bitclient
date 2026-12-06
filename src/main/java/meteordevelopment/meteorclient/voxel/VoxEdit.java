/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.math.Quadrant;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.entity.player.DoItemUseEvent;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.dispatch.Variant;
import net.minecraft.client.resources.model.cuboid.CuboidRotation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * BitClient DEV: EDIT THE VOXEL MODELS WITH A FEATHER (user 2026-12-05: "can you let me edit my voxel models with a
 * feather. let me right click a voxel to remove it"). Holding a feather, a right-click on one of the 10 cm voxels of
 * the voxel REPEATER / COMPARATOR / LEVER removes that voxel from its source -- bitclient/vox/&lt;name&gt;.vox (tools/
 * vox_assets.py voxdel: only that voxel's bytes leave the file) -- and {@link VoxWatch} rebuilds the model live.
 * Which voxel: the ray from your eye is tested against every voxel's box, as tools/vox_assets.py records them for
 * each model (bitclient/vox/.hit/&lt;model&gt;.json: box, element turn, the voxel it comes from), turned with the block's
 * own blockstate turn (Minecraft's maths); the nearest wins, unless a block stands in front. While a removal is
 * rebuilding, that model takes no more (its boxes are old). Only where bitclient/vox is (the dev machine).
 */
public final class VoxEdit {
    private static final Path DIR = Path.of("C:/voxelbit/bitclient/vox");
    private static final Path TOOL = Path.of("C:/voxelbit/bitclient/tools/vox_assets.py");
    private static final Map<String, Hits> hits = new HashMap<>();
    private static final Map<String, Long> pending = new HashMap<>();   // vox stem -> when removed (its hits are old until rebuilt)
    private static boolean hooked;

    private record Hits(long mtime, String vox, float[][] boxes) {}

    private VoxEdit() {}

    public static void register() {
        if (hooked || !Files.isDirectory(DIR) || !Files.isRegularFile(TOOL)) return;
        hooked = true;
        Thread t = new Thread(() -> {
            try {
                while (MeteorClient.mc == null) Thread.sleep(250);
                MeteorClient.mc.execute(() -> MeteorClient.EVENT_BUS.subscribe(VoxEdit.class));
            } catch (InterruptedException ignored) {}
        }, "BitClient feather");
        t.setDaemon(true);
        t.start();
    }

    /** The voxel model this state draws (as VoxelTorchSwap picks it), or null. */
    private static Variant variant(BlockState s) {
        if (s.is(Blocks.LEVER)) return VoxelLever.variant(s);
        if (s.is(Blocks.COMPARATOR)) return VoxelComparator.variant(s);
        if (s.is(Blocks.STONE_BUTTON)) return VoxelButton.variant(s);
        if (!s.is(Blocks.REPEATER)) return null;
        Variant r = new Variant(Identifier.fromNamespaceAndPath("bitclient", "block/repeater_voxel_" + s.getValue(RepeaterBlock.DELAY)
            + "tick" + (s.getValue(RepeaterBlock.POWERED) ? "_on" : "") + (s.getValue(RepeaterBlock.LOCKED) ? "_locked" : "")));
        return switch (s.getValue(RepeaterBlock.FACING)) {
            case WEST -> r.withYRot(Quadrant.R90);
            case NORTH -> r.withYRot(Quadrant.R180);
            case EAST -> r.withYRot(Quadrant.R270);
            default -> r;
        };
    }

    private static Hits load(String model) {
        Path f = DIR.resolve(".hit").resolve(model + ".json");
        try {
            long mt = Files.getLastModifiedTime(f).toMillis();
            Hits h = hits.get(model);
            if (h != null && h.mtime == mt) return h;
            try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                JsonObject o = JsonParser.parseReader(r).getAsJsonObject();
                JsonArray a = o.getAsJsonArray("boxes");
                float[][] boxes = new float[a.size()][];
                int i = 0;
                for (JsonElement e : a) {
                    JsonArray b = e.getAsJsonArray();
                    float[] v = new float[b.size()];
                    for (int k = 0; k < v.length; k++) v[k] = b.get(k).getAsFloat();
                    boxes[i++] = v;
                }
                h = new Hits(mt, o.get("vox").getAsString(), boxes);
            }
            hits.put(model, h);
            return h;
        } catch (Exception e) {
            return null;
        }
    }

    @EventHandler
    private static void onUse(DoItemUseEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !VoxelTorchSwap.voxel) return;
        if (!mc.player.getMainHandItem().is(Items.FEATHER)) return;
        Vec3 eye = mc.player.getEyePosition(1f), look = mc.player.getViewVector(1f);
        double reach = mc.player.blockInteractionRange();
        Set<BlockPos> blocks = new LinkedHashSet<>();
        for (double t = 0; t <= reach; t += 0.05) blocks.add(BlockPos.containing(eye.add(look.scale(t))));

        double best = Double.MAX_VALUE;
        BlockPos bestPos = null;
        Hits bestHits = null;
        float[] bestBox = null;
        for (BlockPos pos : blocks) {
            Variant v = variant(mc.level.getBlockState(pos));
            if (v == null) continue;
            Hits h = load(v.modelLocation().getPath().substring("block/".length()));
            if (h == null) continue;
            Matrix4f inv = new Matrix4f(v.modelState().asModelState().transformation().getMatrix()).invert();
            // the ray in the model's own space (0..16, before the blockstate turn); t stays in blocks along 'look'
            Vector3f o = new Vector3f((float) (eye.x - pos.getX()), (float) (eye.y - pos.getY()), (float) (eye.z - pos.getZ()));
            inv.transformPosition(o.sub(0.5f, 0.5f, 0.5f)).add(0.5f, 0.5f, 0.5f).mul(16f);
            Vector3f d = inv.transformDirection(new Vector3f((float) look.x, (float) look.y, (float) look.z)).mul(16f);
            for (float[] b : h.boxes) {
                Vector3f oo = new Vector3f(o), dd = new Vector3f(d);
                if (b[9] != 0) {   // a turned element (the lever's handle): the ray turned back about its origin
                    Matrix4fc back = new CuboidRotation.SingleAxisRotation(Direction.Axis.X, -b[9]).transformation();
                    Vector3f org = new Vector3f(b[6], b[7], b[8]);
                    back.transformPosition(oo.sub(org)).add(org);
                    back.transformDirection(dd);
                }
                double t = slab(oo, dd, b);
                if (t >= 0 && t < best) { best = t; bestPos = pos; bestHits = h; bestBox = b; }
            }
        }
        if (bestPos == null) return;
        if (mc.hitResult instanceof BlockHitResult bh && mc.hitResult.getType() == HitResult.Type.BLOCK
            && !bh.getBlockPos().equals(bestPos) && eye.distanceTo(bh.getLocation()) < best - 1e-3) return;   // a block in front

        event.cancel();   // (the feather's click is the edit: no repeater delay change, no lever flip)
        String stem = bestHits.vox;
        Long since = pending.get(stem);
        if (since != null && bestHits.mtime <= since) {
            ChatUtils.info("%s.vox is still rebuilding", stem);
            return;
        }
        int x = Math.round(bestBox[10]), y = Math.round(bestBox[11]), z = Math.round(bestBox[12]);
        pending.put(stem, System.currentTimeMillis());
        Thread th = new Thread(() -> {
            String out;
            int rc;
            try {
                Process p = new ProcessBuilder("py", "-3.13", "-I", TOOL.toString(), "voxdel", stem,
                    String.valueOf(x), String.valueOf(y), String.valueOf(z)).redirectErrorStream(true).start();
                out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
                rc = p.waitFor();
            } catch (Exception ex) {
                out = ex.toString();
                rc = -1;
            }
            final int code = rc;
            final String log = out;
            System.out.println("BitClient feather: " + stem + " " + x + " " + y + " " + z + " -> exit " + rc + "\n" + out);
            mc.execute(() -> {
                if (code != 0) {
                    pending.remove(stem);
                    ChatUtils.error("feather: %s", log.contains("\n") ? log.substring(log.lastIndexOf('\n') + 1) : log);
                } else ChatUtils.info("feather: voxel %d %d %d out of %s.vox -- rebuilding", x, y, z, stem);
            });
        }, "BitClient feather edit");
        th.setDaemon(true);
        th.start();
    }

    /** Ray (o + t d) against box b[0..5]: the entry t, or -1. */
    private static double slab(Vector3f o, Vector3f d, float[] b) {
        double t0 = 0, t1 = Double.MAX_VALUE;
        float[] os = {o.x, o.y, o.z}, ds = {d.x, d.y, d.z};
        for (int a = 0; a < 3; a++) {
            float lo = b[a], hi = b[a + 3];
            if (Math.abs(ds[a]) < 1e-9f) {
                if (os[a] < lo || os[a] > hi) return -1;
                continue;
            }
            double ta = (lo - os[a]) / ds[a], tb = (hi - os[a]) / ds[a];
            if (ta > tb) { double s = ta; ta = tb; tb = s; }
            t0 = Math.max(t0, ta);
            t1 = Math.min(t1, tb);
            if (t0 > t1) return -1;
        }
        return t0;
    }
}
