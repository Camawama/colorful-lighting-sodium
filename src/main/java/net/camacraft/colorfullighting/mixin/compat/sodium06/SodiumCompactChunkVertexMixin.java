package net.camacraft.colorfullighting.mixin.compat.sodium06;

import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.impl.CompactChunkVertex;
import net.camacraft.colorfullighting.compat.sodium.SodiumColoredVertexEncoder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Wraps Sodium 0.6.x / 0.8.x's {@link CompactChunkVertex#getEncoder()} with
 * {@link SodiumColoredVertexEncoder} to pack 5-5-5 RGB + 4-bit sky + 3-bit face normal into
 * Sodium's existing 20-byte vertex format without changing stride or overwriting stock encoding.
 */
@Pseudo
@Mixin(value = CompactChunkVertex.class, remap = false)
public abstract class SodiumCompactChunkVertexMixin {

    @Inject(method = "getEncoder", at = @At("RETURN"), cancellable = true)
    private void colorfullighting$wrapEncoder(CallbackInfoReturnable<ChunkVertexEncoder> cir) {
        cir.setReturnValue(SodiumColoredVertexEncoder.wrap(cir.getReturnValue()));
    }
}
