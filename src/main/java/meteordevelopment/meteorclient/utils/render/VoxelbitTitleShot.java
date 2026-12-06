/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.utils.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

import java.nio.file.Path;

/**
 * BitClient dev capture: launched with {@code -Dbitclient.titleShot=<file.png>}, the game opens with a hidden window
 * (VoxelbitShotWindowMixin), waits on the title screen until its fade-in is done, writes the frame to that file and quits.
 * Off (and free) otherwise.
 */
public final class VoxelbitTitleShot {
    public static final String PATH = System.getProperty("bitclient.titleShot");
    public static final boolean ACTIVE = PATH != null && !PATH.isBlank();

    private static long firstTitleNanos;
    private static boolean taken;

    private static boolean loadingTaken;

    private VoxelbitTitleShot() {}

    /** Called each loading-screen frame: one shot of it (Mojang's screen + the pill bar, MojangPillBar) once the bar is past 40 %. */
    public static void onLoadingFrame(float progress) {
        if (!ACTIVE || loadingTaken || progress < 0.4f) return;
        loadingTaken = true;
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), img -> write(img, PATH.replace(".png", " loading.png"))));
    }

    /**
     * WORLD MODE ({@code -Dbitclient.worldShot=1} with titleShot): instead of the menus, a throwaway superflat creative
     * world in the test copy (never the user's saves); a cow, a calf, chickens (a rooster, a hen, a chick) summoned in front of the camera, the stone pickaxe in hand (NoAI,
     * so they hold still), a shot; a step back and a second shot; quit.
     */
    public static final boolean WORLD = ACTIVE && System.getProperty("bitclient.worldShot") != null;
    private static int worldFrames, worldStep;
    /** -Dbitclient.worldHold=N: stay N s in the world (survival, after the "closer" setup) so remote-command tests can run. */
    private static final long HOLD_MS = Long.getLong("bitclient.worldHold", 0L) * 1000L;
    private static long holdUntil;

    private static void server(String command) {
        Minecraft mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        if (server == null || mc.player == null) return;
        var uuid = mc.player.getUUID();
        server.execute(() -> {
            var sp = server.getPlayerList().getPlayer(uuid);
            if (sp != null) server.getCommands().performPrefixedCommand(sp.createCommandSourceStack(), command);
        });
    }

    /** Every frame (GuiRendererMixin) in world mode: steps through the scene. */
    public static void onWorldFrame() {
        if (!WORLD) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || (mc.gui.screen() != null && !(mc.gui.screen() instanceof meteordevelopment.meteorclient.voxel.HandItemScreen) && !(mc.gui.screen() instanceof net.minecraft.client.gui.screens.PauseScreen) && !(mc.gui.screen() instanceof net.minecraft.client.gui.screens.DeathScreen))) return;
        worldFrames++;
        switch (worldStep) {
            case 0 -> { if (worldFrames > 60) { worldStep++; worldFrames = 0;
                server("time set 6000");
                server("tp @s ~ ~ ~ 0 18");
                server("summon cow ~-1.5 ~ ~9 {NoAI:1b,Rotation:[90f,0f]}");   // (vanilla cow again)
                server("summon cow ~3.5 ~ ~6.5 {NoAI:1b,Age:-24000,Rotation:[-120f,0f]}");
                server("summon chicken ~-0.8 ~ ~3.4 {NoAI:1b,Rotation:[60f,0f],UUID:[I;1,2,3,4]}");   // (a rooster: UUID low bits 00)
                server("summon chicken ~0.6 ~ ~3.2 {NoAI:1b,Rotation:[-150f,0f],UUID:[I;1,2,3,5]}");  // (a hen)
                server("summon chicken ~0.1 ~ ~2.4 {NoAI:1b,Age:-24000,Rotation:[100f,0f]}");          // (a chick)
                server("item replace entity @s weapon.mainhand with stone_pickaxe");
                server("summon chicken ~1.5 ~ ~4.2 {NoAI:1b,Rotation:[200f,0f]}");
                server("summon chicken ~-2.4 ~ ~4.4 {NoAI:1b,Rotation:[30f,0f]}");
                server("summon cow ~7 ~ ~16");
                server("summon cod ~-3.5 ~1.2 ~5 {NoAI:1b,Rotation:[90f,0f]}");
                server("summon salmon ~4.5 ~1.2 ~11 {NoAI:1b,Rotation:[60f,0f]}");
                server("summon bee ~0.9 ~1.1 ~2.0 {NoAI:1b,Rotation:[120f,0f]}");    // (voxelbit's bee, 12-04)
                server("summon bee ~-1.1 ~1.5 ~2.6 {NoAI:1b,Rotation:[-60f,0f]}");
                server("summon fox ~2.2 ~ ~3.6 {NoAI:1b,Type:\"red\",Rotation:[150f,0f]}");    // (12-05: voxelbit's red + arctic fox)
                server("summon fox ~-1.8 ~ ~2.8 {NoAI:1b,Type:\"snow\",Rotation:[-140f,0f]}");
                // (spruce leaves, 12-05: a near clump with an enclosed middle + a far one past VoxelLeafLod.NEAR -- the leaf LOD meshes)
                server("fill ~5 ~ ~10 ~9 ~4 ~14 spruce_leaves[persistent=true]");
                server("fill ~-24 ~ ~38 ~-14 ~7 ~48 spruce_leaves[persistent=true]");
                // (12-05: voxel plants -- near: grass, fern, berry bush ages 0-3 on grass; far ones past PLANT_NEAR)
                server("fill ~-5 ~-1 ~4 ~-2 ~-1 ~9 grass_block");
                server("fill ~-5 ~ ~4 ~-5 ~ ~9 short_grass");
                server("fill ~-4 ~ ~4 ~-4 ~ ~9 fern");
                server("setblock ~-3 ~ ~4 sweet_berry_bush[age=0]");
                server("setblock ~-3 ~ ~5 sweet_berry_bush[age=1]");
                server("setblock ~-3 ~ ~6 sweet_berry_bush[age=2]");
                server("setblock ~-3 ~ ~7 sweet_berry_bush[age=3]");
                server("setblock ~-3 ~ ~8 large_fern[half=lower]");
                server("setblock ~-3 ~1 ~8 large_fern[half=upper]");
                server("setblock ~-2 ~-1 ~9 water");   // (sugar cane, 3 high, its water beside the ground under it)
                server("fill ~-2 ~ ~8 ~-2 ~2 ~8 sugar_cane");
                server("setblock ~-2 ~ ~4 brown_mushroom");
                server("setblock ~-2 ~ ~5 red_mushroom");
                server("fill ~2 ~-1 ~24 ~6 ~-1 ~28 grass_block");
                server("fill ~2 ~ ~24 ~6 ~ ~26 short_grass");
                server("fill ~2 ~ ~27 ~6 ~ ~28 sweet_berry_bush[age=3]");
                // (12-05: every block texture as voxel cells -- a row of kinds: solid, ore, cutout glass, translucent, animated)
                String[] row = {"stone", "oak_planks", "diamond_ore", "glass", "red_stained_glass", "ice", "magma_block", "bricks", "oak_log"};
                for (int i = 0; i < row.length; i++) server("setblock ~" + (4 - i) + " ~ ~6 " + row[i]);
                // (12-05: every crop at every age on farmland, flowers, rails -- the generic voxel models, VoxelModelSwap)
                server("fill ~-6 ~-1 ~16 ~1 ~-1 ~20 farmland[moisture=7]");
                for (int i = 0; i < 8; i++) {
                    server("setblock ~" + (-6 + i) + " ~ ~16 carrots[age=" + i + "]");
                    server("setblock ~" + (-6 + i) + " ~ ~17 wheat[age=" + i + "]");
                    server("setblock ~" + (-6 + i) + " ~ ~18 potatoes[age=" + i + "]");
                    server("setblock ~" + (-6 + i) + " ~ ~20 melon_stem[age=" + i + "]");
                }
                for (int i = 0; i < 4; i++) server("setblock ~" + (-6 + i) + " ~ ~19 beetroots[age=" + i + "]");
                for (int i = 0; i < 3; i++) server("setblock ~" + (-2 + i) + " ~ ~19 torchflower_crop[age=" + i + "]");
                String[] flowers = {"poppy", "dandelion", "cornflower", "allium", "red_tulip", "oxeye_daisy", "oak_sapling", "lily_of_the_valley"};
                for (int i = 0; i < flowers.length; i++) server("setblock ~" + (-6 + i) + " ~ ~21 " + flowers[i]);
                String[] rails = {"rail", "rail[shape=north_east]", "powered_rail[powered=true]", "detector_rail", "activator_rail"};
                for (int i = 0; i < rails.length; i++) server("setblock ~" + (-6 + i) + " ~ ~22 " + rails[i]);
                server("setblock ~0 ~ ~23 stone");
                server("setblock ~0 ~ ~22 rail[shape=ascending_south]");
                // (12-05: chests in 10 cm cells + the bed on the 10 cm grid)
                server("setblock ~3 ~ ~8 chest[facing=south]");
                server("setblock ~2 ~ ~8 ender_chest[facing=south]");
                server("setblock ~1 ~ ~8 chest[facing=south,type=left]");
                server("setblock ~0 ~ ~8 chest[facing=south,type=right]");
                server("setblock ~-1 ~ ~9 red_bed[part=head,facing=south]");
                server("setblock ~-1 ~ ~8 red_bed[part=foot,facing=south]");
                server("fill ~0 ~ ~7 ~3 ~ ~7 oak_fence");   // (12-05: fences + a gate on the 10 cm grid)
                server("setblock ~4 ~ ~7 oak_fence_gate[facing=south]");
                server("setblock ~-2 ~ ~10 poppy");      // (12-05: voxelbit's red flower -- the game's paintbrush)
                server("setblock ~-3 ~ ~10 red_tulip");
            } }
            case 1 -> { if (worldFrames == 100) meteordevelopment.meteorclient.utils.player.ChatUtils.info("titleshot: the chat prefix");
                if (worldFrames == 100) mc.level.destroyBlockProgress(4242, mc.player.blockPosition().offset(4, 0, 6), 7);   // (12-05: the voxel cracks, on the stone of the block row)   // (shows the [bitclient] prefix in the shots)
                if (worldFrames > 150) { worldStep++; worldFrames = 0; shot(" animals"); server("tp @s ~-2 ~1.2 ~13.5 0 38"); } }   // (then the crop field)
            case 2 -> { if (worldFrames == 80) shot(" crops");
                if (worldFrames == 90) server("tp @s ~3.5 ~0.2 ~-2.5 180 35");   // (12-05: chests, ender chest, bed, cracks -- from the south)
                if (worldFrames == 170) shot(" chests");
                if (worldFrames > 200) { worldStep++; worldFrames = 0; holdUntil = System.currentTimeMillis() + HOLD_MS; server("tp @s ~-1.5 ~-1.4 ~-11 0 18"); server("tp @s ~ ~ ~-3 0 30");
                if (mc.getConnection() != null) mc.getConnection().sendCommand("survival"); } }   // (GamemodeShortcuts check)
            case 3 -> { if (worldFrames > 60 && System.currentTimeMillis() >= holdUntil) { worldStep++; worldFrames = 0; pendingShot = " closer"; // (after the GUI: Meteor + Xaero HUD layers in the shot)
                meteordevelopment.meteorclient.MeteorClient.LOG.info("BitClient titleshot: game mode after /survival = {}", mc.gameMode == null ? "?" : mc.gameMode.getPlayerMode());
                if (mc.getConnection() != null) mc.getConnection().sendCommand("creative");
                mc.execute(() -> mc.gui.setScreen(new meteordevelopment.meteorclient.voxel.HandItemScreen(meteordevelopment.meteorclient.gui.GuiThemes.get()))); } }
            case 4 -> { if (worldFrames > 40) { worldStep++; worldFrames = 0;
                var sc = mc.gui.screen();
                meteordevelopment.meteorclient.MeteorClient.LOG.info("BitClient titleshot: hand panel screen = {} anim = {}", sc == null ? "null" : sc.getClass().getName(),
                    sc instanceof meteordevelopment.meteorclient.gui.WidgetScreen w ? w.animProgress : -1);
                pendingShot = " hand panel"; } }
            case 5 -> { if (worldFrames > 30) { worldStep++; worldFrames = 0;   // (the Esc game menu -- 25% smaller since 12-02)
                mc.execute(() -> mc.gui.setScreen(new net.minecraft.client.gui.screens.PauseScreen(true))); } }
            case 6 -> { if (worldFrames > 40) { worldStep++; worldFrames = 0; pendingShot = " pause menu"; } }
            case 7 -> { if (worldFrames > 30) { worldStep++; worldFrames = 0;   // (the death screen + its DEATH WAYPOINT box -- 12-02)
                mc.execute(() -> mc.gui.setScreen(new net.minecraft.client.gui.screens.DeathScreen(net.minecraft.network.chat.Component.literal("Steve fell from a high place"), false, mc.player))); } }
            case 8 -> { if (worldFrames > 60) { worldStep++; worldFrames = 0; pendingShot = " death screen"; } }
            case 9 -> { if (worldFrames > 30) { worldStep++; mc.execute(() -> { mc.disconnectFromWorld(net.minecraft.client.multiplayer.ClientLevel.DEFAULT_QUIT_MESSAGE); mc.stop(); }); } }
            default -> {}
        }
    }

    private static String pendingShot;

    /** End of the GUI pass (GuiRendererMixin), after Meteor's own GUI is drawn -- a shot of a Meteor screen (WidgetScreen). */
    public static void afterGui() {
        if (pendingShot == null) return;
        String suffix = pendingShot;
        pendingShot = null;
        Minecraft mc = Minecraft.getInstance();
        Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), img -> write(img, PATH.replace(".png", suffix + ".png")));
    }

    private static void shot(String suffix) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), img -> write(img, PATH.replace(".png", suffix + ".png"))));
    }

    private static void createTestWorld() {
        Minecraft mc = Minecraft.getInstance();
        var settings = new net.minecraft.world.level.LevelSettings("bitclient-test", net.minecraft.world.level.GameType.CREATIVE,
            net.minecraft.world.level.LevelSettings.DifficultySettings.DEFAULT, true, net.minecraft.world.level.WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel("bitclient-test-" + System.currentTimeMillis(), settings,
            new net.minecraft.world.level.levelgen.WorldOptions(1234L, false, false),
            net.minecraft.world.level.levelgen.presets.WorldPresets::createTestWorldDimensions, mc.gui.screen());
    }

    /** Called each title-screen frame (after the BitClient pass). */
    public static void onTitleFrame() {
        if (!ACTIVE || taken) return;
        if (WORLD) {
            if (firstTitleNanos == 0) firstTitleNanos = System.nanoTime();
            if (System.nanoTime() - firstTitleNanos < 3_000_000_000L) return;
            taken = true;
            createTestWorld();
            return;
        }
        long now = System.nanoTime();
        if (firstTitleNanos == 0) firstTitleNanos = now;
        // OPTIONS focused from 3.5 s, so the shot shows a circle's hover look (LED fill + its name under it)
        if (now - firstTitleNanos > 3_500_000_000L && Minecraft.getInstance().gui.screen() instanceof net.minecraft.client.gui.screens.TitleScreen t && t.getFocused() == null) {
            for (var c : t.children())
                if (c instanceof net.minecraft.client.gui.components.AbstractButton b && "menu.options".equals(VoxelbitTitleScreen.key(b))) t.setFocused(b);
        }
        if (now - firstTitleNanos < 5_000_000_000L) return; // (the widgets' 2 s fade-in, then the LEDs running)
        taken = true;

        Minecraft mc = Minecraft.getInstance();
        net.minecraft.client.gui.screens.Screen title = mc.gui.screen();
        // Next tick, before that frame draws: the main target still holds this whole frame. Then each menu in turn
        // (opened from the title, as a player would), 2 s to settle, its own shot; then quit.
        java.util.List<java.util.Map.Entry<String, java.util.function.Supplier<net.minecraft.client.gui.screens.Screen>>> menus = java.util.List.of(
            java.util.Map.entry("options", () -> new net.minecraft.client.gui.screens.options.OptionsScreen(title, mc.options)),
            java.util.Map.entry("sounds", () -> new net.minecraft.client.gui.screens.options.SoundOptionsScreen(title, mc.options)),
            java.util.Map.entry("singleplayer", () -> new net.minecraft.client.gui.screens.worldselection.SelectWorldScreen(title)),
            java.util.Map.entry("multiplayer", () -> new net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen(title)),
            java.util.Map.entry("message", () -> new net.minecraft.client.gui.screens.GenericMessageScreen(net.minecraft.network.chat.Component.translatable("selectWorld.resource_load"))),
            java.util.Map.entry("terrain", () -> new net.minecraft.client.gui.screens.LevelLoadingScreen(new net.minecraft.client.multiplayer.LevelLoadTracker(), net.minecraft.client.gui.screens.LevelLoadingScreen.Reason.OTHER))
        );
        mc.execute(() -> Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> {
            write(image, PATH);
            Thread t = new Thread(() -> {
                for (var menu : menus) {
                    mc.execute(() -> mc.gui.setScreen(menu.getValue().get()));
                    try { Thread.sleep(2500); } catch (InterruptedException ignored) {}
                    java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
                    mc.execute(() -> Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), img -> {
                        write(img, PATH.replace(".png", " " + menu.getKey() + ".png"));
                        done.countDown();
                    }));
                    try { done.await(10, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                }
                mc.execute(mc::stop);
            }, "BitClient shot");
            t.setDaemon(true);
            t.start();
        }));
    }

    private static void write(com.mojang.blaze3d.platform.NativeImage image, String path) {
        try {
            image.writeToFile(Path.of(path));
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            image.close();
        }
    }
}
