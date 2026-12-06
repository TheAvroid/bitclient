/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import baritone.api.BaritoneAPI;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * /top BUILDS STRAIGHT UP (user 2026-12-04: "when I do the /top command, I want you to build upwards with blocks, jumping
 * then placing a block, then digging above the head, then repeat"): replaces Baritone's /top (which walks to the
 * surface). A loop of what a player does by hand: dig what is over the head (looking up, attack held -- the game's own
 * digging), jump, look down and place a throwaway block where the feet were at the top of the jump, land on it, again --
 * until nothing solid is above (leaves don't count: a tree is not a roof). Stops on water or lava above, bedrock, no
 * blocks left, or /stop / left Alt.
 */
public final class TopClimb {
    private static final int IDLE = 0, DIG = 1, JUMP = 2, RISE = 3, LAND = 4;
    /** blocks it will stand on: the common rubble first (Baritone's throwaway list is added to these) */
    private static final Set<Block> RUBBLE = Set.of(Blocks.COBBLESTONE, Blocks.COBBLED_DEEPSLATE, Blocks.DIRT, Blocks.NETHERRACK,
        Blocks.STONE, Blocks.DEEPSLATE, Blocks.ANDESITE, Blocks.DIORITE, Blocks.GRANITE, Blocks.TUFF, Blocks.BLACKSTONE,
        Blocks.BASALT, Blocks.END_STONE, Blocks.COARSE_DIRT, Blocks.CALCITE);

    private static int state = IDLE, timer, fails, built, digTicks, riseTicks;
    private static int baseY;
    private static BlockPos placeAt;

    private TopClimb() {}

    public static boolean running() {
        return state != IDLE;
    }

    public static void start() {
        if (mc.player == null || mc.level == null) return;
        MeatFinder.stop(null);
        CraftBot.stop(null);
        DigDown.stop(null);
        try {
            BaritoneAPI.getProvider().getPrimaryBaritone().getPathingBehavior().cancelEverything();
        } catch (Throwable ignored) {
        }
        if (onTop()) {
            say("Nothing above you -- already on top.");
            return;
        }
        if (!blocks().found()) {
            say("No blocks to build with (cobblestone, dirt, netherrack, stone...).");
            return;
        }
        state = DIG;
        fails = built = digTicks = timer = 0;
        say("Building up -- /stop or left Alt to end.");
    }

    public static void stop(String why) {
        if (state == IDLE) return;
        state = IDLE;
        release();
        if (why != null) say(why + (built > 0 ? " (" + built + " blocks up)" : ""));
    }

    /** Every client tick (MeteorClient.onTick). */
    public static void tick() {
        if (state == IDLE) return;
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            state = IDLE;
            release();
            return;
        }
        // (an inventory or chest open: hands off until it closes. ESC, chat and settings keep it climbing -- user
        // 2026-12-05: "when press esc, the bot stops gooing upwards with /top": on a server ESC pauses nothing)
        if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) {
            release();
            return;
        }
        if (timer > 0) {
            timer--;
            return;
        }

        switch (state) {
            case DIG -> dig();
            case JUMP -> jump();
            case RISE -> rise();
            case LAND -> land();
            default -> {
            }
        }
    }

    // -----------------------------------------------------------------------------------------------------------------

    private static void dig() {
        if (onTop()) {
            stop("On top.");
            return;
        }
        int feet = mc.player.getBlockY();
        for (BlockPos p : columns(feet + 2)) {
            if (!mc.level.getFluidState(p).isEmpty() || !mc.level.getFluidState(p.above()).isEmpty()) {
                stop((mc.level.getFluidState(p).is(net.minecraft.tags.FluidTags.LAVA) || mc.level.getFluidState(p.above()).is(net.minecraft.tags.FluidTags.LAVA) ? "Stopped -- lava above." : "Stopped -- water above."));
                return;
            }
        }
        // the block over the head (every column the body is in, if it stands across two)
        for (BlockPos p : columns(feet + 2)) {
            BlockState s = mc.level.getBlockState(p);
            if (s.getCollisionShape(mc.level, p).isEmpty()) continue;
            if (s.getDestroySpeed(mc.level, p) < 0) {
                stop("Stopped -- " + s.getBlock().getName().getString().toLowerCase(java.util.Locale.ROOT) + " above.");
                return;
            }
            bestTool(s);
            look(Vec3.atCenterOf(p).subtract(0, 0.5, 0));
            // the block itself is dug (its underside), not whatever the crosshair is on -- so FREECAM works during /top
            // (user 2026-12-04: "when im doing /top, it wont let me go in free cam": the held attack key dug where the
            // free camera looked, and the climb stalled)
            // (Meteor's breakBlock: keeps the game from calling the dig off each tick because the attack key isn't held)
            meteordevelopment.meteorclient.utils.world.BlockUtils.breakBlock(p.immutable(), true);
            if (++digTicks > 600) stop("Stopped -- couldn't dig through.");
            return;
        }
        mc.options.keyAttack.setDown(false);
        digTicks = 0;
        // sand or gravel still coming down: wait for it to land (then it is dug like the rest)
        AABB above = mc.player.getBoundingBox().expandTowards(0, 6, 0);
        if (!mc.level.getEntitiesOfClass(FallingBlockEntity.class, above).isEmpty()) {
            timer = 2;
            return;
        }
        if (!mc.player.onGround()) return;
        state = JUMP;
    }

    private static void jump() {
        FindItemResult b = blocks();
        if (!b.found()) {
            stop("Out of blocks.");
            return;
        }
        if (!b.isHotbar()) {   // (from the bag into the hotbar first)
            int to = 8;
            for (int i = 0; i < 9; i++) if (mc.player.getInventory().getItem(i).isEmpty()) { to = i; break; }
            InvUtils.move().from(b.slot()).toHotbar(to);
            timer = 3;
            return;
        }
        InvUtils.swap(b.slot(), false);
        mc.player.setXRot(90);
        baseY = mc.player.getBlockY();
        placeAt = mc.player.blockPosition();
        mc.options.keyJump.setDown(true);
        state = RISE;
        riseTicks = 0;
        timer = 0;
    }

    private static void rise() {
        mc.options.keyJump.setDown(false);
        mc.player.setXRot(90);
        double up = mc.player.getY() - baseY;
        if (up >= 1.02) {
            BlockPos below = placeAt.below();
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                new BlockHitResult(new Vec3(placeAt.getX() + 0.5, placeAt.getY(), placeAt.getZ() + 0.5), Direction.UP, below, false));
            mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getMainHandItem().getInteractAnimation(), false);
            state = LAND;
            timer = 0;
            return;
        }
        if (++riseTicks > 4 && mc.player.onGround() && up < 0.5) {
            // never left the ground (a block over the head after all, or the jump was eaten): dig and try again
            retry("couldn't jump");
        }
    }

    private static void land() {
        if (!mc.player.onGround()) return;
        if (mc.player.getY() >= baseY + 0.99) {
            built++;
            fails = 0;
            state = DIG;
        } else retry("the block didn't go down");
    }

    private static void retry(String why) {
        if (++fails > 5) {
            stop("Stopped -- " + why + ".");
            return;
        }
        MeteorClient.LOG.info("BitClient /top: retry {} ({})", fails, why);
        state = DIG;
        timer = 5;
    }

    // -----------------------------------------------------------------------------------------------------------------

    /** Nothing solid above the feet in any column the body is in (leaves don't count). */
    private static boolean onTop() {
        int feet = mc.player.getBlockY();
        for (BlockPos p : columns(feet))
            if (mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.getX(), p.getZ()) > feet) return false;
        return true;
    }

    /** The block positions at height y the player's body spans (1, 2 or 4 when it stands across an edge). */
    private static List<BlockPos> columns(int y) {
        AABB bb = mc.player.getBoundingBox();
        List<BlockPos> out = new ArrayList<>();
        for (int x = (int) Math.floor(bb.minX + 1e-3); x <= (int) Math.floor(bb.maxX - 1e-3); x++)
            for (int z = (int) Math.floor(bb.minZ + 1e-3); z <= (int) Math.floor(bb.maxZ - 1e-3); z++)
                out.add(new BlockPos(x, y, z));
        return out;
    }

    static FindItemResult blocks() {
        List<Item> extra = new ArrayList<>();
        try {
            extra = BaritoneAPI.getSettings().acceptableThrowawayItems.value;
        } catch (Throwable ignored) {
        }
        final List<Item> more = extra;
        return InvUtils.find(s -> s.getItem() instanceof BlockItem bi && (RUBBLE.contains(bi.getBlock()) || more.contains(s.getItem())));
    }

    private static void bestTool(BlockState s) {
        int best = -1;
        float speed = 1;
        for (int i = 0; i < 9; i++) {
            ItemStack st = mc.player.getInventory().getItem(i);
            float v = st.getDestroySpeed(s);
            if (v > speed) {
                speed = v;
                best = i;
            }
        }
        if (best >= 0) InvUtils.swap(best, false);
    }

    private static void look(Vec3 at) {
        Vec3 d = at.subtract(mc.player.getEyePosition());
        double h = Math.sqrt(d.x * d.x + d.z * d.z);
        if (h > 1e-3) mc.player.setYRot((float) Math.toDegrees(Math.atan2(d.z, d.x)) - 90f);
        mc.player.setXRot((float) Math.toDegrees(-Math.atan2(d.y, h)));
    }

    private static void release() {
        mc.options.keyAttack.setDown(false);
        mc.options.keyJump.setDown(false);
    }

    private static void say(String s) {
        ChatUtils.info("%s", "Top: " + s);
    }
}
