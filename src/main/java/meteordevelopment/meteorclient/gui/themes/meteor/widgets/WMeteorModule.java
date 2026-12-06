/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.gui.themes.meteor.widgets;

import meteordevelopment.meteorclient.gui.renderer.GuiRenderer;
import meteordevelopment.meteorclient.gui.themes.meteor.MeteorGuiTheme;
import meteordevelopment.meteorclient.gui.themes.meteor.MeteorWidget;
import meteordevelopment.meteorclient.gui.utils.AlignmentX;
import meteordevelopment.meteorclient.gui.widgets.pressable.WPressable;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.Color;
import net.minecraft.util.Mth;

import static com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT;
import static com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT;
import static meteordevelopment.meteorclient.MeteorClient.mc;

public class WMeteorModule extends WPressable implements MeteorWidget {
    private final Module module;
    private final String title;

    private double titleWidth;

    private double animationProgress1;

    private double animationProgress2;

    /** BitClient: drawn like an idle row even when the module is on (the Active window, where every row is on). */
    public boolean plain;

    /** BitClient: clicked and not left yet -- no hover white, so the pill shows what the click did. */
    private boolean clickHold;

    private static final Color PILL = new Color(), PILL_TOP = new Color();

    public WMeteorModule(Module module, String title) {
        this.module = module;
        this.title = title.toUpperCase(java.util.Locale.ROOT);   // BitClient: module names in CAPS (user 2026-12-03: "make caps the meteor modules")
        this.tooltip = module.description;

        if (module.isActive()) {
            animationProgress1 = 0; // (the hover: never starts lit)
            animationProgress2 = 1;
        } else {
            animationProgress1 = 0;
            animationProgress2 = 0;
        }
    }

    /** BitClient: the module this row switches (ModulesScreen keeps the Active list in place by it). */
    public Module module() {
        return module;
    }

    @Override
    public double pad() {
        return theme.scale(4);
    }

    @Override
    protected void onCalculateSize() {
        double pad = pad();

        if (titleWidth == 0) titleWidth = theme.textWidth(title);

        width = pad + titleWidth + pad;
        // BitClient: every module its OWN PILL again, the title pills' size (user 2026-12-04: "make the modules the same
        // size as the little pills" -> module pills match the titles, + "make the modules their own pill again"): a
        // title pill is its label (textHeight(true)) 25% taller (WMeteorWindow.WMeteorHeader); the row adds a gap.
        height = pillH() + pillGap();
    }

    private double pillH() {
        return theme.textHeight(true) * 1.25;
    }

    private double pillGap() {
        return theme.scale(4);
    }

    @Override
    protected void onPressed(int button) {
        if (button == MOUSE_BUTTON_LEFT) {
            module.toggle();
            // BitClient: a click shows the NEW state at once, hover or not (user 2026-12-04: "when I click on a white
            // pill, which means its on, it should turn black even when still hovered on it"): the hover white is dropped
            // and held off until the mouse leaves the pill.
            animationProgress1 = 0;
            clickHold = true;
        }
        else if (button == MOUSE_BUTTON_RIGHT) mc.gui.setScreen(theme.moduleScreen(module));
    }

    @Override
    protected void onRender(GuiRenderer renderer, double mouseX, double mouseY, double delta) {
        MeteorGuiTheme theme = theme();
        double pad = pad();

        // (animationProgress1 = the HOVER now, as the main menu's pills: in fast, out a little slower)
        // (the hover from WHERE THE MOUSE IS, every frame -- user 2026-12-04: "if I click on a white pill, it turn back to
        //  black, then I have to get off the pill and go back": Meteor's mouseOver only changes when the mouse moves, and a
        //  click that reshuffles the panels (the Active list) can leave it false under a still mouse. Kept in step, so the
        //  next click lands too.)
        boolean over = isOver(mouseX, mouseY);
        if (over && !mouseOver) mouseOver = true;
        if (!over) clickHold = false;
        animationProgress1 += delta * (over && !clickHold ? 7 : -5);
        animationProgress1 = Mth.clamp(animationProgress1, 0, 1);

        animationProgress2 += delta * 6 * (module.isActive() ? 1 : -1);
        animationProgress2 = Mth.clamp(animationProgress2, 0, 1);

        // BitClient: each row its own pill, full width like the title pills: dark glass, a faint lift on hover, the LED
        // fill when on (both fade in).
        // HOVER = the main menu / website pill (user 2026-12-04: "when I hover over a module have it hover and turn white"):
        // it lifts 12% of its height and INVERTS -- white pill, black text.
        double hov = animationProgress1 * animationProgress1 * (3 - 2 * animationProgress1);
        double ph = pillH(), pw = width;
        double lift = ph * 0.12 * (pressed ? 0 : hov);
        double py = y + (height - ph) / 2 - lift;
        meteordevelopment.meteorclient.gui.renderer.VoxelbitGlass.shadow(renderer, x, py, pw, ph, ph / 2, 6, theme.scale(1), 30);
        meteordevelopment.meteorclient.gui.renderer.VoxelbitGlass.glass(renderer, x, py, pw, ph, ph / 2, theme.backgroundColor.get(), 1, ph * 0.6);
        // (no LED round each pill -- tried 2026-12-04, then "turn the leds off on the modules"; the card behind is gone too)
        // ON = WHITE, as a hovered pill (user 2026-12-04: "change the rainbow modules to white when selected. keep the titles
        // how they are" -- was the LED fill); the hover lifts it on top of that
        double on = plain ? 0 : animationProgress2 * animationProgress2 * (3 - 2 * animationProgress2);
        double white = Math.max(hov, on);
        if (white > 0) {
            PILL.set(255, 255, 255, (int) Math.round(245 * white));
            meteordevelopment.meteorclient.gui.renderer.VoxelbitGlass.glass(renderer, x, py, pw, ph, ph / 2, PILL, 0.45, ph * 0.6); // (clear at the top like the menu's)
        }

        double x = this.x + pad;
        double w = width - pad * 2;

        if (theme.moduleAlignment.get() == AlignmentX.Center) {
            x += w / 2 - titleWidth / 2;
        } else if (theme.moduleAlignment.get() == AlignmentX.Right) {
            x += w - titleWidth;
        }

        // (a NEW colour per row: the renderer keeps the Color and draws the text later -- one shared, mutated Color made
        //  every row take the last row's ink, so white pills kept white text)
        int ink = (int) Math.round(255 * (1 - white));
        renderer.text(title, x, y + (height - theme.textHeight()) / 2 - lift,
            white > 0 ? new Color(ink, ink, ink, 255) : theme.textColor.get(), false);
    }

    /** BitClient: a module switched on = voxelbit's accept, off = its close at 0.75; right click (settings) = select. */
    @Override
    protected void pressSound(int button) {
        if (button != MOUSE_BUTTON_LEFT) super.pressSound(button);
        else if (module.isActive()) meteordevelopment.meteorclient.utils.render.VoxelbitSounds.play(meteordevelopment.meteorclient.utils.render.VoxelbitSounds.Cue.ACCEPT);
        else meteordevelopment.meteorclient.utils.render.VoxelbitSounds.play(meteordevelopment.meteorclient.utils.render.VoxelbitSounds.Cue.CLOSE, 0.75f);
    }
}
