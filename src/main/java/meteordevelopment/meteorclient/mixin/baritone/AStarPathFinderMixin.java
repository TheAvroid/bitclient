/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.mixin.baritone;

import baritone.pathing.calc.AStarPathFinder;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.Moves;
import baritone.utils.pathing.MutableMoveResult;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import meteordevelopment.meteorclient.voxel.TunnelMining;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Every move Baritone's A* weighs goes through Moves.apply here -- after it, TunnelMining may rule the move out (straight
 * tunnels and shafts only while /mine digs underground: no diagonals, no stair steps).
 */
@Mixin(value = AStarPathFinder.class, remap = false)
public abstract class AStarPathFinderMixin {
    @WrapOperation(method = "a(JJ)Ljava/util/Optional;", remap = false, require = 0, at = @At(value = "INVOKE", remap = false,
        target = "Lbaritone/pathing/movement/Moves;a(Lbaritone/pathing/movement/CalculationContext;IIILbaritone/utils/pathing/MutableMoveResult;)V"))
    private void bitclient$straightTunnels(Moves move, CalculationContext ctx, int x, int y, int z, MutableMoveResult res, Operation<Void> original) {
        original.call(move, ctx, x, y, z, res);
        TunnelMining.straightOnly(x, y, z, res);
    }
}
