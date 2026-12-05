package net.camacraft.colorfullighting.mixin.compat.sable;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.camacraft.colorfullighting.compat.sable.SableCompat;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/**
 * Prevents Sable's {@code EntityRendererMixin} {@code @ModifyReturnValue} from corrupting
 * Colorful Lighting's packed entity light via {@code LightTexture.pack(block, sky)}, while still
 * applying Sable's sublevel sky-light occlusion and adding full RGB colored light sampled from
 * nearby/enclosing Sable sublevels.
 */
@Pseudo
@Mixin(value = EntityRenderer.class, priority = 1500)
public abstract class SableEntityRendererMixin {
    @WrapMethod(method = "getPackedLightCoords")
    private <T extends Entity> int colorfullighting$sableGetPackedLightCoords(T entity, float partialTicks, Operation<Integer> original) {
        if (!ColoredLightEngine.isEnabled()
                || !SableCompat.isAvailable()
                || !(entity.level() instanceof LevelAttachments attachments)
                || attachments.colorfullighting$getEngine() == null) {
            return original.call(entity, partialTicks);
        }
        return SableCompat.getEntityPackedLight(entity, partialTicks);
    }
}
