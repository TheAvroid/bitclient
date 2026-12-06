/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.utils.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;

/**
 * The game menu's RESTART pill (voxel/GameRestart) is drawn as voxelbit's ESC-panel EXIT pill (user 2026-12-05: "make
 * the restart pill the same color as the exit pill on voxelbit esc menu"): red glass, no LED, white label.
 */
public final class RestartPill {
    private RestartPill() {}

    public static boolean is(AbstractWidget w) {
        return w instanceof Button && "Restart".equals(w.getMessage().getString())
            && Minecraft.getInstance().gui.screen() instanceof PauseScreen;
    }
}
