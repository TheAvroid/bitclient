/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalComposite;
import baritone.api.pathing.goals.GoalNear;
import baritone.api.process.IBaritoneProcess;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * /farm, made whole (user 2026-12-04: "when typing /farm, it doesnt seem to be planting stand alone seeds. only plants
 * seeds if it harvests a wheat. also make /farm hoe land near water").
 * <ul>
 * <li>SEEDS TO THE HOTBAR: Baritone's FarmProcess plants only what is already in the hotbar (its allowInventory setting is
 *   off), so seeds carried in the bag were never planted -- only the ones a harvest dropped straight into the hotbar.
 *   While /farm runs, a plantable (wheat/beetroot/melon/pumpkin seeds, potato, carrot) is moved up from the bag whenever
 *   the hotbar has none.</li>
 * <li>TILLING: grass, dirt and path blocks within {@link #RADIUS} of where /farm started, with air above and water close
 *   enough to keep farmland wet (vanilla's rule: water within 4 across, level or one up), are hoed -- never more than
 *   the seeds you carry can fill (seeds minus the empty farmland already there), so a river bank is not ploughed for
 *   nothing. A temporary Baritone process (priority 5, above /farm, below the mob guard's 10): it walks within reach,
 *   looks, right-clicks with a hoe; /farm then plants what was made.</li>
 * <li>NEAREST FIRST (user 2026-12-04: "it seems to only till the land, just have it do the nearest course of action"):
 *   while /farm runs, tilling takes over only when its nearest spot is nearer than /farm's nearest job (a ripe crop to
 *   harvest, or empty farmland to plant while seeds are carried) -- so harvesting, planting and tilling interleave by
 *   distance instead of every spot being ploughed first.</li>
 * <li>PLANTING TOO (user 2026-12-04: "im typing /farm but its not planting these seeds here" -- empty farmland by the
 *   water): Baritone plants only from a spot where its look lands square on the top face, or by standing on the block,
 *   and gives up the whole farm when it can't path there. Empty farmland round the run's centre is now planted here like
 *   the tilling -- walk within reach, right-click with seeds (the kind growing next to it, else wheat) -- and goes on
 *   after Baritone's farm has stopped.</li>
 * </ul>
 */
public final class FarmHelp implements IBaritoneProcess {
    private static final FarmHelp INSTANCE = new FarmHelp();
    private static final int RADIUS = 16;       // how far from where /farm started land is tilled
    private static final int SCAN_EVERY = 20;   // ticks between scans
    private static final double REACH = 4.3;    // eye to the block's top
    private static final int TRIES = 6;         // hoe clicks on one block before it is left alone

    private static final Set<Item> PLANTABLE = Set.of(Items.WHEAT_SEEDS, Items.BEETROOT_SEEDS, Items.MELON_SEEDS,
        Items.PUMPKIN_SEEDS, Items.POTATO, Items.CARROT);
    private static final Set<Block> TILLABLE = Set.of(Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.DIRT_PATH);

    private static IBaritone registeredOn;
    private static boolean wasFarming;
    /** a /farm run, from its start until there is nothing left to till -- outlives Baritone's farm, which gives up at
     *  once ("Farm failed") on ground with nothing planted yet; when tilling ends with land made, /farm is started
     *  again to plant it */
    private static boolean session;
    private static int tilledSince, restarts, lastSeeds, lastOpen;
    private static final int MAX_RESTARTS = 30;
    private static BlockPos center;
    private static List<BlockPos> targets = List.of();
    private static final Map<BlockPos, Integer> tries = new HashMap<>();
    private static int scanTimer, seedTimer, useTimer;
    /** /farm's own jobs round the run's centre (ripe crops, empty farmland while seeds are carried), rescanned with the
     *  till scan and re-checked each tick */
    private static List<BlockPos> farmJobs = new ArrayList<>();
    /** tilling is nearer than /farm's nearest job (or /farm is not running) */
    private static boolean tillFirst = true;

    private FarmHelp() {}

    public static void tick() {
        if (farmJobs == null) farmJobs = new ArrayList<>();   // (a field added by a live swap starts out null)
        register();
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            targets = List.of();
            return;
        }
        boolean farming;
        try {
            farming = BaritoneAPI.getProvider().getPrimaryBaritone().getFarmProcess().isActive();
        } catch (Throwable t) {
            return;
        }
        if (farming && !session) {   // (a new /farm)
            session = true;
            farmSettings(true);
            center = mc.player.blockPosition();
            tries.clear();
            tilledSince = restarts = 0;
            jobStalls = lastJobCount = 0;
            scanTimer = 0;
        }
        wasFarming = farming;
        if (!session) return;

        clock++;
        if (seedTimer > 0) seedTimer--;
        else seedsToHotbar();
        if (useTimer > 0) useTimer--;

        if (--scanTimer <= 0) {
            scanTimer = SCAN_EVERY;
            targets = scan();
            farmJobs = scanFarmJobs();
            ripe = scanRipe();
        } else {
            if (!targets.isEmpty()) targets.removeIf(p -> !workable(p) || tries.getOrDefault(p, 0) >= TRIES);
            if (!ripe.isEmpty()) ripe.removeIf(p -> !harvestable(p) || tries.getOrDefault(p, 0) >= TRIES);
        }
        if (targets.isEmpty()) walking = false;
        // HARVEST FIRST (user 2026-12-05: "prirotize harvesting crops first, then plant right after a crop has been
        // harvested, then at the end [till/plant]"): planting empty farmland and tilling wait until nothing is ripe and
        // every harvested spot is replanted
        tillFirst = !harvesting();

        // Baritone's farm has stopped. Work left (ripe crops, or empty farmland and seeds): /farm again -- Baritone ends the
        // farm on ANY failed path while it drives, also one a helper started (the tilling here, the mob guard) and that
        // failed after /farm took the wheel again (user 2026-12-04: "im typing /farm and its ignoreing these" -- ripe wheat
        // in front, "Farm failed"); 3 restarts in a row with no less to do = it truly can't get there, left alone.
        // Else carry on tilling; with nothing left to till, start /farm again to plant what was made, or end the run.
        if (!farming && scanTimer == SCAN_EVERY) {
            int jobs = countFarmJobs();
            if (jobs > 0 && jobStalls < 3 && restarts < MAX_RESTARTS) {
                jobStalls = lastJobCount > 0 && jobs >= lastJobCount ? jobStalls + 1 : 0;
                lastJobCount = jobs;
                restarts++;
                MeteorClient.LOG.info("BitClient farm: /farm stopped with {} jobs left -- /farm again", jobs);
                restartFarm();
            } else if (targets.isEmpty() && !harvesting()) {   // (nothing left to till, plant or harvest here either: the run is over)
                if (jobs > 0) MeteorClient.LOG.info("BitClient farm: {} ripe crops left that /farm can't reach -- run ended", jobs);
                reset();
            }
        }
    }

    private static int jobStalls, lastJobCount;

    // --- NO DIGGING, NO TOOLS (user 2026-12-05: "when farming with /farm, dont have the bot dig at all to plant, prevent
    // this. also when harvesting, dont harvest with a tool, anything but a tool") ------------------------------------
    // For the run: Baritone's allowBreak off (its paths never break a block; crops are walked through, not broken, and
    // the farm's own harvesting doesn't read allowBreak) and its autoTool off (it no longer picks the pickaxe in slot 1
    // for a crop); both put back as they were when the run ends. And the moment the bot starts breaking something, a
    // tool in the hand is swapped for an empty hand, else seeds / a crop, else any other non-tool item.

    private static Boolean savedAllowBreak, savedAutoTool;

    private static void farmSettings(boolean on) {
        try {
            baritone.api.Settings s = BaritoneAPI.getSettings();
            if (on) {
                if (savedAllowBreak == null) {
                    savedAllowBreak = s.allowBreak.value;
                    savedAutoTool = s.autoTool.value;
                }
                s.allowBreak.value = false;
                s.autoTool.value = false;
            } else if (savedAllowBreak != null) {
                s.allowBreak.value = savedAllowBreak;
                s.autoTool.value = savedAutoTool;
                savedAllowBreak = savedAutoTool = null;
            }
        } catch (Throwable t) {
            MeteorClient.LOG.warn("BitClient farm: Baritone settings", t);
        }
    }

    /** /stop, left Alt or another bot job: the run ends here (and the settings go back). */
    public static void stop() {
        if (session) reset();
    }

    /** MultiPlayerGameModeMixin, startDestroyBlock (after Meteor's AutoTool): the bot harvesting holds no tool. */
    public static void beforeBreak() {
        if (!session || mc.player == null || !(botClicking() || breaking != null)) return;   // (Baritone's click, or this harvest's)
        noTool();
    }

    /** A tool in the hand swapped for an empty hand, else seeds / a crop, else any non-tool item. */
    private static void noTool() {
        if (!isTool(mc.player.getMainHandItem())) return;
        var inv = mc.player.getInventory();
        int slot = -1;
        for (int i = 0; i < 9 && slot < 0; i++) if (inv.getItem(i).isEmpty()) slot = i;
        for (int i = 0; i < 9 && slot < 0; i++) {
            ItemStack st = inv.getItem(i);
            if (PLANTABLE.contains(st.getItem()) || st.is(Items.WHEAT) || st.is(Items.BEETROOT) || st.is(Items.NETHER_WART)) slot = i;
        }
        for (int i = 0; i < 9 && slot < 0; i++) if (!isTool(inv.getItem(i))) slot = i;
        if (slot >= 0) InvUtils.swap(slot, false);
    }

    private static boolean isTool(ItemStack st) {
        return !st.isEmpty() && (st.isDamageableItem() || st.has(net.minecraft.core.component.DataComponents.TOOL));
    }

    private static boolean botClicking() {
        try {
            return BaritoneAPI.getProvider().getPrimaryBaritone().getInputOverrideHandler().isInputForcedDown(baritone.api.utils.input.Input.CLICK_LEFT);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void restartFarm() {
        try {
            BaritoneAPI.getProvider().getPrimaryBaritone().getFarmProcess().farm();
        } catch (Throwable t) {
            reset();
        }
    }

    /** /farm's jobs from the last scan that are still there. */
    private static int countFarmJobs() {
        int n = 0;
        for (BlockPos p : farmJobs) if (farmJob(p, false)) n++;   // (ripe crops: the farmland is planted here)
        return n;
    }

    private static void reset() {
        farmSettings(false);
        moveFrom = -1;
        walking = false;
        session = false;
        ripe = new ArrayList<>();
        replant.clear();
        breaking = null;
        targets = List.of();
        tries.clear();
        center = null;
    }

    /** A plantable up from the bag when the hotbar has none (Baritone's farm only looks in the hotbar). */
    private static void seedsToHotbar() {
        seedTimer = 10;
        if (mc.player.containerMenu != mc.player.inventoryMenu) return;
        if (InvUtils.findInHotbar(s -> farmlandSeed(s.getItem())).found()) return;
        FindItemResult bag = InvUtils.find(s -> farmlandSeed(s.getItem()));
        if (!bag.found() || bag.isHotbar()) return;
        queueMove(bag.slot(), freeHotbarSlot());   // (done once the bot stands still -- see queueMove)
    }

    /** A seed this helper plants on farmland (melon / pumpkin seeds are left to Baritone's farm). */
    private static boolean farmlandSeed(Item i) {
        return PLANTABLE.contains(i) && i != Items.MELON_SEEDS && i != Items.PUMPKIN_SEEDS;
    }

    /** An empty hotbar slot, else 7 (Baritone's own spare slot), never the one in hand. */
    private static int freeHotbarSlot() {
        int held = mc.player.getInventory().getSelectedSlot();
        for (int i = 0; i < 9; i++) if (i != held && mc.player.getInventory().getItem(i).isEmpty()) return i;
        return held == 7 ? 6 : 7;
    }

    private static String lastScan = "";

    /** One log line whenever what the scan sees changes. */
    private static void note(String what) {
        if (what.equals(lastScan)) return;
        lastScan = what;
        MeteorClient.LOG.info("BitClient farm: {}", what);
    }

    private static List<BlockPos> scan() {
        lastSeeds = lastOpen = 0;
        if (center == null) return List.of();
        boolean hoe = InvUtils.find(s -> s.is(ItemTags.HOES)).found();
        int seeds = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (PLANTABLE.contains(s.getItem())) seeds += s.getCount();
        }
        ItemStack held = mc.player.containerMenu.getCarried();   // (mid-move on the cursor: still carried -- else the scan saw "no seeds" and dropped its work)
        if (PLANTABLE.contains(held.getItem())) seeds += held.getCount();
        if (seeds <= 0) {
            note("no seeds -- nothing tilled");
            return List.of();
        }
        int open = 0;
        List<BlockPos> found = new ArrayList<>(), plant = new ArrayList<>();
        int top = Math.min(center.getY() + 6, mc.level.getMaxY()), bottom = Math.max(center.getY() - 6, mc.level.getMinY());
        for (BlockPos p : BlockPos.betweenClosed(center.getX() - RADIUS, bottom, center.getZ() - RADIUS, center.getX() + RADIUS, top, center.getZ() + RADIUS)) {
            var state = mc.level.getBlockState(p);
            if (state.is(Blocks.FARMLAND)) {
                if (mc.level.getBlockState(p.above()).isAir()) {
                    open++;
                    BlockPos q = p.immutable();
                    if (tries.getOrDefault(q, 0) < TRIES) plant.add(q);
                }
            } else if (hoe && TILLABLE.contains(state.getBlock())) {
                BlockPos q = p.immutable();
                if (tries.getOrDefault(q, 0) < TRIES && tillable(q)) found.add(q);
            }
        }
        lastSeeds = seeds;
        lastOpen = open;
        int budget = seeds - open;
        note("till scan round " + center.toShortString() + ": " + found.size() + " spots by water, " + seeds + " seeds, " + open + " empty farmland");
        BlockPos feet = mc.player.blockPosition();
        found.sort(Comparator.comparingDouble(p -> p.distSqr(feet)));
        plant.sort(Comparator.comparingDouble(p -> p.distSqr(feet)));
        List<BlockPos> out = new ArrayList<>(plant.subList(0, Math.min(seeds, plant.size())));   // (empty farmland: as many as there are seeds)
        if (budget > 0 && out.isEmpty()) out.addAll(found.subList(0, Math.min(budget, found.size())));   // (then new land, once that is planted)
        return out;
    }

    private static double dist(BlockPos p) {
        return Math.sqrt(mc.player.distanceToSqr(p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5));
    }

    private static boolean haveSeeds() {
        for (int i = 0; i < 36; i++) if (PLANTABLE.contains(mc.player.getInventory().getItem(i).getItem())) return true;
        return PLANTABLE.contains(mc.player.containerMenu.getCarried().getItem());
    }

    /** Ripe crops and empty farmland (when seeds are carried) in the till scan's box. */
    private static List<BlockPos> scanFarmJobs() {
        List<BlockPos> jobs = new ArrayList<>();
        if (center == null) return jobs;
        boolean seeds = haveSeeds();
        int top = Math.min(center.getY() + 6, mc.level.getMaxY()), bottom = Math.max(center.getY() - 6, mc.level.getMinY());
        for (BlockPos p : BlockPos.betweenClosed(center.getX() - RADIUS, bottom, center.getZ() - RADIUS, center.getX() + RADIUS, top, center.getZ() + RADIUS))
            if (farmJob(p, seeds)) jobs.add(p.immutable());
        return jobs;
    }

    /** Something /farm does here: harvest a ripe crop, or plant empty farmland. */
    private static boolean farmJob(BlockPos p, boolean seeds) {
        BlockState st = mc.level.getBlockState(p);
        Block b = st.getBlock();
        if (b == Blocks.FARMLAND) return seeds && mc.level.getBlockState(p.above()).isAir();
        if (b instanceof CropBlock crop) return crop.isMaxAge(st);
        if (b == Blocks.NETHER_WART) return st.getValue(NetherWartBlock.AGE) >= 3;
        if (b == Blocks.MELON || b == Blocks.PUMPKIN) return true;
        if (b == Blocks.SUGAR_CANE || b == Blocks.CACTUS) return mc.level.getBlockState(p.below()).is(b);
        if (b == Blocks.SWEET_BERRY_BUSH) return st.getValue(SweetBerryBushBlock.AGE) >= 2;
        if (b == Blocks.COCOA) return st.getValue(CocoaBlock.AGE) >= 2;
        return false;
    }

    /** Still to do: empty farmland to plant (seeds carried), or land to till. */
    private static boolean workable(BlockPos p) {
        if (mc.level.getBlockState(p).is(Blocks.FARMLAND)) return mc.level.getBlockState(p.above()).isAir() && haveSeeds();
        return tillable(p);
    }

    /** Hoe-able now and wet once tilled: air above, water within 4 across (level, or one up). */
    private static boolean tillable(BlockPos p) {
        if (!TILLABLE.contains(mc.level.getBlockState(p).getBlock())) return false;
        if (!mc.level.getBlockState(p.above()).isAir()) return false;
        for (BlockPos w : BlockPos.betweenClosed(p.offset(-4, 0, -4), p.offset(4, 1, 4)))
            if (mc.level.getFluidState(w).is(FluidTags.WATER)) return true;
        return false;
    }

    private static void register() {
        try {
            IBaritone b = BaritoneAPI.getProvider().getPrimaryBaritone();
            if (b == registeredOn) return;
            b.getPathingControlManager().registerProcess(INSTANCE);
            registeredOn = b;
        } catch (Throwable t) {
            // (Baritone not up yet: next tick)
        }
    }

    // --- IBaritoneProcess -------------------------------------------------------------------------------------------

    // --- HARVEST, REPLANT ------------------------------------------------------------------------------------------------
    // The bot's own harvest (user 2026-12-05, also: "the bot is still missing some crops that its supposed to harvest" --
    // Baritone's farm walks to whatever job is nearest and drops ripe crops whose path fails): every ripe crop within
    // HARVEST_RADIUS of where /farm started, nearest first, broken with no tool in the hand; the farmland / soul sand
    // under it replanted at once with the same crop -- from the bag, else from what the harvest dropped (walked over
    // first). Baritone's farm still runs underneath for what this doesn't do (bone meal, sweet berries, the rest of
    // the drops, anything further out).

    private static final int HARVEST_RADIUS = 32, HARVEST_UP = 8;
    private static List<BlockPos> ripe = new ArrayList<>();
    /** spots just harvested -> the seed they get back (farmland, or soul sand for nether wart) */
    private static final Map<BlockPos, Item> replant = new LinkedHashMap<>();
    private static BlockPos breaking;
    private static Item breakingSeed;
    private static int breakTicks;

    private static boolean harvesting() {
        if (ripe == null) ripe = new ArrayList<>();   // (a field added by a live swap starts out null)
        return !ripe.isEmpty() || !replant.isEmpty() || breaking != null;
    }

    private static List<BlockPos> scanRipe() {
        List<BlockPos> out = new ArrayList<>();
        if (center == null) return out;
        int top = Math.min(center.getY() + HARVEST_UP, mc.level.getMaxY()), bottom = Math.max(center.getY() - HARVEST_UP, mc.level.getMinY());
        for (BlockPos p : BlockPos.betweenClosed(center.getX() - HARVEST_RADIUS, bottom, center.getZ() - HARVEST_RADIUS,
            center.getX() + HARVEST_RADIUS, top, center.getZ() + HARVEST_RADIUS))
            if (harvestable(p) && tries.getOrDefault(p, 0) < TRIES) out.add(p.immutable());
        BlockPos feet = mc.player.blockPosition();
        out.sort(Comparator.comparingDouble(p -> p.distSqr(feet)));
        if (!out.isEmpty()) note(out.size() + " ripe to harvest within " + HARVEST_RADIUS + " of " + center.toShortString());
        return out;
    }

    /** Ripe and broken to harvest (sweet berries are picked by Baritone's farm; cane and cactus from their 2nd block). */
    private static boolean harvestable(BlockPos p) {
        BlockState st = mc.level.getBlockState(p);
        Block b = st.getBlock();
        if (b == Blocks.SUGAR_CANE || b == Blocks.CACTUS) return mc.level.getBlockState(p.below()).is(b) && !mc.level.getBlockState(p.below(2)).is(b);
        if (b == Blocks.SWEET_BERRY_BUSH || b == Blocks.FARMLAND) return false;
        return farmJob(p, false);
    }

    /** What the harvested crop is planted back with (null: nothing to replant -- melon, pumpkin, cane, cactus, cocoa). */
    private static Item seedFor(BlockState st) {
        if (st.is(Blocks.WHEAT)) return Items.WHEAT_SEEDS;
        if (st.is(Blocks.CARROTS)) return Items.CARROT;
        if (st.is(Blocks.POTATOES)) return Items.POTATO;
        if (st.is(Blocks.BEETROOTS)) return Items.BEETROOT_SEEDS;
        if (st.is(Blocks.NETHER_WART)) return Items.NETHER_WART;
        return null;
    }

    // ON THE MOVE (user 2026-12-05: "when farming the movement stutters. why? can you fix this?"): it used to walk to ONE
    // crop, stop (REQUEST_PAUSE) to break it, stop again to replant, then path anew to the next -- and the "nearest" was
    // picked afresh every tick, so the goal could flip between two crops and repath over and over. Now one path to all
    // the jobs still out of reach, and whatever comes within reach on the way is done without stopping (crops break
    // at once; one action a tick). It stands still only to break a slow block (melon, pumpkin, cocoa) or when all
    // that is left is in reach.
    private static int stallTicks;

    private static PathingCommand harvestTick(boolean calcFailed, boolean isSafeToCancel) {
        Vec3 eye = mc.player.getEyePosition();
        if (calcFailed) {   // (no path to any of them: the nearest few are given up)
            giveUpNearest("no path");
            return new PathingCommand(null, PathingCommandType.DEFER);
        }
        if (++stallTicks > 400) {   // (20 s and nothing done: the nearest few are given up)
            stallTicks = 0;
            giveUpNearest("20 s without getting there");
        }

        // a slow block being broken: kept at, standing still; gone = harvested
        if (breaking != null) {
            if (!harvestable(breaking)) {
                harvested(breaking, breakingSeed);
                breaking = null;
            } else if (++breakTicks > 200 || eye.distanceTo(Vec3.atCenterOf(breaking)) > REACH + 0.5) {
                giveUp(breaking, "couldn't break it");
                breaking = null;
            } else {
                noTool();
                BlockUtils.breakBlock(breaking, true);
                return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
            }
        }

        // replant spots still open; for each, the seed carried or its drop to fetch
        List<Goal> goals = new ArrayList<>();
        boolean inReachLeft = false;
        for (BlockPos r : new ArrayList<>(replant.keySet())) {
            Item seed = replant.get(r);
            BlockState soil = mc.level.getBlockState(r);
            boolean open = (seed == Items.NETHER_WART ? soil.is(Blocks.SOUL_SAND) : soil.is(Blocks.FARMLAND)) && mc.level.getBlockState(r.above()).isAir();
            if (!open || tries.getOrDefault(r, 0) >= TRIES) {
                replant.remove(r);   // (planted -- by this or by Baritone's farm -- or no longer plantable)
                continue;
            }
            Vec3 hit = new Vec3(r.getX() + 0.5, r.getY() + 1, r.getZ() + 0.5);
            if (InvUtils.find(st -> st.is(seed)).found()) {
                if (eye.distanceTo(hit) <= REACH) {
                    inReachLeft = true;
                    if (useTimer <= 0 && isSafeToCancel && cooled(r)) replantSeed(r, hit, seed);
                } else goals.add(new GoalNear(r.above(), 2));
                continue;
            }
            ItemEntity drop = null;   // (none carried: the harvest's own drop, walked over)
            double best = Double.MAX_VALUE;
            for (ItemEntity e : mc.level.getEntitiesOfClass(ItemEntity.class, new AABB(r).inflate(8), e -> e.getItem().is(seed))) {
                double d = e.distanceToSqr(mc.player);
                if (d < best) { best = d; drop = e; }
            }
            if (drop != null) goals.add(new baritone.api.pathing.goals.GoalBlock(drop.blockPosition()));
            else replant.remove(r);   // (no seed anywhere: left for the planting at the end)
        }

        // ripe crops: the ones in reach broken now (nearest first, one a tick), the rest walked to
        List<BlockPos> order = new ArrayList<>(ripe);
        order.sort(Comparator.comparingDouble(FarmHelp::dist));
        for (BlockPos c : order) {
            if (eye.distanceTo(Vec3.atCenterOf(c)) > REACH) {
                if (goals.size() < 16) goals.add(new GoalNear(c, 2));
                continue;
            }
            inReachLeft = true;
            if (useTimer > 0 || !isSafeToCancel) continue;
            BlockState st = mc.level.getBlockState(c);
            Item seed = seedFor(st);
            tries.merge(c, 1, Integer::sum);
            useTimer = 1;
            noTool();
            if (st.getDestroySpeed(mc.level, c) > 0) {   // (slow by hand: stand and break it)
                breaking = c;
                breakingSeed = seed;
                breakTicks = 0;
                BlockUtils.breakBlock(c, true);
                return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
            }
            Vec3 at = Vec3.atCenterOf(c);
            Rotations.rotate(Rotations.getYaw(at), Rotations.getPitch(at), () -> BlockUtils.breakBlock(c, true));
            harvested(c, seed);   // (instant: replanted next, on the way)
        }

        if (!goals.isEmpty()) return new PathingCommand(new GoalComposite(goals.toArray(Goal[]::new)), PathingCommandType.SET_GOAL_AND_PATH);
        return new PathingCommand(null, inReachLeft ? PathingCommandType.REQUEST_PAUSE : PathingCommandType.DEFER);
    }

    private static void harvested(BlockPos c, Item seed) {
        if (seed != null) replant.put(c.below(), seed);
        stallTicks = 0;
        MeteorClient.LOG.info("BitClient farm: harvested {}", c.toShortString());
    }

    private static void giveUpNearest(String why) {
        List<BlockPos> all = new ArrayList<>(ripe);
        all.addAll(replant.keySet());
        all.sort(Comparator.comparingDouble(FarmHelp::dist));
        for (BlockPos p : all.subList(0, Math.min(4, all.size()))) giveUp(p, why);
    }

    private static void giveUp(BlockPos p, String why) {
        MeteorClient.LOG.info("BitClient farm: {} left alone ({})", p.toShortString(), why);
        tries.put(p, TRIES);
        ripe.remove(p);
        replant.remove(p);
    }

    private static void replantSeed(BlockPos r, Vec3 hit, Item seed) {
        useTimer = 2;
        stallTicks = 0;
        FindItemResult f = InvUtils.find(s -> s.is(seed));
        if (f.isHotbar()) stamp(r);
        if (!f.isHotbar()) {   // (from the bag into the hotbar first -- standing still, see queueMove)
            queueMove(f.slot(), freeHotbarSlot());
            return;
        }
        InvUtils.swap(f.slot(), false);
        tries.merge(r, 1, Integer::sum);
        Rotations.rotate(Rotations.getYaw(hit), Rotations.getPitch(hit), () -> {
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, r, false));
            mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getMainHandItem().getInteractAnimation(), false);
            MeteorClient.LOG.info("BitClient farm: replanted {} at {}", seed, r.toShortString());
        });
    }

    @Override
    public boolean isActive() {
        if (session && movePending()) return true;   // (a bag -> hotbar move waiting for the bot to stand still)
        if (session && harvesting()) return true;
        // (once on its way it keeps the wheel until it gets there or Baritone finds no path -- user 2026-12-04: "its not
        //  planting these seeds here": handing back mid-walk let THIS walk's failed path reach /farm as its own, "Farm
        //  failed" every second, and the empty farmland was never planted)
        return !targets.isEmpty() && (tillFirst || walking);
    }

    /** a walk to till is under way (SET_GOAL_AND_PATH given, not there yet) */
    private static boolean walking;
    private static int walkTicks;

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        if (movePending()) return moveTick();
        if (harvesting()) return harvestTick(calcFailed, isSafeToCancel);
        if (calcFailed) {
            MeteorClient.LOG.info("BitClient farm: no path to {} spots to till -- left to /farm", targets.size());
            for (BlockPos p : targets) tries.put(p, TRIES);
            targets = List.of();
            walking = false;
            return new PathingCommand(null, PathingCommandType.DEFER);
        }
        if (walking && ++walkTicks > 400) {   // (20 s and not there: those spots are given up, like a failed path)
            MeteorClient.LOG.info("BitClient farm: 20 s without reaching the spots to till -- left to /farm");
            for (BlockPos p : targets.subList(0, Math.min(8, targets.size()))) tries.put(p, TRIES);
            targets = new ArrayList<>(targets.subList(Math.min(8, targets.size()), targets.size()));
            walking = false;
            return new PathingCommand(null, PathingCommandType.DEFER);
        }
        // (on the move, like the harvest: what is in reach is planted / hoed without stopping, one path to the rest)
        Vec3 eye = mc.player.getEyePosition();
        boolean acted = false, inReach = false;
        List<Goal> goals = new ArrayList<>();
        for (BlockPos p : targets) {
            Vec3 hit = new Vec3(p.getX() + 0.5, p.getY() + 1, p.getZ() + 0.5);
            if (eye.distanceTo(hit) > REACH) {
                if (goals.size() < 8) goals.add(new GoalNear(p.above(), 2));
                continue;
            }
            inReach = true;
            if (!acted && useTimer <= 0 && isSafeToCancel && cooled(p)) {
                acted = true;
                walkTicks = 0;
                stamp(p);
                if (mc.level.getBlockState(p).is(Blocks.FARMLAND)) plant(p, hit);
                else till(p, hit);
            }
        }
        if (goals.isEmpty()) {
            walking = false;
            return new PathingCommand(null, inReach ? PathingCommandType.REQUEST_PAUSE : PathingCommandType.DEFER);
        }
        if (!walking) walkTicks = 0;
        walking = true;
        return new PathingCommand(new GoalComposite(goals.toArray(Goal[]::new)), PathingCommandType.SET_GOAL_AND_PATH);
    }

    private static void plant(BlockPos p, Vec3 hit) {
        int slot = seedSlot(p);
        useTimer = 2;
        if (slot < 0) {   // (none in the hotbar yet: seedsToHotbar brings some up)
            seedTimer = 0;
            return;
        }
        InvUtils.swap(slot, false);
        tries.merge(p, 1, Integer::sum);
        Rotations.rotate(Rotations.getYaw(hit), Rotations.getPitch(hit), () -> {
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, p, false));
            if (tries.getOrDefault(p, 0) == 1) MeteorClient.LOG.info("BitClient farm: planted at {} {} {}", p.getX(), p.getY(), p.getZ());
            mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getMainHandItem().getInteractAnimation(), false);
        });
    }

    /** The hotbar slot of the seed for p: the kind growing next to it (a wheat field stays wheat), else wheat seeds, else
     *  any; never melon / pumpkin seeds (Baritone's own farm plants those). -1 = none in the hotbar. */
    private static int seedSlot(BlockPos p) {
        Item want = null;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockState n = mc.level.getBlockState(p.relative(d).above());
            Item i = n.is(Blocks.WHEAT) ? Items.WHEAT_SEEDS : n.is(Blocks.CARROTS) ? Items.CARROT : n.is(Blocks.POTATOES) ? Items.POTATO
                : n.is(Blocks.BEETROOTS) ? Items.BEETROOT_SEEDS : null;
            if (i != null) { want = i; break; }
        }
        int any = -1, wheat = -1;
        for (int i = 0; i < 9; i++) {
            Item it = mc.player.getInventory().getItem(i).getItem();
            if (!PLANTABLE.contains(it) || it == Items.MELON_SEEDS || it == Items.PUMPKIN_SEEDS) continue;
            if (it == want) return i;
            if (it == Items.WHEAT_SEEDS && wheat < 0) wheat = i;
            if (any < 0) any = i;
        }
        return wheat >= 0 ? wheat : any;
    }

    private static void till(BlockPos p, Vec3 hit) {
        FindItemResult hoe = InvUtils.find(s -> s.is(ItemTags.HOES));
        if (!hoe.found()) {
            targets = List.of();
            return;
        }
        useTimer = 2;
        if (!hoe.isHotbar()) {   // (from the bag into the hotbar first -- standing still, see queueMove)
            queueMove(hoe.slot(), freeHotbarSlot());
            return;
        }
        InvUtils.swap(hoe.slot(), false);
        tries.merge(p, 1, Integer::sum);
        Rotations.rotate(Rotations.getYaw(hit), Rotations.getPitch(hit), () -> {
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, p, false));
            if (tries.getOrDefault(p, 0) == 1) {
                tilledSince++;
                farmJobs.add(p);
                MeteorClient.LOG.info("BitClient farm: hoe at {} {} {}", p.getX(), p.getY(), p.getZ());
            }
            mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getMainHandItem().getInteractAnimation(), false);
        });
    }

    /** Temporary: /farm keeps its own state underneath and plants what was tilled. */
    @Override
    public boolean isTemporary() {
        return true;
    }

    @Override
    public void onLostControl() {
        // (/stop: cancelEverything -- the whole run ends)
        reset();
    }

    @Override
    public double priority() {
        return 5; // (above /farm, below the mob guard's 10)
    }

    @Override
    public String displayName0() {
        if (harvesting()) return "Harvesting (" + ripe.size() + " ripe, " + replant.size() + " to replant)";
        return "Planting / tilling by the water (" + targets.size() + " left)";
    }

    // --- INVENTORY MOVES ONLY STANDING STILL (user 2026-12-05: "when farming my movement is glitchy. fix this") --------
    // anarchy.ac's anticheat (Grim) refuses inventory clicks made while moving: a seed stack moved up from the bag on the
    // walk was put back by the server (seeds 5 -> 70 -> 6 -> 0 in the log), the scan then saw "no seeds" and dropped its
    // work, Baritone's farm took the wheel, this took it back -> the path cancelled and recomputed over and over. Now a
    // move is QUEUED: this process pauses the walk, waits until the bot stands still (2 ticks, at most 2 s), moves the
    // stack, and lets the walk go on. Also: a spot planted / replanted / hoed is not tried again for 0.5 s -- the
    // server's answer takes a few ticks, and the same seed was being used on one spot up to 6 times in a row.

    private static int moveFrom = -1, moveTo, moveWait, stillFor;
    private static int clock;
    private static Map<BlockPos, Integer> useStamps;   // (read through useStamps(): a live swap never runs a new static's initializer)

    private static Map<BlockPos, Integer> useStamps() {
        if (useStamps == null) useStamps = new HashMap<>();
        return useStamps;
    }

    private static void queueMove(int from, int to) {
        if (moveFrom >= 0) return;
        moveFrom = from;
        moveTo = to;
        moveWait = 0;
        stillFor = 0;
    }

    private static boolean movePending() {
        return moveFrom >= 0;
    }

    private static PathingCommand moveTick() {
        Vec3 v = mc.player.getDeltaMovement();
        boolean still = mc.player.onGround() && v.x * v.x + v.z * v.z < 1.0E-4;
        stillFor = still ? stillFor + 1 : 0;
        if (stillFor >= 2 || ++moveWait > 40) {
            var inv = mc.player.getInventory();
            if (mc.player.containerMenu == mc.player.inventoryMenu && mc.player.containerMenu.getCarried().isEmpty()
                && moveFrom < 36 && !inv.getItem(moveFrom).isEmpty()) {
                InvUtils.move().from(moveFrom).toHotbar(moveTo);
                MeteorClient.LOG.info("BitClient farm: {} moved up from the bag, standing still ({} ticks)", inv.getItem(moveTo).getItem(), moveWait);
            }
            moveFrom = -1;
            useTimer = Math.max(useTimer, 1);
        }
        return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
    }

    private static boolean cooled(BlockPos p) {
        Integer t = useStamps().get(p);
        return t == null || clock - t >= 10;
    }

    private static void stamp(BlockPos p) {
        Map<BlockPos, Integer> m = useStamps();
        if (m.size() > 512) m.clear();
        m.put(p, clock);
    }

    /** A /farm run is going (the Auto Farm module watches this). */
    public static boolean running() {
        return session;
    }
}
