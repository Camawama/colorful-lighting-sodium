package net.camacraft.colorfullighting.mixin.compat.sodium.embeddium;

import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.compat.sodium.SodiumAoFaceDataExtension;
import net.camacraft.colorfullighting.compat.sodium.SodiumPackedLightData;
import net.camacraft.colorfullighting.compat.sodium.VertexLightField;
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

        if (!ColoredLightEngine.activeFor(this.lightCache.getWorld())) {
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
        
        if (!ColoredLightEngine.activeFor(this.lightCache.getWorld())) {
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
     * 2.14.11: a quad that is neither aligned to a block face nor parallel to one (crossed planes on a model with ambient
     * occlusion: modded plants and crops) took its light from the AO face data of four block faces, so two such quads meeting
     * at a block border, each blended from its own block's rows of cells, met at a seam of light. Each vertex of such a quad is
     * now lit by the light field at its own position ({@link VertexLightField}, read at the point: no face to read in front
     * of); the AO shade is untouched. Vanilla's crossed plants, doors, ladders and the other models without ambient occlusion
     * are lit flat and take the same field in the flat pipeline (2.14.12). Off with -Dcolorfullighting.plantLightField=false.
     */
    @Inject(method = "calculate", at = @At("RETURN"), require = 0)
    private void colorfullighting$continuousPlantLight(ModelQuadView quad, BlockPos pos, QuadLightData out, Direction cullFace, Direction lightFace, boolean shade, CallbackInfo ci) {
        if (!VertexLightField.PLANTS || !ColoredLightEngine.activeFor(this.lightCache.getWorld()) || cullFace != null) return;
        int flags = quad.getFlags();
        if ((flags & (ModelQuadFlags.IS_ALIGNED | ModelQuadFlags.IS_PARALLEL)) != 0) return;
        ColoredLightEngine engine = ((LevelAttachments) this.lightCache.getWorld()).colorfullighting$getEngine();
        ColoredLightEngine.SectionCursor cursor = engine.acquireCursor();
        int facing = net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat.facingBits(lightFace);
        for (int i = 0; i < 4; i++) {
            int v = this.colorfullighting$field.sample(this.lightCache, engine, cursor, pos, quad.getX(i), quad.getY(i), quad.getZ(i), null);
            if (v != VertexLightField.NONE) out.lm[i] = SodiumPackedLightData.withFacing(v, facing);
        }
    }

    @Unique
    private final VertexLightField colorfullighting$field = new VertexLightField();

    /** Embeddium resets the pipeline for each section it builds: the cells read for the field are forgotten with its own cache. */
    @Inject(method = "reset", at = @At("HEAD"), require = 0)
    private void colorfullighting$resetField(CallbackInfo ci) {
        this.colorfullighting$field.reset();
    }
}
