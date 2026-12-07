package net.camacraft.colorfullighting.mixin.compat.expandedstorage;

import it.unimi.dsi.fastutil.ints.Int2IntFunction;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.util.PackedLightData;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Expanded Storage's double chests (two blocks wide, two high, two deep) were drawn black (2.14.8). Its chest renderer combines the
 * light of the two halves as vanilla's {@code BrightnessCombiner} does: it takes each half's packed light apart with
 * {@code LightTexture.block} and {@code sky} and packs the larger nibbles again. On Colorful Lighting's packed light (a colour and a
 * marker nibble, {@code CLPackedLight}) that reads the colour bytes as the block nibble and packs garbage: the lightmap is sampled
 * off its edge and the chest is black. The single chests go through the renderer's own light untouched and were fine. As
 * {@code BrightnessCombinerMixin} does for vanilla's double chests, the combiner for two halves answers the coloured maximum of the
 * two halves' light instead. The target is the anonymous property class the renderer keeps its combiner in
 * ({@code ChestBlockEntityRenderer$2}, Expanded Storage 10.3); applied only where it exists.
 */
@Pseudo
@Mixin(targets = "compasses.expandedstorage.impl.client.ChestBlockEntityRenderer$2", remap = false)
public class ExpandedStorageChestLightMixin {
    @Inject(
            method = "get(Lcompasses/expandedstorage/impl/block/entity/ChestBlockEntity;Lcompasses/expandedstorage/impl/block/entity/ChestBlockEntity;)Lit/unimi/dsi/fastutil/ints/Int2IntFunction;",
            at = @At("HEAD"), cancellable = true, remap = false)
    private void colorfullighting$doubleChestLight(@Coerce BlockEntity first, @Coerce BlockEntity second, CallbackInfoReturnable<Int2IntFunction> cir) {
        if (!ColoredLightEngine.isEnabled()) return;
        cir.setReturnValue(value -> {
            int firstLight = LevelRenderer.getLightColor(first.getLevel(), first.getBlockPos());
            int secondLight = LevelRenderer.getLightColor(second.getLevel(), second.getBlockPos());
            return PackedLightData.max(firstLight, secondLight);
        });
    }
}
