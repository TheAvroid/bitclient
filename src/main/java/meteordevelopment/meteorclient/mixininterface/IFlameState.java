/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.mixininterface;

/** BitClient: a sprite animation that runs on the wall clock (mixin/FlameAnimationStateMixin; voxel/FlameClock). */
public interface IFlameState {
    void bitclient$markFlame();

    boolean bitclient$isFlame();

    void bitclient$clean();
}
