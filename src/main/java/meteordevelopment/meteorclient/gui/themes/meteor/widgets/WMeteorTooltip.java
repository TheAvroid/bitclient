/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.gui.themes.meteor.widgets;

import meteordevelopment.meteorclient.gui.renderer.GuiRenderer;
import meteordevelopment.meteorclient.gui.themes.meteor.MeteorWidget;
import meteordevelopment.meteorclient.gui.widgets.WTooltip;

public class WMeteorTooltip extends WTooltip implements MeteorWidget {
    public WMeteorTooltip(String text) {
        super(text);
    }

    // BitClient: the explanation is a PILL like the module pills (user 2026-12-04: "allow the explanations be pill
    // shapped"): round ends, so the label sits further in from the sides.
    @Override
    public void init() {
        add(theme.label(text)).pad(4).padHorizontal(12);
    }

    @Override
    protected void onRender(GuiRenderer renderer, double mouseX, double mouseY, double delta) {
        meteordevelopment.meteorclient.gui.renderer.VoxelbitGlass.glass(renderer, x, y, width, height, Math.min(height, 40) / 2,
            theme().backgroundColor.get(), 1, height * 0.6);
    }
}
