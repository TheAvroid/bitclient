/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.server.packs.repository.PackRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * BitClient DEV (user 2026-12-05: "when I make an edit to the vox file, can you make a live edit to whatever im
 * editing?"): watches C:/voxelbit/bitclient/vox -- the user's MagicaVoxel sources (repeater.vox) -- and when a .vox is
 * saved, runs tools/vox_assets.py &lt;its name&gt; live (rebuilds that model into the folder pack resourcepacks/bitclient-live)
 * and reloads the game's resources, the pack turned on if it is not. Only where that folder is (the dev machine); a
 * player's game never starts it. Checked twice a second; a file is built once it has stood still that long.
 */
public final class VoxWatch {
    private static final Path DIR = Path.of("C:/voxelbit/bitclient/vox");
    private static final Path TOOL = Path.of("C:/voxelbit/bitclient/tools/vox_assets.py");
    private static final String PACK = "file/bitclient-live";
    private static final Map<Path, Long> seen = new HashMap<>();
    private static final Map<Path, Long> changed = new HashMap<>();
    private static boolean hooked;
    private static volatile boolean building;
    private static int ticks;

    private VoxWatch() {}

    /** At client init Meteor's event bus is not ready (MeteorClient's real init runs later): the hook waits for it. */
    public static void register() {
        if (hooked || !Files.isDirectory(DIR) || !Files.isRegularFile(TOOL)) return;
        hooked = true;
        if (MeteorClient.mc != null) { hook(); return; }
        Thread t = new Thread(() -> {
            try {
                while (MeteorClient.mc == null) Thread.sleep(250);
                MeteorClient.mc.execute(VoxWatch::hook);
            } catch (InterruptedException ignored) {}
        }, "BitClient vox watch start");
        t.setDaemon(true);
        t.start();
    }

    private static void hook() {
        scan(seen);
        MeteorClient.EVENT_BUS.subscribe(VoxWatch.class);
        System.out.println("BitClient vox watch: " + DIR + " (" + seen.size() + " files)");
    }

    private static void scan(Map<Path, Long> into) {
        try (Stream<Path> s = Files.list(DIR)) {
            s.filter(p -> p.toString().endsWith(".vox")).forEach(p -> {
                try { into.put(p, Files.getLastModifiedTime(p).toMillis()); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    @EventHandler
    private static void onTick(TickEvent.Post event) {
        if (++ticks % 10 != 0) return;
        Map<Path, Long> now = new HashMap<>();
        scan(now);
        long t = System.currentTimeMillis();
        for (var e : now.entrySet()) {
            Long was = seen.put(e.getKey(), e.getValue());
            if (was == null || !was.equals(e.getValue())) changed.put(e.getKey(), t);
        }
        if (building) return;
        for (var it = changed.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            if (t - e.getValue() < 500) continue;   // still being written
            it.remove();
            build(e.getKey());
            return;   // one at a time
        }
    }

    private static void build(Path vox) {
        String file = vox.getFileName().toString(), name = file.substring(0, file.length() - 4);
        building = true;
        Thread th = new Thread(() -> {
            String out;
            int rc;
            try {
                Process p = new ProcessBuilder("py", "-3.13", "-I", TOOL.toString(), name, "live").redirectErrorStream(true).start();
                out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
                rc = p.waitFor();
            } catch (Exception ex) {
                out = ex.toString();
                rc = -1;
            }
            System.out.println("BitClient vox watch: " + file + " -> exit " + rc + "\n" + out);
            final int code = rc;
            final String log = out;
            mc.execute(() -> {
                building = false;
                if (code != 0) {
                    String last = log.contains("\n") ? log.substring(log.lastIndexOf('\n') + 1) : log;
                    ChatUtils.error("%s did not build: %s", file, last);
                    return;
                }
                PackRepository repo = mc.getResourcePackRepository();
                repo.reload();
                if (repo.addPack(PACK)) mc.options.updateResourcePacks(repo);
                else mc.reloadResourcePacks();
                ChatUtils.info("%s rebuilt -- reloading", file);
            });
        }, "BitClient vox watch");
        th.setDaemon(true);
        th.start();
    }
}
