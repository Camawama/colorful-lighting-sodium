package net.camacraft.colorfullighting.mixin.compat.sodium.embeddium;

import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.compat.sodium.SodiumAoFaceDataExtension;
import net.camacraft.colorfullighting.compat.sodium.SodiumPackedLightData;
import me.jellysquid.mods.sodium.client.model.light.data.LightDataAccess;
import me.jellysquid.mods.sodium.client.model.light.data.QuadLightData;
import me.jellysquid.mods.sodium.client.model.light.smooth.SmoothLightPipeline;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import me.jellysquid.mods.sodium.client.model.quad.ModelQuadView;
import me.jellysquid.mods.sodium.client.model.quad.properties.ModelQuadFlags;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Field;

@Pseudo
@Mixin(value = SmoothLightPipeline.class, remap = false)
public abstract class SodiumSmoothLightPipelineMixin {

    @Shadow private LightDataAccess lightCache;

    @Unique
    private Object[] capturedFaceData;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void onInit(LightDataAccess cache, CallbackInfo ci) {
        try {
            // Find the field that holds AoFaceData[]
            // It is initialized to new AoFaceData[12]
            for (Field f : this.getClass().getDeclaredFields()) {
                f.setAccessible(true);
                if (f.getType().isArray() && !f.getType().getComponentType().isPrimitive()) {
                    Object val = f.get(this);
                    if (val != null && java.lang.reflect.Array.getLength(val) == 12) {
                        // Check if component type name contains "AoFaceData"
                        if (f.getType().getComponentType().getName().contains("AoFaceData")) {
                            this.capturedFaceData = (Object[]) val;
                            return;
                        }
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Unique
    private Object getCachedFaceData(BlockPos pos, Direction face, boolean offset) {
        if (this.capturedFaceData == null) {
            // Fallback or error
            return null; 
        }
        
        int index = offset ? face.ordinal() : face.ordinal() + 6;
        Object data = this.capturedFaceData[index];
        
        SodiumAoFaceDataExtension ext = (SodiumAoFaceDataExtension) data;
        if (!ext.hasLightData()) {
            ext.initLightData(this.lightCache, pos, face, offset);
        }
        
        return data;
    }

    /**
     * @author Erykczy
     * @reason Inject colored lighting logic
     */
    @Overwrite
    private void applyAlignedPartialFaceVertex(BlockPos pos, Direction dir, float[] w, int i, QuadLightData out, boolean offset) {
        Object faceDataObj = this.getCachedFaceData(pos, dir, offset);
        if (faceDataObj == null) return; // Should not happen if init succeeded
        
        SodiumAoFaceDataExtension faceData = (SodiumAoFaceDataExtension) faceDataObj;

        if (!ColoredLightEngine.isEnabled()) {
            int lightMap = faceData.getBlendedLightMap(w);
            float ao = faceData.getBlendedShade(w);

            out.br[i] = ao;
            out.lm[i] = lightMap;
            return;
        }
        
        float r = faceData.getBlendedRed(w);
        float g = faceData.getBlendedGreen(w);
        float b = faceData.getBlendedBlue(w);
        float s = faceData.getBlendedSky(w);
        float ao = faceData.getBlendedShade(w);

        out.br[i] = ao;
        out.lm[i] = SodiumPackedLightData.withFacing(SodiumPackedLightData.packData((int)s, (int)r, (int)g, (int)b),
                net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat.facingBits(dir));
    }
    
    /**
     * @author Erykczy
     * @reason Inject colored lighting logic
     */
    @Overwrite
    private void applyInsetPartialFaceVertex(BlockPos pos, Direction dir, float n1d, float n2d, float[] w, int i, QuadLightData out) {
        Object n1Obj = this.getCachedFaceData(pos, dir, false);
        if (n1Obj == null) return;
        SodiumAoFaceDataExtension n1 = (SodiumAoFaceDataExtension) n1Obj;

        Object n2Obj = this.getCachedFaceData(pos, dir, true);
        if (n2Obj == null) return;
        SodiumAoFaceDataExtension n2 = (SodiumAoFaceDataExtension) n2Obj;

        float ao = (n1.getBlendedShade(w) * n1d) + (n2.getBlendedShade(w) * n2d);
        
        if (!ColoredLightEngine.isEnabled()) {
            // Replicate vanilla/Sodium logic
            // We need to get the blended lightmap from n1 and n2, unpack them, interpolate, and repack
            int lm1 = n1.getBlendedLightMap(w);
            int lm2 = n2.getBlendedLightMap(w);
            
            int bl1 = lm1 & 0xFF;
            int sl1 = (lm1 >> 16) & 0xFF;
            
            int bl2 = lm2 & 0xFF;
            int sl2 = (lm2 >> 16) & 0xFF;
            
            int bl = (int)(bl1 * n1d + bl2 * n2d);
            int sl = (int)(sl1 * n1d + sl2 * n2d);
            
            out.br[i] = ao;
            out.lm[i] = bl | (sl << 16);
            return;
        }

        float r = (n1.getBlendedRed(w) * n1d) + (n2.getBlendedRed(w) * n2d);
        float g = (n1.getBlendedGreen(w) * n1d) + (n2.getBlendedGreen(w) * n2d);
        float b = (n1.getBlendedBlue(w) * n1d) + (n2.getBlendedBlue(w) * n2d);
        float s = (n1.getBlendedSky(w) * n1d) + (n2.getBlendedSky(w) * n2d);

        out.br[i] = ao;
        out.lm[i] = SodiumPackedLightData.withFacing(SodiumPackedLightData.packData((int)s, (int)r, (int)g, (int)b),
                net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat.facingBits(dir));
    }

    /**
     * 2.14.11: a quad that is neither aligned to a block face nor parallel to one (the crossed planes of tall grass, ferns,
     * flowers, sunflowers, lilacs, crops) took its light from the AO face data of four block faces, so the two halves of a double
     * plant, each blended from its own block's rows of cells, met at a seam of light. Each vertex of such a quad is now lit by
     * the light field at its own position (trilinear between the eight cell centres round it, sky light and colour alike,
     * cells that are full opaque blocks left out so a plant on dirt is not darkened): a vertex both halves share gets the same
     * value from either. The AO shade is untouched. Off with -Dcolorfullighting.plantLightField=false.
     */
    @Inject(method = "calculate", at = @At("RETURN"), require = 0)
    private void colorfullighting$continuousPlantLight(ModelQuadView quad, BlockPos pos, QuadLightData out, Direction cullFace, Direction lightFace, boolean shade, CallbackInfo ci) {
        if (!PLANT_FIELD || !ColoredLightEngine.isEnabled() || cullFace != null) return;
        int flags = quad.getFlags();
        if ((flags & (ModelQuadFlags.IS_ALIGNED | ModelQuadFlags.IS_PARALLEL)) != 0) return;
        ColoredLightEngine engine = ((LevelAttachments) this.lightCache.getWorld()).colorfullighting$getEngine();
        ColoredLightEngine.SectionCursor cursor = engine.acquireCursor();
        int facing = net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat.facingBits(lightFace);
        for (int i = 0; i < 4; i++) {
            float fx = pos.getX() + quad.getX(i) - 0.5f;
            float fy = pos.getY() + quad.getY(i) - 0.5f;
            float fz = pos.getZ() + quad.getZ(i) - 0.5f;
            int x0 = (int) Math.floor(fx), y0 = (int) Math.floor(fy), z0 = (int) Math.floor(fz);
            float tx = fx - x0, ty = fy - y0, tz = fz - z0;
            float sw = 0, sr = 0, sg = 0, sb = 0, ss = 0;
            for (int c = 0; c < 8; c++) {
                int dx = c & 1, dy = (c >> 1) & 1, dz = (c >> 2) & 1;
                float w = (dx == 0 ? 1 - tx : tx) * (dy == 0 ? 1 - ty : ty) * (dz == 0 ? 1 - tz : tz);
                if (w <= 0f) continue;
                int word = this.lightCache.get(x0 + dx, y0 + dy, z0 + dz);
                if (LightDataAccess.unpackFO(word)) continue;
                int col = SodiumPackedLightData.packDataFromRGB4(LightDataAccess.unpackSL(word), engine.sampleLightColorPacked(cursor, x0 + dx, y0 + dy, z0 + dz));
                sw += w;
                sr += w * SodiumPackedLightData.unpackRed(col);
                sg += w * SodiumPackedLightData.unpackGreen(col);
                sb += w * SodiumPackedLightData.unpackBlue(col);
                ss += w * SodiumPackedLightData.unpackSkyLight(col);
            }
            if (sw <= 0f) continue;
            float inv = 1f / sw;
            out.lm[i] = SodiumPackedLightData.withFacing(SodiumPackedLightData.packData(Math.round(ss * inv), Math.round(sr * inv), Math.round(sg * inv), Math.round(sb * inv)), facing);
        }
    }

    @Unique
    private static final boolean PLANT_FIELD = !"false".equals(System.getProperty("colorfullighting.plantLightField"));
}
