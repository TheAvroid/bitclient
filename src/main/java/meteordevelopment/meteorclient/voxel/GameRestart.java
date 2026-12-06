/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelResource;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;


/**
 * BitClient: RESTART in the game menu, under Save and Quit to Title / Disconnect (user 2026-12-05: "give me a restart
 * button on the game menu under the save and quit to title. it should restart the game, and bring back to the current
 * location i am in"). Notes where you are -- this world's folder, or this server -- in bitclient/resume.txt, does what
 * the button above does (saves + leaves), closes the game and starts it again (MultiMC: MultiMC.exe -l &lt;instance&gt;, a
 * few seconds after this one has gone, so a staged jar is copied in first); the new game, at its title screen, reads
 * the note once and goes straight back in: the world opens where you saved, the server puts you where you were.
 */
public final class GameRestart {
    private static boolean resumeStarted;

    private GameRestart() {}

    /** (at client init Minecraft is not up yet -- MeteorClient.mc is null: everything asks for it when it runs) */
    private static Minecraft mc() {
        return Minecraft.getInstance();
    }

    private static Path note() {
        return FabricLoader.getInstance().getGameDir().resolve("bitclient").resolve("resume.txt");
    }

    /** From VoxelbitUi.centrePauseMenu (the pause menu's init), before it centres the pills. */
    public static void addButton(PauseScreen screen) {
        try {
            Field f = PauseScreen.class.getDeclaredField("disconnectButton");
            f.setAccessible(true);
            Button quit = (Button) f.get(screen);
            if (quit == null || !quit.visible) return;
            int gap = 3;   // (the menu's own gap, VoxelbitPauseMenuMixin BITCLIENT_PAD)
            Button restart = Button.builder(Component.literal("Restart"), b -> restart(quit))
                .bounds(quit.getX(), quit.getY() + quit.getHeight() + gap, quit.getWidth(), quit.getHeight()).build();
            Method add = Screen.class.getDeclaredMethod("addRenderableWidget", net.minecraft.client.gui.components.events.GuiEventListener.class);
            add.setAccessible(true);
            add.invoke(screen, restart);
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.out.println("BitClient restart: no button -- " + e);
        }
    }

    private static void restart(Button quit) {
        String where = null;
        if (mc().getSingleplayerServer() != null) {
            Path root = mc().getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            where = "world\t" + root.getFileName();
        } else if (mc().getCurrentServer() != null) {
            where = "server\t" + mc().getCurrentServer().ip + "\t" + mc().getCurrentServer().name;
        }
        try {
            Files.createDirectories(note().getParent());
            if (where != null) Files.writeString(note(), where, StandardCharsets.UTF_8);
        } catch (Exception e) {
            System.out.println("BitClient restart: resume note not written -- " + e);
        }
        try {   // the button above's own action: save + leave (the integrated server stops and saves here)
            Field f = Button.class.getDeclaredField("onPress");
            f.setAccessible(true);
            ((Button.OnPress) f.get(quit)).onPress(quit);
        } catch (ReflectiveOperationException e) {
            mc().disconnectWithSavingScreen();
        }
        relaunch();
        mc().stop();
    }

    /** MultiMC's instance (gameDir = .../instances/&lt;name&gt;/.minecraft): started again once this process is gone. */
    private static void relaunch() {
        try {
            Path game = FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize();
            Path inst = game.getParent(), instances = inst.getParent(), mmc = instances.getParent().resolve("MultiMC.exe");
            if (!instances.getFileName().toString().equalsIgnoreCase("instances") || !Files.isRegularFile(mmc)) {
                System.out.println("BitClient restart: not a MultiMC instance (" + game + ") -- the game closes; start it again");
                return;
            }
            long pid = ProcessHandle.current().pid();
            String ps = "Wait-Process -Id " + pid + " -ErrorAction SilentlyContinue; Start-Sleep -Seconds 3; "
                + "Start-Process -FilePath '" + mmc.toString().replace("'", "''") + "' -ArgumentList '-l','\"" + inst.getFileName().toString().replace("'", "''") + "\"'";
            new ProcessBuilder("powershell.exe", "-NoProfile", "-WindowStyle", "Hidden", "-Command", ps).start();
            System.out.println("BitClient restart: relaunching " + inst.getFileName() + " after PID " + pid);
        } catch (Exception e) {
            System.out.println("BitClient restart: relaunch failed -- " + e);
        }
    }

    /** At launch (BitClientMobsClient): once the title screen is up, the note (if any) takes you back in. */
    public static void register() {
        if (!Files.isRegularFile(note())) return;
        Thread t = new Thread(() -> {
            try {
                for (int i = 0; i < 2400 && !resumeStarted; i++) {   // (up to 10 min of loading)
                    Thread.sleep(250);
                    Minecraft m = mc();
                    if (m != null) m.execute(GameRestart::tryResume);
                }
            } catch (InterruptedException ignored) {}
        }, "BitClient resume");
        t.setDaemon(true);
        t.start();
    }

    private static void tryResume() {
        if (resumeStarted || mc().gui.overlay() != null || mc().level != null || mc().gui.screen() == null) return;
        resumeStarted = true;
        String[] p;
        try {
            p = Files.readString(note(), StandardCharsets.UTF_8).split("\t");
            Files.deleteIfExists(note());
        } catch (Exception e) {
            return;
        }
        Screen here = mc().gui.screen();
        if (p[0].equals("world") && p.length > 1) {
            mc().createWorldOpenFlows().openWorld(p[1], () -> mc().gui.setScreen(here));
        } else if (p[0].equals("server") && p.length > 1) {
            ServerData data = new ServerData(p.length > 2 ? p[2] : p[1], p[1], ServerData.Type.OTHER);
            ConnectScreen.startConnecting(here, mc(), ServerAddress.parseString(p[1]), data, false, null);
        }
    }

}
