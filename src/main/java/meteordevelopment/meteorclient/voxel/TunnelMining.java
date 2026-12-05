/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.utils.BetterBlockPos;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import meteordevelopment.meteorclient.MeteorClient;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * MINING TUNNELS (user 2026-12-04: "when you mine ore, can you avoid open areas, just tunnel"). While /mine runs, every
 * path Baritone plans prices standing in OPEN AIR UNDERGROUND -- a cave, a big room, a ravine floor under rock -- at
 * {@link #COST} times a normal step (through Baritone's own per-block multipliers, the ones its mob avoidance uses). A
 * step of tunnel through stone (break two blocks + walk) costs about 5 walking steps, so digging its own 1x2 tunnel is
 * cheaper and the bot tunnels instead of walking the caves. Crossing a cave is still allowed when going round is far
 * longer; an ore that sits in a cave wall is reached from the rock side where it can be.
 * <p>
 * "Open" = air at the feet and head, rock somewhere above (under the surface), and either 7+ of the 16 blocks round the
 * feet and head are air (a 1x2 tunnel has 4) or there are 4+ blocks of air upward (a tunnel is 2 high). The few blocks
 * right round where the path starts are left alone, so it can leave the cave it is standing in.
 */
public final class TunnelMining {
    /** How much more a step in an open underground space costs while mining. */
    public static final double COST = 8.0;
    private static final int R = 40;    // blocks round the path start, sideways
    private static final int H = 16;    // and up / down
    private static final int KEEP = 3;  // left alone round the start

    private TunnelMining() {}

    // ---- STRAIGHT TUNNELS (user 2026-12-04: "when the bot is tunneling for ore, can you make the paths vertical and
    // horizontal, vs diagonal or staggered"): while /mine runs, a move that starts UNDERGROUND (rock over the head) may
    // only go straight along x or z on the level, or straight up / down -- no diagonal steps, no stair steps up or down
    // (AStarPathFinderMixin rules the rest out at Baritone's "impossible" cost). Up is a pillar (jump + place), down a
    // dug hole. With no blocks to pillar with, stepping up stays allowed (straight ones only) so ore above is still got.
    // On the surface nothing changes.
    private static volatile boolean straight, canPillar, hookSeen;
    private static final java.lang.invoke.VarHandle RX, RY, RZ, RCOST;
    static {
        java.lang.invoke.VarHandle x = null, y = null, z = null, c = null;
        try {
            var l = java.lang.invoke.MethodHandles.lookup();
            Class<?> k = baritone.utils.pathing.MutableMoveResult.class;
            x = l.findVarHandle(k, "a", int.class);
            y = l.findVarHandle(k, "b", int.class);
            z = l.findVarHandle(k, "c", int.class);
            c = l.findVarHandle(k, "a", double.class);
        } catch (Throwable t) {
            MeteorClient.LOG.warn("BitClient: straight tunnels off -- Baritone's move result not found", t);
        }
        RX = x; RY = y; RZ = z; RCOST = c;
    }
    private static final ThreadLocal<Object[]> LAST_CHUNK = ThreadLocal.withInitial(() -> new Object[]{Integer.MIN_VALUE, Integer.MIN_VALUE, null});

    /** Every client tick (MeteorClient): is /mine running, and are there blocks to pillar up with. */
    public static void tick() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null) { straight = false; return; }
            // (not while felling trees -- user 12-04 "get the whole tree": leaves and logs overhead are not rock, and the
            // rule kept the bot from stepping round and up through a tree)
            straight = BaritoneAPI.getProvider().getPrimaryBaritone().getMineProcess().isActive() && !VeinFinish.miningLogsNow();
            if (straight) {
                var throwaway = BaritoneAPI.getSettings().acceptableThrowawayItems.value;
                boolean any = false;
                for (int i = 0; i < 36 && !any; i++) any = throwaway.contains(mc.player.getInventory().getItem(i).getItem());
                canPillar = any;
            }
        } catch (Throwable t) {
            straight = false;
        }
    }

    /** After Baritone has priced a move from (x, y, z) (on its pathing thread): out, if it is not straight underground. */
    public static void straightOnly(int x, int y, int z, baritone.utils.pathing.MutableMoveResult res) {
        if (!hookSeen) { hookSeen = true; MeteorClient.LOG.info("BitClient: straight-tunnel rule live in Baritone's pathfinder"); }
        if (!straight || RCOST == null) return;
        double cost = (double) RCOST.get(res);
        if (cost >= 1_000_000) return;
        int dx = (int) RX.get(res) - x, dy = (int) RY.get(res) - y, dz = (int) RZ.get(res) - z;
        boolean vertical = dx == 0 && dz == 0, level = dy == 0 && (dx == 0 || dz == 0);
        if (vertical || level) return;
        if (!canPillar && dy > 0 && (dx == 0 || dz == 0)) return;   // (no blocks: a straight step up is the only way up)
        if (!underground(x, y, z)) return;
        RCOST.set(res, 1_000_000.0);
    }

    /** Rock (anything motion-blocking) somewhere over the head at (x, y, z). Loaded chunks only; unknown = not. */
    private static boolean underground(int x, int y, int z) {
        Minecraft mc = Minecraft.getInstance();
        var level = mc.level;
        if (level == null) return false;
        Object[] last = LAST_CHUNK.get();
        int cx = x >> 4, cz = z >> 4;
        LevelChunk chunk;
        if ((int) last[0] == cx && (int) last[1] == cz) chunk = (LevelChunk) last[2];
        else {
            chunk = level.getChunkSource().getChunk(cx, cz, false);
            last[0] = cx; last[1] = cz; last[2] = chunk;
        }
        if (chunk == null) return false;
        return chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) > y + 2;
    }

    public static void apply(Long2DoubleOpenHashMap fav) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null || !mc.isSameThread()) return;
            IBaritone b = BaritoneAPI.getProvider().getPrimaryBaritone();
            if (!b.getMineProcess().isActive() || VeinFinish.miningLogsNow()) return;   // (no tunnel plan while felling trees)
            long t0 = System.nanoTime();
            // the plan starts at the end of the path being walked (planning ahead) or at your feet
            var cur = b.getPathingBehavior().getCurrent();
            BetterBlockPos c = cur != null && cur.getPath() != null ? cur.getPath().getDest() : b.getPlayerContext().playerFeet();
            int sx = 2 * R + 3, sy = 2 * H + 6, sz = 2 * R + 3;   // one extra block round, +4 up for the tall test
            int x0 = c.x - R - 1, y0 = c.y - H - 1, z0 = c.z - R - 1;
            boolean[] air = new boolean[sx * sy * sz];
            int[] top = new int[sx * sz];                         // the highest block in each column
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            LevelChunk chunk = null;
            int ccx = Integer.MIN_VALUE, ccz = Integer.MIN_VALUE;
            for (int ix = 0; ix < sx; ix++) {
                int x = x0 + ix;
                for (int iz = 0; iz < sz; iz++) {
                    int z = z0 + iz;
                    if ((x >> 4) != ccx || (z >> 4) != ccz) {
                        ccx = x >> 4;
                        ccz = z >> 4;
                        chunk = mc.level.getChunkSource().getChunk(ccx, ccz, false);
                    }
                    if (chunk == null) {
                        top[ix * sz + iz] = Integer.MIN_VALUE;
                        continue;
                    }
                    top[ix * sz + iz] = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15);
                    for (int iy = 0; iy < sy; iy++) {
                        p.set(x, y0 + iy, z);
                        air[(ix * sy + iy) * sz + iz] = chunk.getBlockState(p).isAir();
                    }
                }
            }
            int n = 0;
            for (int ix = 1; ix < sx - 1; ix++) {
                for (int iz = 1; iz < sz - 1; iz++) {
                    int t = top[ix * sz + iz];
                    if (t == Integer.MIN_VALUE) continue;
                    for (int iy = 1; iy <= 2 * H + 1; iy++) {
                        int y = y0 + iy;
                        if (y + 2 > t) break;                                       // open to the sky: not underground
                        if (!air[(ix * sy + iy) * sz + iz] || !air[(ix * sy + iy + 1) * sz + iz]) continue;
                        int x = x0 + ix, z = z0 + iz;
                        if (Math.abs(x - c.x) <= KEEP && Math.abs(y - c.y) <= KEEP && Math.abs(z - c.z) <= KEEP) continue;
                        boolean open = air[(ix * sy + iy + 2) * sz + iz] && air[(ix * sy + iy + 3) * sz + iz];
                        if (!open) {
                            int round = 0;
                            for (int dx = -1; dx <= 1; dx++)
                                for (int dz = -1; dz <= 1; dz++) {
                                    if (dx == 0 && dz == 0) continue;
                                    if (air[((ix + dx) * sy + iy) * sz + iz + dz]) round++;
                                    if (air[((ix + dx) * sy + iy + 1) * sz + iz + dz]) round++;
                                }
                            open = round >= 7;
                        }
                        if (!open) continue;
                        long h = BetterBlockPos.longHash(x, y, z);
                        fav.put(h, fav.get(h) * COST);
                        n++;
                    }
                }
            }
            if (System.getProperty("bitclient.titleShot") != null)
                MeteorClient.LOG.info("BitClient tunnel mining: {} open-air spots x{} round {} ({} ms)", n, COST, c, (System.nanoTime() - t0) / 1_000_000);
        } catch (Throwable t) {
            MeteorClient.LOG.warn("BitClient: tunnel mining costs failed", t);
        }
    }
}
