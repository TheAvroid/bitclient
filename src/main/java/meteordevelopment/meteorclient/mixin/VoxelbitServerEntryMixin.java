/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * BitClient, as VoxelbitWorldEntryMixin for the server list: no grey shade over a hovered server's icon, no play arrow
 * (the move up / down arrows stay -- they reorder the list).
 */
@Mixin(ServerSelectionList.OnlineServerEntry.class)
public abstract class VoxelbitServerEntryMixin {
    @WrapWithCondition(method = "extractContent", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;fill(IIIII)V"))
    private boolean bitclient$noGreyBox(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1, int color) {
        return color != -1601138544; // (only the hover shade -- vanilla's 0xA0909090)
    }

    @WrapWithCondition(method = "extractContent", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
    private boolean bitclient$noPlayArrow(GuiGraphicsExtractor graphics, RenderPipeline pipeline, Identifier sprite, int x, int y, int w, int h) {
        String path = sprite.getPath();
        return !(path.endsWith("/join") || path.endsWith("/join_highlighted"));
    }

    // NO SERVER NAME (user 2026-12-04: "remove the minecraft server text and only keep the servers motd on the multiplayer
    // list"): the name ("Minecraft Server" by default) is the method's only String text() call -- the MOTD lines are
    // FormattedCharSequence, the player count a Component -- so only it is dropped.
    @WrapWithCondition(method = "extractContent", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text(Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)V"))
    private boolean bitclient$noServerName(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font, String str, int x, int y, int color) {
        return false;
    }

    // PLAYER COUNT + SIGNAL BARS CENTRED in the pill (user 2026-12-04: "make this centered in the pill like the anarchy survival
    // text"): vanilla draws them on the name's line (count at y + 1, bars at y); both go down 11 -- level with the MOTD line
    // (y + 12), the pill's middle. getContentY() calls 3..8 of extractContent: the bars, the count, and the two hover boxes
    // for their tooltips (ping, player list) so the tooltips still show where they are drawn.
    @com.llamalad7.mixinextras.injector.ModifyExpressionValue(method = "extractContent", at = {
        @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/multiplayer/ServerSelectionList$OnlineServerEntry;getContentY()I", ordinal = 3),
        @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/multiplayer/ServerSelectionList$OnlineServerEntry;getContentY()I", ordinal = 4),
        @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/multiplayer/ServerSelectionList$OnlineServerEntry;getContentY()I", ordinal = 5),
        @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/multiplayer/ServerSelectionList$OnlineServerEntry;getContentY()I", ordinal = 6),
        @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/multiplayer/ServerSelectionList$OnlineServerEntry;getContentY()I", ordinal = 7),
        @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/multiplayer/ServerSelectionList$OnlineServerEntry;getContentY()I", ordinal = 8)
    })
    private int bitclient$statusCentred(int y) {
        return y + 11;
    }

    // The MOTD keeps whatever font the server sends (user 2026-12-02: "leave the text for the multiplayer motd whatever the
    // font is"): the modern-text switch pauses from the MOTD's line split until the icon after its two lines.
    @org.spongepowered.asm.mixin.injection.Inject(method = "extractContent", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Font;split(Lnet/minecraft/network/chat/FormattedText;I)Ljava/util/List;"))
    private void bitclient$motdIn(GuiGraphicsExtractor graphics, int mouseX, int mouseY, boolean hovered, float a, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        meteordevelopment.meteorclient.utils.render.VoxelbitText.pause(true);
    }

    @org.spongepowered.asm.mixin.injection.Inject(method = "extractContent", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/multiplayer/ServerSelectionList$OnlineServerEntry;extractIcon(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IILnet/minecraft/resources/Identifier;)V"))
    private void bitclient$motdOut(GuiGraphicsExtractor graphics, int mouseX, int mouseY, boolean hovered, float a, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        meteordevelopment.meteorclient.utils.render.VoxelbitText.pause(false);
    }

    @org.spongepowered.asm.mixin.injection.Inject(method = "extractContent", at = @At("RETURN"))
    private void bitclient$motdSafe(GuiGraphicsExtractor graphics, int mouseX, int mouseY, boolean hovered, float a, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        meteordevelopment.meteorclient.utils.render.VoxelbitText.pause(false);
    }
}
