package net.camacraft.colorfullighting.mixin.compat.sodium06;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.caffeinemc.mods.sodium.client.model.light.data.LightDataAccess;
import net.caffeinemc.mods.sodium.client.model.light.data.QuadLightData;
import net.caffeinemc.mods.sodium.client.model.light.flat.FlatLightPipeline;
import net.caffeinemc.mods.sodium.client.model.quad.ModelQuadView;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.Config;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.camacraft.colorfullighting.common.util.ColorRGB8;
import net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat;
import net.camacraft.colorfullighting.compat.sodium.SodiumPackedLightData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(value = FlatLightPipeline.class, remap = false, priority = 500)
public abstract class SodiumFlatLightPipelineMixin {

    @Shadow
    @Final
    private LightDataAccess lightCache;

    @Inject(method = "getOffsetLightmap", at = @At("HEAD"), cancellable = true)
    private void colorfullighting$getOffsetLightmap(BlockPos pos, Direction face, CallbackInfoReturnable<Integer> cir) {
        if (!ColoredLightEngine.isEnabled()) {
            return;
        }

        BlockAndTintGetter level = this.lightCache.getLevel();
        if (!(level instanceof LevelAttachments attachments)) {
            return;
        }
        ColoredLightEngine engine = attachments.colorfullighting$getEngine();
        if (engine == null) {
            return;
        }

        int adjWord = this.lightCache.get(pos, face);
        int skyLight = LightDataAccess.unpackSL(adjWord);
        int word = this.lightCache.get(pos);

        if (LightDataAccess.unpackEM(word)) {
            BlockState state = level.getBlockState(pos);
            var emission = Config.getLightColor(level, pos, state);
            if (!emission.equals(Config.defaultColor)) {
                cir.setReturnValue(SodiumPackedLightData.packData(skyLight, ColorRGB8.fromRGB4(emission)));
                return;
            }
        }

        int sampledColor = engine.sampleLightColorInt(pos.relative(face));
        cir.setReturnValue(SodiumPackedLightData.packDataFromRGB4(skyLight, sampledColor));
    }

    @WrapOperation(
            method = "calculate",
            at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/model/light/data/LightDataAccess;getEmissiveLightmap(I)I")
    )
    private int colorfullighting$nonOffsetLightmap(int word, Operation<Integer> original, @Local(argsOnly = true) BlockPos pos) {
        if (!ColoredLightEngine.isEnabled()) {
            return original.call(word);
        }

        BlockAndTintGetter level = this.lightCache.getLevel();
        if (!(level instanceof LevelAttachments attachments)) {
            return original.call(word);
        }
        ColoredLightEngine engine = attachments.colorfullighting$getEngine();
        if (engine == null) {
            return original.call(word);
        }

        int skyLight = LightDataAccess.unpackSL(word);
        if (LightDataAccess.unpackEM(word)) {
            BlockState state = level.getBlockState(pos);
            var emission = Config.getLightColor(level, pos, state);
            if (!emission.equals(Config.defaultColor)) {
                return SodiumPackedLightData.packData(skyLight, ColorRGB8.fromRGB4(emission));
            }
        }

        int sampledColor = engine.sampleLightColorInt(pos);
        return SodiumPackedLightData.packDataFromRGB4(skyLight, sampledColor);
    }

    @Inject(method = "calculate", at = @At("RETURN"))
    private void colorfullighting$attachFacingBits(
            ModelQuadView quad, BlockPos pos, QuadLightData out,
            Direction cullFace, Direction lightFace, boolean shade, boolean enhanced,
            CallbackInfo ci
    ) {
        if (!ColoredLightEngine.isEnabled() || lightFace == null) {
            return;
        }
        int facing = DynamicLightsCompat.facingBits(lightFace);
        if (facing == 0) {
            return;
        }
        for (int i = 0; i < 4; i++) {
            if (out.lm[i] < 0) {
                out.lm[i] = (out.lm[i] & 0x0FFFFFFF) | facing;
            }
        }
    }
}
