package net.camacraft.colorfullighting.common.util;

import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.Config;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Shared colored entity lighting computation used by both vanilla {@code EntityRendererMixin}
 * and Sable's sublevel-aware {@code SableEntityRendererMixin}.
 */
public final class EntityLightHelper {
    private static final Set<EntityType<?>> FIRE_LIT_ENTITIES = new HashSet<>(Arrays.asList(
            EntityType.BLAZE,
            EntityType.MAGMA_CUBE
    ));
    private static final Set<EntityType<?>> LIT_ENTITIES = new HashSet<>(Arrays.asList(
            EntityType.ALLAY,
            EntityType.DRAGON_FIREBALL,
            EntityType.EXPERIENCE_ORB,
            EntityType.GLOW_SQUID,
            EntityType.SHULKER_BULLET,
            EntityType.EYE_OF_ENDER,
            EntityType.FIREBALL,
            EntityType.SMALL_FIREBALL,
            EntityType.VEX,
            EntityType.WITHER,
            EntityType.WITHER_SKULL
    ));

    private EntityLightHelper() {}

    public record SampledEntityLight(int skyLight, ColorRGB8 color) {}

    /**
     * Samples the world's colored block light, sky light, and dynamic lights at {@code probe},
     * BEFORE applying self-emitting entity overrides (fire, fullbright mob types, carried glow).
     */
    public static SampledEntityLight sampleBaseLight(Entity entity, float partialTicks, BlockPos blockpos, Vec3 probe) {
        ColoredLightEngine engine = ((LevelAttachments) entity.level()).colorfullighting$getEngine();
        int skyLight = entity.level().getBrightness(LightLayer.SKY, blockpos);
        boolean exact = DynamicLightsCompat.beginEntitySample();
        ColorRGB8 color;
        try {
            color = engine.sampleTrilinearLightColor(probe);
        } finally {
            if (exact) DynamicLightsCompat.endEntitySample();
        }
        if (exact) {
            color = DynamicLightsCompat.exactEntityLight(entity, partialTicks, probe, color);
            skyLight = Math.max(0, skyLight - DynamicLightsCompat.exactSkyTaken());
        }
        return new SampledEntityLight(skyLight, color);
    }

    /**
     * Applies self-emitting entity overrides (on-fire, fire-lit mobs, fullbright mobs, dynamic
     * light glow) and packs the final colored light int.
     */
    public static int finalizeEntityLight(Entity entity, int skyLight, ColorRGB8 color) {
        if (entity.isOnFire() || FIRE_LIT_ENTITIES.contains(entity.getType())) {
            ColorRGB8 fireColor = ColorRGB8.fromRGB4(Config.getLightColor(Blocks.FIRE));
            color = ColorRGB8.fromRGB8(
                    Math.max(fireColor.red, color.red),
                    Math.max(fireColor.green, color.green),
                    Math.max(fireColor.blue, color.blue)
            );
        }
        if (LIT_ENTITIES.contains(entity.getType())) {
            color = ColorRGB8.fromRGB8(255, 255, 255);
        }
        int glow = DynamicLightsCompat.entityGlowColor(entity);
        if (glow != 0) {
            int g8 = (glow >>> 24) * 17;
            int gr = g8 * ((glow >> 16) & 0xFF) / 255;
            int gg = g8 * ((glow >> 8) & 0xFF) / 255;
            int gb = g8 * (glow & 0xFF) / 255;
            color = ColorRGB8.fromRGB8(Math.max(gr, color.red), Math.max(gg, color.green), Math.max(gb, color.blue));
        }
        return PackedLightData.packData(skyLight, color);
    }

    public static int computeWorldEntityLight(Entity entity, float partialTicks) {
        Vec3 probe = entity.getLightProbePosition(partialTicks);
        BlockPos blockpos = BlockPos.containing(probe);
        SampledEntityLight base = sampleBaseLight(entity, partialTicks, blockpos, probe);
        return finalizeEntityLight(entity, base.skyLight(), base.color());
    }
}
