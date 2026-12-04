/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.render.Fullbright;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.levelgen.Heightmap;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * FULLBRIGHT IN CAVES (user 2026-12-04: "automatically turn on fullbright when in caves, but turn it off when its daylight or
 * on the surface at night. basically when in caves"). Twice a second: in a cave = no sky above your eyes, little sky light
 * reaching them (4 or less -- sky light, so day or night doesn't matter) and at least 4 blocks of ground over your head
 * (a house's roof isn't a cave). Out again once the sky is in view, sky light is 9+, or the cover is under 2 blocks (the
 * gap stops it flickering at a cave mouth). Only the Overworld (the Nether and the End have no sky light).
 * <p>
 * It switches Fullbright only as you go IN or come OUT, so turning it on or off yourself holds until the next time you
 * enter or leave a cave.
 */
public final class CaveFullbright {
    private static Boolean inCave;   // null: not known yet (a new world)
    private static int age;

    private CaveFullbright() {}

    public static void tick() {
        if (mc.player == null || mc.level == null) {
            inCave = null;
            return;
        }
        if (++age % 10 != 0) return;
        if (!mc.level.dimensionType().hasSkyLight()) {
            inCave = null;
            return;
        }
        BlockPos eye = BlockPos.containing(mc.player.getEyePosition());
        boolean seeSky = mc.level.canSeeSky(eye);
        int sky = mc.level.getBrightness(LightLayer.SKY, eye);
        int cover = mc.level.getHeight(Heightmap.Types.WORLD_SURFACE, eye.getX(), eye.getZ()) - eye.getY();

        boolean now;
        if (inCave == null || !inCave) now = !seeSky && sky <= 4 && cover >= 4;
        else now = !(seeSky || sky >= 9 || cover < 2);
        if (inCave != null && now == inCave) return;
        inCave = now;

        Fullbright fb = Modules.get().get(Fullbright.class);
        if (fb != null && fb.isActive() != now) fb.toggle();
        meteordevelopment.meteorclient.MeteorClient.LOG.info("BitClient cave fullbright: {} (sky light {}, cover {}, sky in view {})",
            now ? "in a cave -- on" : "out -- off", sky, cover, seeSky);
    }
}
