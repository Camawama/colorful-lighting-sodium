package net.camacraft.colorfullighting.mixin.compat.sodium06;

import net.caffeinemc.mods.sodium.client.model.light.data.LightDataAccess;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.ColorfulLightingConfig;
import net.camacraft.colorfullighting.common.Config;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.camacraft.colorfullighting.common.util.ColorRGB8;
import net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat;
import net.camacraft.colorfullighting.compat.sodium.SodiumAoFaceDataExtension;
import net.camacraft.colorfullighting.compat.sodium.SodiumPackedLightData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.model.light.smooth.AoFaceData", remap = false)
public abstract class SodiumAoFaceDataMixin implements SodiumAoFaceDataExtension {

    @Shadow public final int[] lm = new int[4];
    @Shadow public final float[] ao = new float[4];
    @Shadow public final float[] bl = new float[4];
    @Shadow public final float[] sl = new float[4];
    @Shadow private int flags;

    @Unique
    public final float[] gl = new float[4];
    @Unique
    public final float[] bll = new float[4];

    @Shadow public abstract boolean hasUnpackedLightData();
    @Shadow public abstract boolean hasLightData();
    @Shadow public abstract void unpackLightData();

    @Unique
    private static final Direction[][] NEIGHBOR_FACES = new Direction[6][];
    static {
        NEIGHBOR_FACES[0] = new Direction[] { Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH };
        NEIGHBOR_FACES[1] = new Direction[] { Direction.EAST, Direction.WEST, Direction.NORTH, Direction.SOUTH };
        NEIGHBOR_FACES[2] = new Direction[] { Direction.UP, Direction.DOWN, Direction.EAST, Direction.WEST };
        NEIGHBOR_FACES[3] = new Direction[] { Direction.WEST, Direction.EAST, Direction.DOWN, Direction.UP };
        NEIGHBOR_FACES[4] = new Direction[] { Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH };
        NEIGHBOR_FACES[5] = new Direction[] { Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH };
    }

    @Unique
    private static int getBaseColoredLight(
            LightDataAccess cache,
            BlockAndTintGetter level,
            ColoredLightEngine engine,
            ColoredLightEngine.SectionCursor cursor,
            int x, int y, int z
    ) {
        int word = cache.get(x, y, z);
        int skyLight = LightDataAccess.unpackSL(word);

        if (LightDataAccess.unpackEM(word)) {
            BlockPos pos = new BlockPos(x, y, z);
            BlockState state = level.getBlockState(pos);
            var emission = Config.getLightColor(level, pos, state);
            if (!emission.equals(Config.defaultColor)) {
                return SodiumPackedLightData.packData(skyLight, ColorRGB8.fromRGB4(emission));
            }
        }
        return SodiumPackedLightData.packDataFromRGB4(skyLight, engine.sampleLightColorPacked(cursor, x, y, z));
    }

    @Unique
    private static int getReachingNeighborLight(
            LightDataAccess cache,
            BlockAndTintGetter level,
            ColoredLightEngine engine,
            ColoredLightEngine.SectionCursor cursor,
            int limit8,
            int x, int y, int z
    ) {
        int packed = getBaseColoredLight(cache, level, engine, cursor, x, y, z);
        if (LightDataAccess.unpackEM(cache.get(x, y, z))) {
            return packed;
        }
        return limitBlockLight(packed, limit8);
    }

    @Unique
    private static int limitBlockLight(int packed, int limit8) {
        int r = SodiumPackedLightData.unpackRed(packed);
        int g = SodiumPackedLightData.unpackGreen(packed);
        int b = SodiumPackedLightData.unpackBlue(packed);
        int lum = Math.max(r, Math.max(g, b));
        if (lum <= limit8) {
            return packed;
        }
        int sky = SodiumPackedLightData.unpackSkyLight(packed);
        if (limit8 <= 0) {
            return SodiumPackedLightData.packData(sky, 0, 0, 0);
        }
        return SodiumPackedLightData.packData(sky, r * limit8 / lum, g * limit8 / lum, b * limit8 / lum);
    }

    @Unique
    private static int reachLimit(int packedA, int packedB) {
        return Math.max(blockLum(packedA), blockLum(packedB)) + 17;
    }

    @Unique
    private static int blockLum(int packed) {
        return Math.max(SodiumPackedLightData.unpackRed(packed),
                Math.max(SodiumPackedLightData.unpackGreen(packed), SodiumPackedLightData.unpackBlue(packed)));
    }

    @Unique
    private static int blendChannel(int a, int b, int c, int d) {
        if ((a == 0) || (b == 0) || (c == 0) || (d == 0)) {
            final int min = minNonZero(minNonZero(a, b), minNonZero(c, d));
            a = Math.max(a, min);
            b = Math.max(b, min);
            c = Math.max(c, min);
            d = Math.max(d, min);
        }
        return (a + b + c + d) >> 2;
    }

    @Unique
    private static int minNonZero(int a, int b) {
        if (a == 0) return b;
        if (b == 0) return a;
        return Math.min(a, b);
    }

    @Unique
    private static int blend(int a, int b, int c, int d) {
        final int ra = SodiumPackedLightData.unpackRed(a), ga = SodiumPackedLightData.unpackGreen(a), ba = SodiumPackedLightData.unpackBlue(a);
        final int rb = SodiumPackedLightData.unpackRed(b), gb = SodiumPackedLightData.unpackGreen(b), bb = SodiumPackedLightData.unpackBlue(b);
        final int rc = SodiumPackedLightData.unpackRed(c), gc = SodiumPackedLightData.unpackGreen(c), bc = SodiumPackedLightData.unpackBlue(c);
        final int rd = SodiumPackedLightData.unpackRed(d), gd = SodiumPackedLightData.unpackGreen(d), bd = SodiumPackedLightData.unpackBlue(d);

        int sky = blendChannel(
                SodiumPackedLightData.unpackSkyLight(a), SodiumPackedLightData.unpackSkyLight(b),
                SodiumPackedLightData.unpackSkyLight(c), SodiumPackedLightData.unpackSkyLight(d)
        );

        int lum_a = Math.max(ra, Math.max(ga, ba));
        int lum_b = Math.max(rb, Math.max(gb, bb));
        int lum_c = Math.max(rc, Math.max(gc, bc));
        int lum_d = Math.max(rd, Math.max(gd, bd));

        int minLum = 256;
        int minR = 0, minG = 0, minB = 0;

        if (lum_a > 0 && lum_a < minLum) { minLum = lum_a; minR = ra; minG = ga; minB = ba; }
        if (lum_b > 0 && lum_b < minLum) { minLum = lum_b; minR = rb; minG = gb; minB = bb; }
        if (lum_c > 0 && lum_c < minLum) { minLum = lum_c; minR = rc; minG = gc; minB = bc; }
        if (lum_d > 0 && lum_d < minLum) { minR = rd; minG = gd; minB = bd; }

        int r_a = lum_a > 0 ? ra : minR;
        int g_a = lum_a > 0 ? ga : minG;
        int b_a = lum_a > 0 ? ba : minB;

        int r_b = lum_b > 0 ? rb : minR;
        int g_b = lum_b > 0 ? gb : minG;
        int b_b = lum_b > 0 ? bb : minB;

        int r_c = lum_c > 0 ? rc : minR;
        int g_c = lum_c > 0 ? gc : minG;
        int b_c = lum_c > 0 ? bc : minB;

        int r_d = lum_d > 0 ? rd : minR;
        int g_d = lum_d > 0 ? gd : minG;
        int b_d = lum_d > 0 ? bd : minB;

        int red = (r_a + r_b + r_c + r_d) >> 2;
        int green = (g_a + g_b + g_c + g_d) >> 2;
        int blue = (b_a + b_b + b_c + b_d) >> 2;

        return SodiumPackedLightData.packData(sky, red, green, blue);
    }

    @Inject(method = "initLightData", at = @At("RETURN"))
    private void colorfullighting$initLightData(LightDataAccess cache, BlockPos pos, Direction direction, boolean offset, CallbackInfo ci) {
        if (!ColoredLightEngine.isEnabled()) {
            return;
        }

        BlockAndTintGetter level = cache.getLevel();
        if (!(level instanceof LevelAttachments attachments)) {
            return;
        }
        ColoredLightEngine engine = attachments.colorfullighting$getEngine();
        if (engine == null) {
            return;
        }

        final int x = pos.getX();
        final int y = pos.getY();
        final int z = pos.getZ();

        final ColoredLightEngine.SectionCursor cursor = engine.acquireCursor();

        final int adjX;
        final int adjY;
        final int adjZ;

        if (offset) {
            adjX = x + direction.getStepX();
            adjY = y + direction.getStepY();
            adjZ = z + direction.getStepZ();
        } else {
            adjX = x;
            adjY = y;
            adjZ = z;
        }

        final int adjWord = cache.get(adjX, adjY, adjZ);

        final int calm;
        if (offset && LightDataAccess.unpackFO(adjWord)) {
            calm = getBaseColoredLight(cache, level, engine, cursor, x, y, z);
        } else {
            calm = getBaseColoredLight(cache, level, engine, cursor, adjX, adjY, adjZ);
        }

        final boolean reach = ColorfulLightingConfig.smoothLightStaysBehindBlockers();
        final int limit = reach ? reachLimit(calm, calm) : Integer.MAX_VALUE;

        Direction[] faces = NEIGHBOR_FACES[direction.get3DDataValue()];

        final int e0 = cache.get(adjX, adjY, adjZ, faces[0]);
        final int e0lm = getReachingNeighborLight(cache, level, engine, cursor, limit, adjX + faces[0].getStepX(), adjY + faces[0].getStepY(), adjZ + faces[0].getStepZ());
        final boolean e0op = LightDataAccess.unpackOP(e0);

        final int e1 = cache.get(adjX, adjY, adjZ, faces[1]);
        final int e1lm = getReachingNeighborLight(cache, level, engine, cursor, limit, adjX + faces[1].getStepX(), adjY + faces[1].getStepY(), adjZ + faces[1].getStepZ());
        final boolean e1op = LightDataAccess.unpackOP(e1);

        final int e2 = cache.get(adjX, adjY, adjZ, faces[2]);
        final int e2lm = getReachingNeighborLight(cache, level, engine, cursor, limit, adjX + faces[2].getStepX(), adjY + faces[2].getStepY(), adjZ + faces[2].getStepZ());
        final boolean e2op = LightDataAccess.unpackOP(e2);

        final int e3 = cache.get(adjX, adjY, adjZ, faces[3]);
        final int e3lm = getReachingNeighborLight(cache, level, engine, cursor, limit, adjX + faces[3].getStepX(), adjY + faces[3].getStepY(), adjZ + faces[3].getStepZ());
        final boolean e3op = LightDataAccess.unpackOP(e3);

        final int c0lm;
        if (e2op && e0op) {
            c0lm = e0lm;
        } else {
            c0lm = getReachingNeighborLight(cache, level, engine, cursor, reach ? reachLimit(e0lm, e2lm) : Integer.MAX_VALUE,
                    adjX + faces[0].getStepX() + faces[2].getStepX(),
                    adjY + faces[0].getStepY() + faces[2].getStepY(),
                    adjZ + faces[0].getStepZ() + faces[2].getStepZ());
        }

        final int c1lm;
        if (e3op && e0op) {
            c1lm = e0lm;
        } else {
            c1lm = getReachingNeighborLight(cache, level, engine, cursor, reach ? reachLimit(e0lm, e3lm) : Integer.MAX_VALUE,
                    adjX + faces[0].getStepX() + faces[3].getStepX(),
                    adjY + faces[0].getStepY() + faces[3].getStepY(),
                    adjZ + faces[0].getStepZ() + faces[3].getStepZ());
        }

        final int c2lm;
        if (e2op && e1op) {
            c2lm = e1lm;
        } else {
            c2lm = getReachingNeighborLight(cache, level, engine, cursor, reach ? reachLimit(e1lm, e2lm) : Integer.MAX_VALUE,
                    adjX + faces[1].getStepX() + faces[2].getStepX(),
                    adjY + faces[1].getStepY() + faces[2].getStepY(),
                    adjZ + faces[1].getStepZ() + faces[2].getStepZ());
        }

        final int c3lm;
        if (e3op && e1op) {
            c3lm = e1lm;
        } else {
            c3lm = getReachingNeighborLight(cache, level, engine, cursor, reach ? reachLimit(e1lm, e3lm) : Integer.MAX_VALUE,
                    adjX + faces[1].getStepX() + faces[3].getStepX(),
                    adjY + faces[1].getStepY() + faces[3].getStepY(),
                    adjZ + faces[1].getStepZ() + faces[3].getStepZ());
        }

        int[] cb = this.lm;
        cb[0] = blend(e3lm, e0lm, c1lm, calm);
        cb[1] = blend(e2lm, e0lm, c0lm, calm);
        cb[2] = blend(e2lm, e1lm, c2lm, calm);
        cb[3] = blend(e3lm, e1lm, c3lm, calm);

        int facing = DynamicLightsCompat.facingBits(direction);
        if (facing != 0) {
            for (int i = 0; i < 4; i++) {
                cb[i] = (cb[i] & 0x0FFFFFFF) | facing;
            }
        }
    }

    @Inject(method = "unpackLightData", at = @At("HEAD"), cancellable = true)
    private void colorfullighting$unpackLightData(CallbackInfo ci) {
        if (!ColoredLightEngine.isEnabled()) {
            return;
        }
        int[] lm = this.lm;
        if (lm[0] >= 0 && lm[1] >= 0 && lm[2] >= 0 && lm[3] >= 0) {
            // Vanilla light data (e.g. virtual BlockAndTintGetter without a ColoredLightEngine)
            return;
        }

        float[] bl = this.bl;
        float[] sl = this.sl;
        float[] gl = this.gl;
        float[] bll = this.bll;

        for (int i = 0; i < 4; i++) {
            int l = lm[i];
            bl[i] = SodiumPackedLightData.unpackRed(l);
            gl[i] = SodiumPackedLightData.unpackGreen(l);
            bll[i] = SodiumPackedLightData.unpackBlue(l);
            sl[i] = SodiumPackedLightData.unpackSkyLight(l);
        }

        this.flags |= 2;
        ci.cancel();
    }

    @Inject(
            method = "weightedMean(Lnet/caffeinemc/mods/sodium/client/model/light/smooth/AoFaceData;FLnet/caffeinemc/mods/sodium/client/model/light/smooth/AoFaceData;FLnet/caffeinemc/mods/sodium/client/model/light/smooth/AoFaceData;)Lnet/caffeinemc/mods/sodium/client/model/light/smooth/AoFaceData;",
            at = @At("RETURN")
    )
    private static void colorfullighting$weightedMean(
            @Coerce Object aObj, float aWeight,
            @Coerce Object bObj, float bWeight,
            @Coerce Object outObj,
            CallbackInfoReturnable<Object> cir
    ) {
        if (!ColoredLightEngine.isEnabled()) {
            return;
        }
        SodiumAoFaceDataExtension a = (SodiumAoFaceDataExtension) aObj;
        SodiumAoFaceDataExtension b = (SodiumAoFaceDataExtension) bObj;
        SodiumAoFaceDataExtension out = (SodiumAoFaceDataExtension) outObj;

        int[] aLm = a.colorfullighting$getLm();
        int[] bLm = b.colorfullighting$getLm();
        if (aLm[0] >= 0 && bLm[0] >= 0) {
            return;
        }

        float[] aGl = a.colorfullighting$getGl();
        float[] bGl = b.colorfullighting$getGl();
        float[] aBll = a.colorfullighting$getBll();
        float[] bBll = b.colorfullighting$getBll();
        float[] outBl = out.colorfullighting$getBl();
        float[] outGl = out.colorfullighting$getGl();
        float[] outBll = out.colorfullighting$getBll();
        float[] outSl = out.colorfullighting$getSl();
        int[] outLm = out.colorfullighting$getLm();

        for (int i = 0; i < 4; i++) {
            outGl[i] = (int) (aGl[i] * aWeight + bGl[i] * bWeight);
            outBll[i] = (int) (aBll[i] * aWeight + bBll[i] * bWeight);
            outLm[i] = SodiumPackedLightData.packData((int) outSl[i], (int) outBl[i], (int) outGl[i], (int) outBll[i]);
        }
        out.colorfullighting$markUnpacked();
    }

    @Override
    public float[] colorfullighting$getBl() {
        return this.bl;
    }

    @Override
    public float[] colorfullighting$getGl() {
        return this.gl;
    }

    @Override
    public float[] colorfullighting$getBll() {
        return this.bll;
    }

    @Override
    public float[] colorfullighting$getSl() {
        return this.sl;
    }

    @Override
    public int[] colorfullighting$getLm() {
        return this.lm;
    }

    @Override
    public void colorfullighting$markUnpacked() {
        this.flags |= 3;
    }

    @Override
    public void ensureUnpacked() {
        if (!this.hasUnpackedLightData()) {
            this.unpackLightData();
        }
    }

    @Override
    public int getBlendedLightMap(float[] w) {
        ensureUnpacked();
        if (!ColoredLightEngine.isEnabled() || this.lm[0] >= 0) {
            float blVal = weightedSum(this.bl, w);
            float slVal = weightedSum(this.sl, w);
            return ((int) blVal & 0xFF) | (((int) slVal & 0xFF) << 16);
        }

        float r = weightedSum(this.bl, w);
        float g = weightedSum(this.gl, w);
        float b = weightedSum(this.bll, w);
        float s = weightedSum(this.sl, w);
        return SodiumPackedLightData.packData((int) s, (int) r, (int) g, (int) b);
    }

    @Override
    public float getBlendedShade(float[] w) {
        ensureUnpacked();
        return weightedSum(this.ao, w);
    }

    @Override
    public float getBlendedRed(float[] w) {
        ensureUnpacked();
        return weightedSum(this.bl, w);
    }

    @Override
    public float getBlendedGreen(float[] w) {
        ensureUnpacked();
        return weightedSum(this.gl, w);
    }

    @Override
    public float getBlendedBlue(float[] w) {
        ensureUnpacked();
        return weightedSum(this.bll, w);
    }

    @Override
    public float getBlendedSky(float[] w) {
        ensureUnpacked();
        return weightedSum(this.sl, w);
    }

    @Unique
    private static float weightedSum(float[] v, float[] w) {
        float t0 = v[0] * w[0];
        float t1 = v[1] * w[1];
        float t2 = v[2] * w[2];
        float t3 = v[3] * w[3];
        return t0 + t1 + t2 + t3;
    }
}
