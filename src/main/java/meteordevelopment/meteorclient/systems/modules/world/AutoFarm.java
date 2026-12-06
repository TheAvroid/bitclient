/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.systems.modules.world;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.voxel.FarmHelp;
import meteordevelopment.orbit.EventHandler;

/**
 * BitClient: AUTO FARM in the modules (user 2026-12-05: "can you add an auto farm module to the rest of the modules"). On =
 * the bot's /farm: harvests every ripe crop round you (no tool), replants it at once, plants empty farmland and tills land
 * by water while there are seeds -- the same run /farm starts (Baritone's farm + voxel/FarmHelp). Off = the run stops. It
 * switches itself off when the run ends (nothing left to farm, /stop, left Alt, another bot job).
 */
public class AutoFarm extends Module {
    private int ticks;

    public AutoFarm() {
        super(Categories.World, "auto-farm", "Harvests, replants, plants and tills the farm around you -- the bot's /farm.");
    }

    @Override
    public void onActivate() {
        ticks = 0;
        if (mc.player == null) {
            toggle();
            return;
        }
        try {
            baritone().getFarmProcess().farm();   // (what /farm runs; FarmHelp joins in on its next tick)
        } catch (Throwable t) {
            error("Baritone isn't available.");
            toggle();
        }
    }

    @Override
    public void onDeactivate() {
        try {
            if (farming() || FarmHelp.running()) {
                baritone().getPathingBehavior().cancelEverything();
                FarmHelp.stop();
            }
        } catch (Throwable ignored) {
        }
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (++ticks < 40) return;   // (2 s for the run to get going)
        if (!farming() && !FarmHelp.running()) {
            info("Nothing left to farm here -- off.");
            toggle();
        }
    }

    private static boolean farming() {
        try {
            return baritone().getFarmProcess().isActive();
        } catch (Throwable t) {
            return false;
        }
    }

    private static IBaritone baritone() {
        return BaritoneAPI.getProvider().getPrimaryBaritone();
    }
}
