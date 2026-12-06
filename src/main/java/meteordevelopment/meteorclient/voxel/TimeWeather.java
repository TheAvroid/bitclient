/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.widgets.WLabel;
import meteordevelopment.meteorclient.gui.widgets.containers.WContainer;
import meteordevelopment.meteorclient.gui.widgets.containers.WHorizontalList;
import meteordevelopment.meteorclient.gui.widgets.containers.WTable;
import meteordevelopment.meteorclient.gui.widgets.input.WSlider;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;
import meteordevelopment.meteorclient.gui.widgets.pressable.WCheckbox;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.render.TimeChanger;
import meteordevelopment.meteorclient.systems.modules.render.WeatherChanger;
import meteordevelopment.orbit.EventHandler;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * BitClient: TIME & WEATHER, in the L panel under HAND ITEM (user 2026-12-05: "create me a ui to control the time and
 * weather. for example it will have the daytime slider our voxelbit game has. and the ability to freeze time. put it on
 * the l key with hand item"). As voxelbit's settings (engine ui/app_gui.cpp, "time of day" + "freeze time"): a TIME OF
 * DAY slider 0..24 h with the time beside it, 12-hour, no seconds; FREEZE TIME holds the sun where it is and the slider
 * still sets the hour. Not frozen, the chosen time runs on at the game's pace (24000 ticks a day). SERVER TIME lets go.
 * WEATHER: server / clear / rain / thunder.
 * CLIENT-SIDE (what you SEE -- Meteor's Time Changer + Weather Changer underneath, so it works on any server, no cheats;
 * the world's real time, mobs and crops are untouched). Not kept between launches.
 */
public final class TimeWeather {
    private static boolean on, frozen, hooked;
    private static double hours = 12;
    private static long dayBase;

    private TimeWeather() {}

    /** The section, added to a window (HandItemScreen). */
    public static void addTo(GuiTheme theme, WContainer window) {
        if (!hooked) { hooked = true; MeteorClient.EVENT_BUS.subscribe(TimeWeather.class); }
        if (!on && mc.level != null) hours = hoursOf(mc.level.getDefaultClockTime());

        window.add(theme.horizontalSeparator("time & weather")).expandX();
        WTable t = window.add(theme.table()).expandX().widget();

        t.add(theme.label("time of day"));
        WSlider slider = t.add(theme.slider(hours, 0, 24)).expandX().widget();
        WLabel clock = t.add(theme.label(clock12(hours))).widget();
        slider.action = () -> {
            begin();
            hours = Math.min(slider.get(), 23.999);
            clock.set(clock12(hours));
            push();
        };
        t.row();

        t.add(theme.label("freeze time"));
        WCheckbox freeze = t.add(theme.checkbox(on && frozen)).widget();
        freeze.action = () -> {
            begin();
            frozen = freeze.checked;
            push();
        };
        t.row();

        WButton server = window.add(theme.button("server time")).expandX().widget();
        server.action = () -> {
            on = false;
            frozen = false;
            freeze.checked = false;
            set(TimeChanger.class, false);
            if (mc.level != null) {
                hours = hoursOf(mc.level.getDefaultClockTime());
                slider.set(hours);
                clock.set(clock12(hours));
            }
        };

        WLabel now = window.add(theme.label("weather: " + weatherName())).expandX().widget();
        WHorizontalList w = window.add(theme.horizontalList()).expandX().widget();
        WButton ws = w.add(theme.button("server")).expandX().widget();
        WButton wc = w.add(theme.button("clear")).expandX().widget();
        WButton wr = w.add(theme.button("rain")).expandX().widget();
        WButton wt = w.add(theme.button("thunder")).expandX().widget();
        ws.action = () -> { set(WeatherChanger.class, false); now.set("weather: server"); };
        wc.action = () -> { weather(0, 0); now.set("weather: clear"); };
        wr.action = () -> { weather(1, 0); now.set("weather: rain"); };
        wt.action = () -> { weather(1, 1); now.set("weather: thunder"); };
    }

    /** The first touch takes over from the server's time, on today's date (the moon keeps its phase). */
    private static void begin() {
        if (on || mc.level == null) return;
        long t = mc.level.getDefaultClockTime();
        dayBase = Math.floorDiv(t, 24000L) * 24000L;
        hours = hoursOf(t);
        on = true;
    }

    @EventHandler
    private static void onTick(TickEvent.Post event) {
        if (!on || frozen || mc.level == null) return;
        hours = (hours + 24.0 / 24000.0) % 24.0;   // the day's pace: one tick a tick
        push();
    }

    @SuppressWarnings("unchecked")
    private static void push() {
        if (!on) return;
        TimeChanger tc = Modules.get().get(TimeChanger.class);
        long ticks = dayBase + Math.floorMod(Math.round((hours - 6.0) * 1000.0), 24000L);   // tick 0 = 6:00 am
        ((Setting<Double>) tc.settings.get("time")).set((double) ticks);
        if (!tc.isActive()) tc.toggle();
    }

    @SuppressWarnings("unchecked")
    private static void weather(double rain, double thunder) {
        WeatherChanger wc = Modules.get().get(WeatherChanger.class);
        ((Setting<Double>) wc.settings.get("rain-level")).set(rain);
        ((Setting<Double>) wc.settings.get("thunder-level")).set(thunder);
        if (!wc.isActive()) wc.toggle();
    }

    private static void set(Class<? extends Module> m, boolean active) {
        Module mod = Modules.get().get(m);
        if (mod.isActive() != active) mod.toggle();
    }

    private static String weatherName() {
        WeatherChanger wc = Modules.get().get(WeatherChanger.class);
        if (!wc.isActive()) return "server";
        double rain = (Double) wc.settings.get("rain-level").get(), thunder = (Double) wc.settings.get("thunder-level").get();
        return thunder > 0.5 ? "thunder" : rain > 0.5 ? "rain" : "clear";
    }

    private static double hoursOf(long ticks) {
        return (Math.floorMod(ticks, 24000L) / 1000.0 + 6.0) % 24.0;
    }

    /** "7:05 am" -- 12-hour, no seconds (voxelbit's "@time12"). */
    private static String clock12(double h) {
        int mins = (int) Math.round(h * 60.0) % (24 * 60), hh = mins / 60, mm = mins % 60;
        return String.format("%d:%02d %s", hh % 12 == 0 ? 12 : hh % 12, mm, hh < 12 ? "am" : "pm");
    }
}
