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

    public static void apply(Long2DoubleOpenHashMap fav) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null || !mc.isSameThread()) return;
            IBaritone b = BaritoneAPI.getProvider().getPrimaryBaritone();
            if (!b.getMineProcess().isActive()) return;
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
