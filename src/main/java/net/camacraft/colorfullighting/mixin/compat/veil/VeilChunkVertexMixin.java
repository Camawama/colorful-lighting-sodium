package net.camacraft.colorfullighting.mixin.compat.veil;

import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import net.camacraft.colorfullighting.compat.sodium.SodiumColoredVertexEncoder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Wraps Veil's {@code VeilChunkVertex#getEncoder()} with {@link SodiumColoredVertexEncoder}.
 *
 * <p>When Veil is loaded alongside Sodium (e.g. bundled by Create Aeronautics), Veil's
 * {@code ChunkMeshFormatsMixin} replaces {@code ChunkMeshFormats.COMPACT} with its 24-byte
 * {@code VeilChunkVertex} (identical first 20 bytes + 4-byte {@code NORMAL_INDEX} at +20),
 * bypassing {@code CompactChunkVertex#getEncoder()} completely. Without wrapping Veil's encoder,
 * vertices carrying Colorful Lighting's 32-bit packed light are encoded as stock vanilla vertices
 * with corrupted sky light (rendering daylight terrain black and breaking colored emitters).
 */
@Pseudo
@Mixin(targets = "foundry.veil.forge.compat.sodium.VeilChunkVertex", remap = false)
public abstract class VeilChunkVertexMixin {

    @Inject(method = "getEncoder", at = @At("RETURN"), cancellable = true)
    private void colorfullighting$wrapEncoder(CallbackInfoReturnable<ChunkVertexEncoder> cir) {
        cir.setReturnValue(SodiumColoredVertexEncoder.wrap(cir.getReturnValue()));
    }
}
