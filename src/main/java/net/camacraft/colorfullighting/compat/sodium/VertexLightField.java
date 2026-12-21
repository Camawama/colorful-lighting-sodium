package net.camacraft.colorfullighting.compat.sodium;

import me.jellysquid.mods.sodium.client.model.light.data.LightDataAccess;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/**
 * The light at a vertex taken from the light field round it: trilinear between the centres of the eight cells round the
 * point, colour and sky alike, cells holding a full opaque block left out (2.14.11 for crossed planes, 2.14.12 for every
 * quad Embeddium lights flat). A quad that lies on or parallel to a block face is read half a block out along its face, as
 * smooth lighting reads the cells in front of a face, so a face never takes light from behind itself; a crossed plane is
 * read at the vertex. The value is a function of the point alone, so two blocks' quads that meet at a point light it the
 * same: no seam where a door's halves, two ladders or two panes meet.
 * <p>
 * One per light pipeline (each chunk-build thread has its own): the 27 cells round the block being drawn are read once
 * per block and kept until the pipeline is reset for the next section or the next block.
 */
public final class VertexLightField {
    /** {@code -Dcolorfullighting.plantLightField=false}: crossed planes on AO models keep the face-based light (2.14.11). */
    public static final boolean PLANTS = !"false".equals(System.getProperty("colorfullighting.plantLightField"));
    /** {@code -Dcolorfullighting.flatLightField=false}: quads of models without ambient occlusion keep one light each (2.14.12). */
    public static final boolean FLAT = !"false".equals(System.getProperty("colorfullighting.flatLightField"));

    /** No cell round the point can hold light. */
    public static final int NONE = 0x80000000;

    private long origin = Long.MIN_VALUE;
    /** A bit a cell: read since the origin was set; and: holds a full opaque block. */
    private int known, solid;
    /** The cells' light in Colorful Lighting's packed form (sky, red, green, blue), by (dx + 1) + (dy + 1) * 3 + (dz + 1) * 9. */
    private final int[] light = new int[27];

    /** Forgets the cells (a new section is being built: the light may have changed since). */
    public void reset() {
        origin = Long.MIN_VALUE;
        known = 0;
    }

    /**
     * The packed light (no face bits) at the point {@code (vx, vy, vz)} of the block at {@code pos} (block space, held to
     * 0..1), read half a block out along {@code face} where it isn't null, or {@link #NONE}.
     */
    public int sample(LightDataAccess cache, ColoredLightEngine engine, ColoredLightEngine.SectionCursor cursor, BlockPos pos,
                      float vx, float vy, float vz, Direction face) {
        long key = pos.asLong();
        if (key != origin) {
            origin = key;
            known = 0;
            solid = 0;
        }
        // the point in cell-centre coordinates relative to the block: -1..1
        float fx = clamp01(vx) - 0.5F, fy = clamp01(vy) - 0.5F, fz = clamp01(vz) - 0.5F;
        if (face != null) {
            fx += 0.5F * face.getStepX();
            fy += 0.5F * face.getStepY();
            fz += 0.5F * face.getStepZ();
        }
        int x0 = floorCell(fx), y0 = floorCell(fy), z0 = floorCell(fz);
        float tx = fx - x0, ty = fy - y0, tz = fz - z0;
        float sw = 0, sr = 0, sg = 0, sb = 0, ss = 0;
        for (int c = 0; c < 8; c++) {
            int dx = c & 1, dy = (c >> 1) & 1, dz = (c >> 2) & 1;
            float w = (dx == 0 ? 1 - tx : tx) * (dy == 0 ? 1 - ty : ty) * (dz == 0 ? 1 - tz : tz);
            if (w <= 0F) continue;
            int cx = x0 + dx, cy = y0 + dy, cz = z0 + dz;
            int idx = (cx + 1) + (cy + 1) * 3 + (cz + 1) * 9;
            int bit = 1 << idx;
            if ((known & bit) == 0) {
                int x = pos.getX() + cx, y = pos.getY() + cy, z = pos.getZ() + cz;
                int word = cache.get(x, y, z);
                if (LightDataAccess.unpackFO(word)) {
                    solid |= bit;
                } else {
                    light[idx] = SodiumPackedLightData.packDataFromRGB4(LightDataAccess.unpackSL(word), engine.sampleLightColorPacked(cursor, x, y, z));
                }
                known |= bit;
            }
            if ((solid & bit) != 0) continue;
            int col = light[idx];
            sw += w;
            sr += w * SodiumPackedLightData.unpackRed(col);
            sg += w * SodiumPackedLightData.unpackGreen(col);
            sb += w * SodiumPackedLightData.unpackBlue(col);
            ss += w * SodiumPackedLightData.unpackSkyLight(col);
        }
        if (sw <= 0F) return NONE;
        float inv = 1F / sw;
        return SodiumPackedLightData.packData(Math.round(ss * inv), Math.round(sr * inv), Math.round(sg * inv), Math.round(sb * inv));
    }

    /** The lower of the two cells along an axis for a point in -1..1 (a point on the far border takes the last pair). */
    private static int floorCell(float f) {
        int i = (int) Math.floor(f);
        return i < -1 ? -1 : Math.min(i, 0);
    }

    private static float clamp01(float v) {
        return v < 0F ? 0F : Math.min(v, 1F);
    }
}
