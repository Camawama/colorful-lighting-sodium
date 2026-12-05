package net.camacraft.colorfullighting.mixin.compat.sodium06;

import net.caffeinemc.mods.sodium.api.util.NormI8;
import net.caffeinemc.mods.sodium.client.model.light.data.LightDataAccess;
import net.caffeinemc.mods.sodium.client.model.light.data.QuadLightData;
import net.caffeinemc.mods.sodium.client.model.light.smooth.SmoothLightPipeline;
import net.caffeinemc.mods.sodium.client.model.quad.ModelQuadView;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat;
import net.camacraft.colorfullighting.compat.sodium.SodiumAoFaceDataExtension;
import net.camacraft.colorfullighting.compat.sodium.SodiumPackedLightData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockAndTintGetter;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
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

    @Shadow
    @Final
    private LightDataAccess lightCache;

    @Shadow
    @Final
    private float[] weights;

    @Shadow
    @Final
    private Vector3f vertexNormal;

    @Shadow
    private float getAmbientBrightness(Direction dir, boolean shade) {
        throw new AssertionError();
    }

    @Unique
    private Object[] colorfullighting$cachedFaceData;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void colorfullighting$onInit(LightDataAccess cache, CallbackInfo ci) {
        try {
            for (Field f : this.getClass().getDeclaredFields()) {
                f.setAccessible(true);
                if (f.getType().isArray() && !f.getType().getComponentType().isPrimitive()) {
                    Object val = f.get(this);
                    if (val != null && java.lang.reflect.Array.getLength(val) == 12
                            && f.getType().getComponentType().getName().contains("AoFaceData")) {
                        this.colorfullighting$cachedFaceData = (Object[]) val;
                        return;
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Unique
    private boolean colorfullighting$hasColoredEngine() {
        if (!ColoredLightEngine.isEnabled() || this.colorfullighting$cachedFaceData == null) {
            return false;
        }
        BlockAndTintGetter level = this.lightCache.getLevel();
        return level instanceof LevelAttachments attachments && attachments.colorfullighting$getEngine() != null;
    }

    @Unique
    private SodiumAoFaceDataExtension colorfullighting$getCachedFaceData(BlockPos pos, Direction face, boolean offset) {
        int index = offset ? face.ordinal() : face.ordinal() + 6;
        SodiumAoFaceDataExtension ext = (SodiumAoFaceDataExtension) this.colorfullighting$cachedFaceData[index];
        if (!ext.hasLightData()) {
            ext.initLightData(this.lightCache, pos, face, offset);
        }
        ext.ensureUnpacked();
        return ext;
    }

    @Inject(method = "applyAlignedPartialFaceVertex", at = @At("HEAD"), cancellable = true)
    private void colorfullighting$applyAlignedPartialFaceVertex(
            BlockPos pos, Direction dir, float[] w, int i, QuadLightData out, boolean offset, boolean shade,
            CallbackInfo ci
    ) {
        if (!this.colorfullighting$hasColoredEngine()) {
            return;
        }

        SodiumAoFaceDataExtension faceData = this.colorfullighting$getCachedFaceData(pos, dir, offset);
        float r = faceData.getBlendedRed(w);
        float g = faceData.getBlendedGreen(w);
        float b = faceData.getBlendedBlue(w);
        float s = faceData.getBlendedSky(w);
        float ao = faceData.getBlendedShade(w);

        out.br[i] = ao;
        out.lm[i] = SodiumPackedLightData.withFacing(
                SodiumPackedLightData.packData((int) s, (int) r, (int) g, (int) b),
                DynamicLightsCompat.facingBits(dir)
        );
        ci.cancel();
    }

    @Inject(method = "applyInsetPartialFaceVertex", at = @At("HEAD"), cancellable = true)
    private void colorfullighting$applyInsetPartialFaceVertex(
            BlockPos pos, Direction dir, float n1d, float n2d, float[] w, int i, QuadLightData out, boolean shade,
            CallbackInfo ci
    ) {
        if (!this.colorfullighting$hasColoredEngine()) {
            return;
        }

        SodiumAoFaceDataExtension n1 = this.colorfullighting$getCachedFaceData(pos, dir, false);
        SodiumAoFaceDataExtension n2 = this.colorfullighting$getCachedFaceData(pos, dir, true);

        float ao = (n1.getBlendedShade(w) * n1d) + (n2.getBlendedShade(w) * n2d);
        float r = (n1.getBlendedRed(w) * n1d) + (n2.getBlendedRed(w) * n2d);
        float g = (n1.getBlendedGreen(w) * n1d) + (n2.getBlendedGreen(w) * n2d);
        float b = (n1.getBlendedBlue(w) * n1d) + (n2.getBlendedBlue(w) * n2d);
        float s = (n1.getBlendedSky(w) * n1d) + (n2.getBlendedSky(w) * n2d);

        out.br[i] = ao;
        out.lm[i] = SodiumPackedLightData.withFacing(
                SodiumPackedLightData.packData((int) s, (int) r, (int) g, (int) b),
                DynamicLightsCompat.facingBits(dir)
        );
        ci.cancel();
    }

    @Inject(method = "applyIrregularFace", at = @At("HEAD"), cancellable = true)
    private void colorfullighting$applyIrregularFace(
            BlockPos pos, ModelQuadView quad, QuadLightData out, boolean shade,
            CallbackInfo ci
    ) {
        if (!this.colorfullighting$hasColoredEngine()) {
            return;
        }

        float[] w = this.weights;
        float[] br = out.br;
        int[] lm = out.lm;

        for (int i = 0; i < 4; i++) {
            Vector3f normal = NormI8.unpack(quad.getAccurateNormal(i), this.vertexNormal);
            float qx = quad.getX(i);
            float qy = quad.getY(i);
            float qz = quad.getZ(i);

            float weightedAo = 0.0f, weightedSl = 0.0f, weightedR = 0.0f, weightedG = 0.0f, weightedB = 0.0f;
            float maxAo = 0.0f, maxSl = 0.0f, maxR = 0.0f, maxG = 0.0f, maxB = 0.0f;

            float nx = normal.x();
            if (!Mth.equal(0.0f, nx)) {
                Direction dir = nx > 0.0f ? Direction.EAST : Direction.WEST;
                float weight = nx * nx;
                float depth = colorfullighting$getDepth(dir, qx, qy, qz);
                colorfullighting$calculateCornerWeights(dir, qx, qy, qz, w);
                float amb = this.getAmbientBrightness(dir, shade);

                float ao, sl, r, g, b;
                if (Mth.equal(depth, 0.0f)) {
                    SodiumAoFaceDataExtension f = this.colorfullighting$getCachedFaceData(pos, dir, true);
                    ao = f.getBlendedShade(w) * amb; sl = f.getBlendedSky(w); r = f.getBlendedRed(w); g = f.getBlendedGreen(w); b = f.getBlendedBlue(w);
                } else if (Mth.equal(depth, 1.0f)) {
                    SodiumAoFaceDataExtension f = this.colorfullighting$getCachedFaceData(pos, dir, false);
                    ao = f.getBlendedShade(w) * amb; sl = f.getBlendedSky(w); r = f.getBlendedRed(w); g = f.getBlendedGreen(w); b = f.getBlendedBlue(w);
                } else {
                    float inv = 1.0f - depth;
                    SodiumAoFaceDataExtension fOut = this.colorfullighting$getCachedFaceData(pos, dir, true);
                    SodiumAoFaceDataExtension fIn = this.colorfullighting$getCachedFaceData(pos, dir, false);
                    ao = (fOut.getBlendedShade(w) * inv + fIn.getBlendedShade(w) * depth) * amb;
                    sl = fOut.getBlendedSky(w) * inv + fIn.getBlendedSky(w) * depth;
                    r = fOut.getBlendedRed(w) * inv + fIn.getBlendedRed(w) * depth;
                    g = fOut.getBlendedGreen(w) * inv + fIn.getBlendedGreen(w) * depth;
                    b = fOut.getBlendedBlue(w) * inv + fIn.getBlendedBlue(w) * depth;
                }

                weightedAo += weight * ao; weightedSl += weight * sl; weightedR += weight * r; weightedG += weight * g; weightedB += weight * b;
                maxAo = ao; maxSl = sl; maxR = r; maxG = g; maxB = b;
            }

            float ny = normal.y();
            if (!Mth.equal(0.0f, ny)) {
                Direction dir = ny > 0.0f ? Direction.UP : Direction.DOWN;
                float weight = ny * ny;
                float depth = colorfullighting$getDepth(dir, qx, qy, qz);
                colorfullighting$calculateCornerWeights(dir, qx, qy, qz, w);
                float amb = this.getAmbientBrightness(dir, shade);

                float ao, sl, r, g, b;
                if (Mth.equal(depth, 0.0f)) {
                    SodiumAoFaceDataExtension f = this.colorfullighting$getCachedFaceData(pos, dir, true);
                    ao = f.getBlendedShade(w) * amb; sl = f.getBlendedSky(w); r = f.getBlendedRed(w); g = f.getBlendedGreen(w); b = f.getBlendedBlue(w);
                } else if (Mth.equal(depth, 1.0f)) {
                    SodiumAoFaceDataExtension f = this.colorfullighting$getCachedFaceData(pos, dir, false);
                    ao = f.getBlendedShade(w) * amb; sl = f.getBlendedSky(w); r = f.getBlendedRed(w); g = f.getBlendedGreen(w); b = f.getBlendedBlue(w);
                } else {
                    float inv = 1.0f - depth;
                    SodiumAoFaceDataExtension fOut = this.colorfullighting$getCachedFaceData(pos, dir, true);
                    SodiumAoFaceDataExtension fIn = this.colorfullighting$getCachedFaceData(pos, dir, false);
                    ao = (fOut.getBlendedShade(w) * inv + fIn.getBlendedShade(w) * depth) * amb;
                    sl = fOut.getBlendedSky(w) * inv + fIn.getBlendedSky(w) * depth;
                    r = fOut.getBlendedRed(w) * inv + fIn.getBlendedRed(w) * depth;
                    g = fOut.getBlendedGreen(w) * inv + fIn.getBlendedGreen(w) * depth;
                    b = fOut.getBlendedBlue(w) * inv + fIn.getBlendedBlue(w) * depth;
                }

                weightedAo += weight * ao; weightedSl += weight * sl; weightedR += weight * r; weightedG += weight * g; weightedB += weight * b;
                maxAo = Math.max(maxAo, ao); maxSl = Math.max(maxSl, sl); maxR = Math.max(maxR, r); maxG = Math.max(maxG, g); maxB = Math.max(maxB, b);
            }

            float nz = normal.z();
            if (!Mth.equal(0.0f, nz)) {
                Direction dir = nz > 0.0f ? Direction.SOUTH : Direction.NORTH;
                float weight = nz * nz;
                float depth = colorfullighting$getDepth(dir, qx, qy, qz);
                colorfullighting$calculateCornerWeights(dir, qx, qy, qz, w);
                float amb = this.getAmbientBrightness(dir, shade);

                float ao, sl, r, g, b;
                if (Mth.equal(depth, 0.0f)) {
                    SodiumAoFaceDataExtension f = this.colorfullighting$getCachedFaceData(pos, dir, true);
                    ao = f.getBlendedShade(w) * amb; sl = f.getBlendedSky(w); r = f.getBlendedRed(w); g = f.getBlendedGreen(w); b = f.getBlendedBlue(w);
                } else if (Mth.equal(depth, 1.0f)) {
                    SodiumAoFaceDataExtension f = this.colorfullighting$getCachedFaceData(pos, dir, false);
                    ao = f.getBlendedShade(w) * amb; sl = f.getBlendedSky(w); r = f.getBlendedRed(w); g = f.getBlendedGreen(w); b = f.getBlendedBlue(w);
                } else {
                    float inv = 1.0f - depth;
                    SodiumAoFaceDataExtension fOut = this.colorfullighting$getCachedFaceData(pos, dir, true);
                    SodiumAoFaceDataExtension fIn = this.colorfullighting$getCachedFaceData(pos, dir, false);
                    ao = (fOut.getBlendedShade(w) * inv + fIn.getBlendedShade(w) * depth) * amb;
                    sl = fOut.getBlendedSky(w) * inv + fIn.getBlendedSky(w) * depth;
                    r = fOut.getBlendedRed(w) * inv + fIn.getBlendedRed(w) * depth;
                    g = fOut.getBlendedGreen(w) * inv + fIn.getBlendedGreen(w) * depth;
                    b = fOut.getBlendedBlue(w) * inv + fIn.getBlendedBlue(w) * depth;
                }

                weightedAo += weight * ao; weightedSl += weight * sl; weightedR += weight * r; weightedG += weight * g; weightedB += weight * b;
                maxAo = Math.max(maxAo, ao); maxSl = Math.max(maxSl, sl); maxR = Math.max(maxR, r); maxG = Math.max(maxG, g); maxB = Math.max(maxB, b);
            }

            br[i] = (weightedAo + maxAo) * 0.5f;
            lm[i] = SodiumPackedLightData.packData(
                    (int) ((weightedSl + maxSl) * 0.5f),
                    (int) ((weightedR + maxR) * 0.5f),
                    (int) ((weightedG + maxG) * 0.5f),
                    (int) ((weightedB + maxB) * 0.5f)
            );
        }

        ci.cancel();
    }

    @Unique
    private static float colorfullighting$getDepth(Direction dir, float x, float y, float z) {
        return switch (dir) {
            case DOWN -> Mth.clamp(y, 0.0f, 1.0f);
            case UP -> 1.0f - Mth.clamp(y, 0.0f, 1.0f);
            case NORTH -> Mth.clamp(z, 0.0f, 1.0f);
            case SOUTH -> 1.0f - Mth.clamp(z, 0.0f, 1.0f);
            case WEST -> Mth.clamp(x, 0.0f, 1.0f);
            case EAST -> 1.0f - Mth.clamp(x, 0.0f, 1.0f);
        };
    }

    @Unique
    private static void colorfullighting$calculateCornerWeights(Direction dir, float x, float y, float z, float[] out) {
        float u;
        float v;
        switch (dir) {
            case DOWN -> {
                u = Mth.clamp(z, 0.0f, 1.0f);
                v = Mth.clamp(1.0f - x, 0.0f, 1.0f);
            }
            case UP -> {
                u = Mth.clamp(z, 0.0f, 1.0f);
                v = Mth.clamp(x, 0.0f, 1.0f);
            }
            case NORTH -> {
                u = Mth.clamp(1.0f - x, 0.0f, 1.0f);
                v = Mth.clamp(y, 0.0f, 1.0f);
            }
            case SOUTH -> {
                float sy = Mth.clamp(y, 0.0f, 1.0f);
                float sx = Mth.clamp(1.0f - x, 0.0f, 1.0f);
                out[0] = sy * sx;
                out[1] = (1.0f - sy) * sx;
                out[2] = (1.0f - sy) * (1.0f - sx);
                out[3] = sy * (1.0f - sx);
                return;
            }
            case WEST -> {
                u = Mth.clamp(z, 0.0f, 1.0f);
                v = Mth.clamp(y, 0.0f, 1.0f);
            }
            case EAST -> {
                u = Mth.clamp(z, 0.0f, 1.0f);
                v = Mth.clamp(1.0f - y, 0.0f, 1.0f);
            }
            default -> {
                return;
            }
        }
        out[0] = v * u;
        out[1] = v * (1.0f - u);
        out[2] = (1.0f - v) * (1.0f - u);
        out[3] = (1.0f - v) * u;
    }
}
