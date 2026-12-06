/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.util.Util;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * THE SHIELD RISES (user 2026-12-05: "when the autoshield goes up, can you make the animation smoother, isntead of
 * instant"): in first person Minecraft draws a raised shield as a different model (shield_blocking) with its own hold
 * position, swapped in on the spot -- so it jumps up, and jumps back down. Here the swap is eased: the frames after it,
 * the model now drawn is moved to where the OTHER one sat and slides to its own place (smoothstep, 160 ms up, 130 ms
 * down). The two holds differ only by a shift and a 10 degree tilt (models/item/shield + shield_blocking, first person),
 * so the in-between is exact at both ends. Any raise -- the auto shield's or a right click.
 * Called by VoxelbitHandItemMixin just before the held item is drawn (outside the model's own display transform).
 */
public final class ShieldRaise {
    private static final float RAISE_MS = 160, LOWER_MS = 130;
    private static final float[] progress = new float[2];   // per hand: 0 = lowered, 1 = raised
    private static final long[] last = new long[2];

    // first-person holds (models/item/shield.json, shield_blocking.json): translation in 1/16 block, rotation XYZ degrees
    private static final float[][] RIGHT_DOWN = {{-10, 1.75f, -10}, {0, 180, 5}}, RIGHT_UP = {{-15, 3.25f, -11}, {0, 180, -5}};
    private static final float[][] LEFT_DOWN = {{10, 0, -10}, {0, 180, 5}}, LEFT_UP = {{5, 5, -11}, {0, 180, -5}};

    private ShieldRaise() {}

    /** @param leftArm the item is in the left arm (Minecraft then mirrors the hold: the "left hand fix") */
    public static void apply(PoseStack ps, InteractionHand hand, ItemStack stack, boolean leftArm) {
        int i = hand.ordinal();
        if (!stack.is(Items.SHIELD) || mc.player == null) {
            progress[i] = 0;
            last[i] = 0;
            return;
        }
        boolean up = mc.player.isUsingItem() && mc.player.getUsedItemHand() == hand;   // (the blocking model is drawn)
        long now = Util.getMillis();
        float dt = last[i] == 0 ? 0 : Math.min(100, now - last[i]);
        last[i] = now;
        progress[i] = up ? Math.min(1, progress[i] + dt / RAISE_MS) : Math.max(0, progress[i] - dt / LOWER_MS);
        float p = progress[i];
        float e = p * p * (3 - 2 * p);   // smoothstep
        float s = up ? 1 - e : e;        // how far the drawn model is put back toward the other hold
        if (s <= 1e-4f) return;

        float[][] drawn = leftArm ? (up ? LEFT_UP : LEFT_DOWN) : (up ? RIGHT_UP : RIGHT_DOWN);
        float[][] other = leftArm ? (up ? LEFT_DOWN : LEFT_UP) : (up ? RIGHT_DOWN : RIGHT_UP);
        Vector3f td = translation(drawn, leftArm), to = translation(other, leftArm);
        Quaternionf qd = rotation(drawn, leftArm), qo = rotation(other, leftArm);
        // the drawn hold (T_d R_d) carried to the other (T_o R_o): p -> Q (p - t_d) + t_o, Q = R_o R_d^-1; eased by s
        Quaternionf q = new Quaternionf().slerp(qo.mul(qd.conjugate(new Quaternionf()), new Quaternionf()), s);
        Vector3f t = new Vector3f(td).lerp(to, s);
        ps.translate(t.x, t.y, t.z);
        ps.rotate(q);
        ps.translate(-td.x, -td.y, -td.z);
    }

    private static Vector3f translation(float[][] hold, boolean leftArm) {
        return new Vector3f((leftArm ? -hold[0][0] : hold[0][0]) / 16f, hold[0][1] / 16f, hold[0][2] / 16f);
    }

    private static Quaternionf rotation(float[][] hold, boolean leftArm) {
        float d = (float) (Math.PI / 180);
        return new Quaternionf().rotationXYZ(hold[1][0] * d, (leftArm ? -hold[1][1] : hold[1][1]) * d, (leftArm ? -hold[1][2] : hold[1][2]) * d);
    }
}
