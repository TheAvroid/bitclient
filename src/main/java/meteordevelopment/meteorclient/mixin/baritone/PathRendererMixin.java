/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.mixin.baritone;

import baritone.utils.PathRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * NO FLICKERING SEARCH LINES (user 2026-12-05: "it will search relentlessly different paths but find nothing even while at
 * the same time its going in a straight path towards the goal"): while Baritone works out the NEXT leg in the background
 * it drew that search live -- its best path so far (blue) and the last move it weighed (cyan), new every frame as the
 * search sweeps round -- over the path the bot was calmly walking. Those two are no longer drawn; the path being walked
 * (red), the next leg once found (magenta) and the goal are drawn as before. (require = 0: a Baritone build without this
 * method just keeps drawing them.)
 */
@Mixin(value = PathRenderer.class, remap = false)
public abstract class PathRendererMixin {
    @Inject(method = "a(Lbaritone/api/event/events/RenderEvent;Lbaritone/api/utils/IPlayerContext;Lbaritone/pathing/calc/AbstractNodeCostSearch;)V",
        at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private static void bitclient$noSearchLines(CallbackInfo ci) {
        ci.cancel();
    }
}
