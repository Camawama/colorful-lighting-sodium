package net.camacraft.colorfullighting.mixin.compat.create;

import com.simibubi.create.content.trains.entity.CarriageCouplingRenderer;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.camacraft.colorfullighting.common.util.EntityLightHelper;
import net.camacraft.colorfullighting.compat.sable.SableCompat;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Routes Create's train coupling light sampling ({@link CarriageCouplingRenderer#getPackedLightCoords})
 * through Colorful Lighting's entity light helper (and Sable's sublevel-aware entity light when
 * Sable is loaded) instead of rebuilding vanilla scalar {@code LightTexture.pack(block, sky)}.
 */
@Mixin(value = CarriageCouplingRenderer.class, remap = false)
public class CarriageCouplingRendererMixin {
    @Inject(method = "getPackedLightCoords", at = @At("HEAD"), cancellable = true)
    private static void colorfullighting$getPackedLightCoords(Entity entity, float partialTicks, CallbackInfoReturnable<Integer> cir) {
        if (!ColoredLightEngine.isEnabled()
                || entity == null
                || !(entity.level() instanceof LevelAttachments attachments)
                || attachments.colorfullighting$getEngine() == null) {
            return;
        }
        int light = SableCompat.isAvailable()
                ? SableCompat.getEntityPackedLight(entity, partialTicks)
                : EntityLightHelper.computeWorldEntityLight(entity, partialTicks);
        cir.setReturnValue(light);
    }
}
