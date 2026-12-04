/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalXZ;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.utils.player.ChatUtils;

import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * /continue (user 2026-12-04: "when I type /stop, then /continue, it picks up where it left off"). /stop (and /cancel,
 * /forcecancel) first notes what it is ending; /continue starts that again:
 * <ul>
 * <li>A WALK -- /goto, /forward, /thisway, /find &lt;block&gt;, /goal + /path ... -- its goal is kept as it was (absolute
 *     coordinates), so /forward 1000, /stop, /continue still ends 1000 blocks from where you first typed it.</li>
 * <li>/mine, /mine log, /explore, /follow, /farm, /build, /tunnel ... -- the command is run again (a /mine with a count
 *     still counts what is in your bag).</li>
 * <li>/find meat, /kill &lt;mob&gt;, /craft &lt;item&gt; -- the hunt / the craft starts again.</li>
 * </ul>
 * What /continue resumes stays until the next /stop that ended something, so /stop + /continue can be used again and again.
 */
public final class ResumeJob {
    /** Baritone commands that start a job (the rest -- /sel, /waypoints, /set ... -- are not something to continue). */
    private static final Set<String> JOBS = Set.of("mine", "explore", "explorefilter", "follow", "farm", "build", "tunnel",
        "gotoblock", "schematica", "litematica", "come", "surface", "axis", "invert", "blacklist");

    private static Runnable lastRun;   // the last job a command started
    private static String lastLabel;
    private static Runnable saved;     // what the last /stop ended
    private static String savedLabel;

    private ResumeJob() {}

    /** A command started a job: how to start it again. */
    public static void started(String label, Runnable rerun) {
        lastRun = rerun;
        lastLabel = label;
    }

    /** A Baritone line ran from "/": noted if it starts a job. */
    public static void baritoneLine(String line, Consumer<String> exec) {
        String name = line.strip().split("\\s+")[0].toLowerCase(Locale.ROOT);
        if (JOBS.contains(name)) started("/" + line.strip(), () -> exec.accept(line));
    }

    /** /stop is about to end everything: note what was running. */
    public static void stopping() {
        try {
            Runnable r = null;
            String l = null;
            if (MeatFinder.running() || CraftBot.running()) {
                r = lastRun;
                l = lastLabel;
            } else {
                IBaritone b = BaritoneAPI.getProvider().getPrimaryBaritone();
                var cg = b.getCustomGoalProcess();
                if (cg.isActive() && cg.getGoal() != null) {
                    Goal g = cg.getGoal();
                    r = () -> BaritoneAPI.getProvider().getPrimaryBaritone().getCustomGoalProcess().setGoalAndPath(g);
                    l = describe(g);
                } else if (b.getMineProcess().isActive() || b.getExploreProcess().isActive() || b.getFollowProcess().isActive()
                    || b.getFarmProcess().isActive() || b.getBuilderProcess().isActive() || b.getGetToBlockProcess().isActive()) {
                    r = lastRun;
                    l = lastLabel;
                }
            }
            if (r != null) {
                saved = r;
                savedLabel = l;
            }
        } catch (Throwable t) {
            MeteorClient.LOG.warn("BitClient: /stop could not note the job for /continue", t);
        }
    }

    /** /continue. */
    public static void resume() {
        if (saved == null) {
            ChatUtils.info("%s", "Nothing to continue -- /continue picks up what /stop ended.");
            return;
        }
        ChatUtils.info("%s", "Continuing: " + savedLabel);
        try {
            saved.run();
        } catch (Throwable t) {
            MeteorClient.LOG.warn("BitClient: /continue failed", t);
            ChatUtils.info("%s", "Couldn't continue that.");
        }
    }

    private static String describe(Goal g) {
        if (g instanceof GoalXZ xz) return "heading to " + xz.getX() + ", " + xz.getZ();
        if (g instanceof GoalBlock gb) return "heading to " + gb.x + " " + gb.y + " " + gb.z;
        return "heading to " + g;
    }
}
