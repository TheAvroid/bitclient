/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;

import java.util.HashMap;
import java.util.Map;

/** Dev (LiveCall, read-only): fps, section stats and the commonest non-air blocks within 32 blocks of the player. */
public final class PerfProbe {
    private PerfProbe() {}

    public static String report() {
        Minecraft mc = Minecraft.getInstance();
        StringBuilder sb = new StringBuilder();
        sb.append("fps=").append(mc.getFps());
        if (mc.level == null || mc.player == null) return sb.toString();
        BlockPos p = mc.player.blockPosition();
        sb.append(" | at ").append(p.toShortString());
        Map<String, Integer> n = new HashMap<>();
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int x = -32; x <= 32; x++)
            for (int z = -32; z <= 32; z++)
                for (int y = -16; y <= 24; y++) {
                    var s = mc.level.getBlockState(q.set(p.getX() + x, p.getY() + y, p.getZ() + z));
                    if (s.isAir()) continue;
                    n.merge(BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath(), 1, Integer::sum);
                }
        n.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(25)
            .forEach(e -> sb.append(" | ").append(e.getKey()).append('=').append(e.getValue()));
        return sb.toString();
    }
}
