/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package meteordevelopment.meteorclient.voxel;

import com.mojang.blaze3d.platform.NativeImage;
import meteordevelopment.meteorclient.MeteorClient;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.atlas.SpriteResourceLoader;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.resources.ResourceMetadata;
import net.minecraft.util.ARGB;

import java.io.InputStream;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * BitClient: EVERY BLOCK TEXTURE IN 10 CM VOXELS (user 2026-12-05: "retexture every block in the game to our 10x10 voxel
 * texture. remember this is only happening within bitclient"). As the block atlas loads, each block sprite -- from
 * whatever pack the user sees it from (Default HD, Fancy Crops, vanilla, mods) -- becomes 10 x 10 cells per frame, each
 * cell the alpha-weighted average colour of the pixels under it, drawn {@link #CELL} px a side (80 x 80 a frame: a
 * multiple of 16, so the atlas keeps all its mip levels). Cutout textures (alpha only 0 or 255) keep a cell where more
 * than half of it is covered; translucent ones (water, ice, stained glass) keep the cell's average alpha. Animated
 * sprites keep their frame layout and timing. bitclient's own voxel textures are already cells and left as they are.
 * Only while J says voxel ({@link VoxelTorchSwap#voxel}); J reloads the resources so the atlas follows it.
 */
public final class VoxelTextures {
    static final int CELLS = 10, CELL = 8;

    private VoxelTextures() {}

    /** The block atlas' sprite loader, voxelizing what it loads (others pass through). */
    public static SpriteResourceLoader wrap(SpriteResourceLoader base, Identifier atlas, Set<MetadataSectionType<?>> additional) {
        if (atlas.equals(net.minecraft.client.renderer.Sheets.CHEST_SHEET)) return chests(base);
        if (!atlas.equals(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS)) return base;
        return (id, resource) -> {
            if (!VoxelTorchSwap.voxel || id.getNamespace().equals("bitclient") || kept(id)) return base.loadSprite(id, resource);
            try {
                ResourceMetadata metadata = resource.metadata();
                Optional<AnimationMetadataSection> anim = metadata.getSection(AnimationMetadataSection.TYPE);
                Optional<TextureMetadataSection> texture = metadata.getSection(TextureMetadataSection.TYPE);
                List<MetadataSectionType.WithValue<?>> extra = metadata.getTypedSections(additional);
                NativeImage image;
                try (InputStream is = resource.open()) {
                    image = NativeImage.read(is);
                }
                if (image.format() != NativeImage.Format.RGBA) {
                    image.close();
                    return base.loadSprite(id, resource);
                }
                FrameSize frame = anim.isPresent() ? anim.get().calculateFrameSize(image.getWidth(), image.getHeight())
                    : new FrameSize(image.getWidth(), image.getHeight());
                if (frame.width() <= 0 || frame.height() <= 0 || image.getWidth() % frame.width() != 0 || image.getHeight() % frame.height() != 0) {
                    image.close();
                    return base.loadSprite(id, resource);
                }
                NativeImage cells = voxelize(image, frame.width(), frame.height());
                image.close();
                return new SpriteContents(id, new FrameSize(CELLS * CELL, CELLS * CELL), cells, anim, extra, texture);
            } catch (Exception e) {
                MeteorClient.LOG.warn("BitClient: could not voxelize the texture {} ({}), using it as it is", id, e.toString());
                return base.loadSprite(id, resource);
            }
        };
    }

    /** Textures left as the pack draws them: the REDSTONE TORCH (user 2026-12-05: "restore the original redstone torch
     *  texture ... but keep the ingame torch the same" -- its icon is these textures; the placed torch is bitclient's own). */
    static boolean kept(Identifier id) {
        String p = id.getPath();
        return id.getNamespace().equals("minecraft") && (p.equals("block/redstone_torch") || p.equals("block/redstone_torch_off"));
    }

    /** Dev (LiveCall): FANCY CROPS off (user 2026-12-05: "remove the fancy crops plugin") -- taken out of the pack list,
     *  saved to options.txt, resources reloaded. The zip stays in resourcepacks/. */
    public static void dropFancyCrops() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        var repo = mc.getResourcePackRepository();
        boolean removed = repo.removePack("file/Fancy Crops v1.4.zip");
        MeteorClient.LOG.info("BitClient: Fancy Crops {}", removed ? "turned off" : "was not on");
        if (removed) mc.options.updateResourcePacks(repo);
        else mc.reloadResourcePacks();
    }

    /** CHESTS IN 10 CM CELLS (user 2026-12-05: "the chest isnt made of voxels, make it made of 10cm voxels"): the chest
     *  sheet's sprites (entity/chest/*: normal, trapped, ender, christmas, copper, left / right halves) are entity-model
     *  texture layouts, not block faces -- each face of the chest model's boxes (lid, bottom, lock; ChestModel's layout,
     *  the halves of a double chest 15 wide) is repainted in cells of 1.6 model px (10 cm), drawn 5 px a model px (8 px a
     *  cell, 320 x 320 a sheet). Only while J says voxel. */
    static SpriteResourceLoader chests(SpriteResourceLoader base) {
        return (id, resource) -> {
            if (!VoxelTorchSwap.voxel || !id.getPath().startsWith("entity/chest/")) return base.loadSprite(id, resource);
            try {
                NativeImage image;
                try (InputStream is = resource.open()) {
                    image = NativeImage.read(is);
                }
                if (image.format() != NativeImage.Format.RGBA || image.getWidth() != image.getHeight() || image.getWidth() < 64) {
                    image.close();
                    return base.loadSprite(id, resource);
                }
                String p = id.getPath();
                NativeImage cells = chest(image, p.endsWith("_left") || p.endsWith("_right"));
                image.close();
                return new SpriteContents(id, new FrameSize(cells.getWidth(), cells.getHeight()), cells, Optional.empty(), List.of(), Optional.empty());
            } catch (Exception e) {
                MeteorClient.LOG.warn("BitClient: could not voxelize the chest {} ({}), using it as it is", id, e.toString());
                return base.loadSprite(id, resource);
            }
        };
    }

    static final int CHEST_PX = 5;   // output px a model px (64-px layout): 1.6 model px = 8 px

    static NativeImage chest(NativeImage src, boolean half) {
        double s = src.getWidth() / 64.0;
        int out = 64 * CHEST_PX;
        NativeImage dst = new NativeImage(out, out, true);
        for (int y = 0; y < out; y++)
            for (int x = 0; x < out; x++)
                dst.setPixel(x, y, src.getPixel(Math.min(src.getWidth() - 1, (int) (x * s / CHEST_PX)), Math.min(src.getHeight() - 1, (int) (y * s / CHEST_PX))));
        int w = half ? 15 : 14;
        box(src, dst, s, 0, 0, w, 5, 14);            // lid
        box(src, dst, s, 0, 19, w, 10, 14);          // bottom
        box(src, dst, s, 0, 0, half ? 1 : 2, 4, 1);  // lock (in the lid net's empty corner)
        // THE SEAM (user 2026-12-05: "the seem between the top and bottom portion of the chests are glitching/clipping"):
        // ChestModel's lid (y 9..14) and bottom (0..10) overlap 1 px, their sides coplanar there -- vanilla paints that strip
        // the same on both (the lid net's first side row = the bottom net's last), so it never shows; the cells made them
        // differ and they z-fought. The bottom's strip takes the lid's cells again.
        for (int r = 0; r < CHEST_PX; r++)
            for (int x = 0; x < (2 * 14 + 2 * w) * CHEST_PX; x++)
                dst.setPixel(x, 42 * CHEST_PX + r, dst.getPixel(x, 14 * CHEST_PX + r));
        return dst;
    }

    /** One box of an entity texture net (u, v; w x h x d): its six faces in 1.6-px cells. */
    static void box(NativeImage src, NativeImage dst, double s, int u, int v, int w, int h, int d) {
        cells(src, dst, s, u + d, v, w, d);
        cells(src, dst, s, u + d + w, v, w, d);
        cells(src, dst, s, u, v + d, d, h);
        cells(src, dst, s, u + d, v + d, w, h);
        cells(src, dst, s, u + d + w, v + d, d, h);
        cells(src, dst, s, u + 2 * d + w, v + d, w, h);
    }

    static void cells(NativeImage src, NativeImage dst, double s, double ru, double rv, double rw, double rh) {
        for (double cu = 0; cu < rw - 1e-6; cu += 1.6)
            for (double cv = 0; cv < rh - 1e-6; cv += 1.6) {
                double u0 = ru + cu, u1 = ru + Math.min(rw, cu + 1.6), v0 = rv + cv, v1 = rv + Math.min(rh, cv + 1.6);
                int sx0 = (int) Math.floor(u0 * s), sx1 = Math.max(sx0 + 1, (int) Math.ceil(u1 * s));
                int sy0 = (int) Math.floor(v0 * s), sy1 = Math.max(sy0 + 1, (int) Math.ceil(v1 * s));
                double r = 0, g = 0, b = 0, wsum = 0;
                int n = 0;
                for (int y = sy0; y < Math.min(sy1, src.getHeight()); y++)
                    for (int x = sx0; x < Math.min(sx1, src.getWidth()); x++) {
                        int p = src.getPixel(x, y);
                        double k = ARGB.alpha(p) / 255.0;
                        r += ARGB.red(p) * k; g += ARGB.green(p) * k; b += ARGB.blue(p) * k; wsum += k; n++;
                    }
                int colour = n > 0 && wsum / n > 0.5
                    ? ARGB.color(255, (int) Math.round(r / wsum), (int) Math.round(g / wsum), (int) Math.round(b / wsum)) : 0;
                for (int y = (int) Math.round(v0 * CHEST_PX); y < (int) Math.round(v1 * CHEST_PX); y++)
                    for (int x = (int) Math.round(u0 * CHEST_PX); x < (int) Math.round(u1 * CHEST_PX); x++)
                        dst.setPixel(x, y, colour);
            }
    }

    /** BREAKING CRACKS IN 10 CM CELLS (user 2026-12-05: "when breaking cubes, make the breaking patterns 10cm voxels as
     *  well"): the destroy stages are standalone textures (not the block atlas) -- TextureContentsVoxelMixin hands each
     *  load here; voxelized like the block textures while J says voxel. */
    public static net.minecraft.client.renderer.texture.TextureContents cracks(Identifier loc, net.minecraft.client.renderer.texture.TextureContents c) {
        if (!VoxelTorchSwap.voxel || c == null || !loc.getNamespace().equals("minecraft") || !loc.getPath().startsWith("textures/block/destroy_")) return c;
        NativeImage img = c.image();
        if (img == null || img.format() != NativeImage.Format.RGBA || img.getWidth() != img.getHeight()) return c;
        NativeImage cells = voxelize(img, img.getWidth(), img.getHeight());
        img.close();
        return new net.minecraft.client.renderer.texture.TextureContents(cells, c.metadata());
    }

    /** Dev (LiveCall): the running game's crack textures replaced by their voxel cells now (the mixin needs a restart). */
    public static void cracksLive() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        int n = 0;
        for (String stage : new String[] {"destroy_stage_", "destroy_oit_stage_"})
            for (int i = 0; i < 10; i++) {
                Identifier loc = Identifier.withDefaultNamespace("textures/block/" + stage + i + ".png");
                try {
                    var c = cracks(loc, net.minecraft.client.renderer.texture.TextureContents.load(mc.getResourceManager(), loc));
                    mc.getTextureManager().register(loc, new net.minecraft.client.renderer.texture.DynamicTexture(loc::toString, c.image()));
                    n++;
                } catch (Exception e) {
                    MeteorClient.LOG.warn("BitClient: crack {} ({})", loc, e.toString());
                }
            }
        MeteorClient.LOG.info("BitClient: {} crack textures as voxel cells", n);
    }

    /** Every frame (fw x fh, laid out in a grid) as 10 x 10 cells of CELL px. */
    static NativeImage voxelize(NativeImage src, int fw, int fh) {
        int cols = src.getWidth() / fw, rows = src.getHeight() / fh, out = CELLS * CELL;
        boolean translucent = false;
        for (int y = 0; y < src.getHeight() && !translucent; y++)
            for (int x = 0; x < src.getWidth(); x++) {
                int a = ARGB.alpha(src.getPixel(x, y));
                if (a > 8 && a < 247) { translucent = true; break; }
            }
        NativeImage dst = new NativeImage(cols * out, rows * out, false);
        for (int fr = 0; fr < rows; fr++)
            for (int fc = 0; fc < cols; fc++)
                for (int cy = 0; cy < CELLS; cy++)
                    for (int cx = 0; cx < CELLS; cx++) {
                        int x0 = fc * fw + cx * fw / CELLS, x1 = Math.max(x0 + 1, fc * fw + (cx + 1) * fw / CELLS);
                        int y0 = fr * fh + cy * fh / CELLS, y1 = Math.max(y0 + 1, fr * fh + (cy + 1) * fh / CELLS);
                        double r = 0, g = 0, b = 0, w = 0;
                        int n = 0;
                        for (int y = y0; y < y1; y++)
                            for (int x = x0; x < x1; x++) {
                                int p = src.getPixel(x, y);
                                double k = ARGB.alpha(p) / 255.0;
                                r += ARGB.red(p) * k; g += ARGB.green(p) * k; b += ARGB.blue(p) * k; w += k; n++;
                            }
                        double cover = w / n;
                        int alpha = translucent ? (int) Math.round(cover * 255) : cover > 0.5 ? 255 : 0;
                        int colour = w > 0 && alpha > 0
                            ? ARGB.color(alpha, (int) Math.round(r / w), (int) Math.round(g / w), (int) Math.round(b / w)) : 0;
                        for (int y = 0; y < CELL; y++)
                            for (int x = 0; x < CELL; x++)
                                dst.setPixel(fc * out + cx * CELL + x, fr * out + cy * CELL + y, colour);
                    }
        return dst;
    }
}
