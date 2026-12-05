/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.systems.modules.combat;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.voxel.MobGuard;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Items;

/**
 * BitClient AUTO SHIELD (user 2026-12-04: "can you make the shield raise when in proximity of a hostile" + "put it on the
 * auto shield module"): with a shield in the offhand (or the main hand), it goes up while a hostile mob is within range
 * and down when none is -- the game's own "use the item in that hand" (as a right click on a shield does), never the use
 * key, so the other hand never places, strips or tills anything. It drops at once for an attack (yours or the bot's), a
 * block being broken, eating / drinking, or a menu. Hostile = what the mob guard counts (MobGuard.hostile: provoked
 * endermen and angry zombified piglins only; piglins not while you wear gold).
 * The shield is held up through Minecraft's "use key let go -> lower it" by MultiPlayerGameModeMixin (keepUp).
 */
public class AutoShield extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range")
        .description("How close a hostile mob has to be for the shield to go up (blocks).")
        .defaultValue(5)
        .min(1)
        .sliderRange(2, 12)
        .build()
    );

    private static boolean holding;

    public AutoShield() {
        super(Categories.Combat, "auto-shield", "Raises your shield while a hostile mob is close, lowers it when none are.");
    }

    /** MultiPlayerGameModeMixin: Minecraft lowers a held item when the use key is up -- not while this holds the shield. */
    public static boolean keepUp() {
        var p = meteordevelopment.meteorclient.MeteorClient.mc.player;
        return holding && p != null && p.isUsingItem() && p.getUseItem().is(Items.SHIELD);
    }

    @Override
    public void onDeactivate() {
        lower();
    }

    // (before the game's own key handling in the tick, so a click to attack finds the shield already down)
    @EventHandler
    private void onPreTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            holding = false;
            return;
        }
        InteractionHand hand = mc.player.getOffhandItem().is(Items.SHIELD) ? InteractionHand.OFF_HAND
            : mc.player.getMainHandItem().is(Items.SHIELD) ? InteractionHand.MAIN_HAND : null;
        boolean busy = mc.gui.screen() != null || mc.player.isSpectator()
            || mc.options.keyAttack.isDown() || mc.gameMode.isDestroying() || botBreaking()
            || (mc.player.isUsingItem() && !mc.player.getUseItem().is(Items.SHIELD));   // (eating, drinking, a bow...)
        if (hand == null || busy || !hostileNear()) {
            lower();
            return;
        }
        if (!mc.player.isUsingItem()) mc.gameMode.useItem(mc.player, hand);
        holding = mc.player.isUsingItem() && mc.player.getUseItem().is(Items.SHIELD);
    }

    private void lower() {
        if (!holding) return;
        holding = false;
        // (only the shield it raised, and not if you are holding it up yourself with the use key)
        if (mc.player != null && mc.gameMode != null && mc.player.isUsingItem() && mc.player.getUseItem().is(Items.SHIELD)
            && !mc.options.keyUse.isDown())
            mc.gameMode.releaseUsingItem(mc.player);
    }

    private boolean hostileNear() {
        double r2 = range.get() * range.get();
        for (Entity e : mc.level.entitiesForRendering())
            if (e != mc.player && e.distanceToSqr(mc.player) <= r2 && MobGuard.hostile(e)) return true;
        return false;
    }

    /** Baritone digging (it holds its own left click, not the key). */
    private static boolean botBreaking() {
        try {
            return baritone.api.BaritoneAPI.getProvider().getPrimaryBaritone().getInputOverrideHandler()
                .isInputForcedDown(baritone.api.utils.input.Input.CLICK_LEFT);
        } catch (Throwable t) {
            return false;
        }
    }
}
