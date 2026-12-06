/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.mixininterface;

/** BitClient: an atlas holding wall-clock animations; one call a rendered frame steps + uploads only those. */
public interface IFlameAtlas {
    void bitclient$flameFrame();
}
