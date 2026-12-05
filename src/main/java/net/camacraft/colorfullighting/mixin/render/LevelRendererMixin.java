package net.camacraft.colorfullighting.mixin.render;

import net.camacraft.colorfullighting.accessors.BlockStateWrapper;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.Config;
import net.camacraft.colorfullighting.common.accessors.BlockStateAccessor;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelRendererAccessor;
import net.camacraft.colorfullighting.common.util.ColorRGB8;
import net.camacraft.colorfullighting.common.util.PackedLightData;
import net.camacraft.colorfullighting.compat.create.CreateCompat;
import net.camacraft.colorfullighting.compat.vanillin.VanillinChestLight;
import net.camacraft.colorfullighting.compat.sodium.SodiumPackedLightData;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;

@Mixin(LevelRenderer.class)
public class LevelRendererMixin implements LevelRendererAccessor {
	@Shadow
	@Nullable
	private ClientLevel level;
	
	@Inject(method = "getLightColor(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;)I", at = @At("HEAD"), cancellable = true)
    private static void colorfullighting$getLightColor(BlockAndTintGetter level, BlockState state, BlockPos pos, CallbackInfoReturnable<Integer> cir) {
        if (!ColoredLightEngine.isEnabled()) {
            return;
        }

        if (CreateCompat.isAvailable() && CreateCompat.getInstance().colorfullighting$getLightColor(level, state, pos, cir)) {
            return;
        }

        // Not every BlockAndTintGetter carries our attachments: flywheel bakes instance meshes
        // against EmptyVirtualBlockGetter (on its worker threads) and catnip's SuperByteBuffer
        // path uses its own virtual getter — neither is a Level, so there is no engine to sample.
        // Leave those to vanilla lighting instead of casting blindly.
        if (!(level instanceof LevelAttachments attachments)) {
            return;
        }
        // a Level with no colored engine of its own (VMod's schematic preview builds one off-thread to bake a pasted
        // ship's mesh; it threw a NullPointerException here and the preview thread died): vanilla lighting
        ColoredLightEngine engine = attachments.colorfullighting$getEngine();
        if (engine == null) {
            return;
        }

        int skyLight = level.getBrightness(LightLayer.SKY, pos);
        if(state.emissiveRendering(level, pos)) {
            BlockStateAccessor stateAccessor = new BlockStateWrapper(state);
            if (Config.getEmissionBrightness(stateAccessor) > 0) {
                var emission = Config.getLightColor(level, pos, state);
                int emissive = PackedLightData.packData(skyLight, ColorRGB8.fromRGB4(emission));
                VanillinChestLight.answered(emissive);
                cir.setReturnValue(emissive);
                return;
            }
        }
		
        // the real level asked off the render thread is something drawn this frame (a particle on AsyncParticles' workers): it
        // takes the drawn dynamic lights as the render thread's samples do (2.10.3); a chunk mesh never asks with the level itself
        boolean live = level instanceof ClientLevel && net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat.beginLiveSample();
        int color;
        try {
            color = engine.sampleLightColorInt(pos);
        } finally {
            if (live) net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat.endLiveSample();
        }
        int packed = SodiumPackedLightData.packDataFromRGB4(skyLight, color);
        VanillinChestLight.answered(packed);
        cir.setReturnValue(packed);
    }
	
	@Override
	public ClientLevel colorfullighting$getClientLevel() {
		return level;
	}
}
