package net.camacraft.colorfullighting.mixin.compat.iris;

import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import net.camacraft.colorfullighting.compat.sodium.SodiumColoredVertexEncoder;
import net.irisshaders.iris.vertices.sodium.terrain.XHFPModelVertexType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Wraps Iris 1.8+'s Sodium chunk vertex encoder ({@link XHFPModelVertexType#getEncoder()}) so
 * Colorful Lighting's 5-5-5 RGB + 4-bit sky packed light is preserved in the compact 20-byte
 * prefix without disturbing Iris's tangent sign bit, section index, or trailing attributes.
 */
@Pseudo
@Mixin(value = XHFPModelVertexType.class, remap = false)
public abstract class IrisXHFPModelVertexTypeMixin {
    @Inject(method = "getEncoder", at = @At("RETURN"), cancellable = true)
    private void colorfullighting$wrapIrisEncoder(CallbackInfoReturnable<ChunkVertexEncoder> cir) {
        cir.setReturnValue(SodiumColoredVertexEncoder.wrapPreserveUpper(cir.getReturnValue()));
    }
}
