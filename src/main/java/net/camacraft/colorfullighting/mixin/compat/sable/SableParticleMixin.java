package net.camacraft.colorfullighting.mixin.compat.sable;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.mixinterface.particle.ParticleExtension;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.camacraft.colorfullighting.common.util.PackedLightData;
import net.camacraft.colorfullighting.compat.sable.SableCompat;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.List;

/**
 * Prevents Sable's {@code ParticleMixin#sable$checkSubLevelLightColor} (priority 1000) from
 * replacing particle light with scalar {@code LightTexture.pack(block, sky)} whenever a particle
 * is on or near a Sable sublevel.
 *
 * <p>Instead combines main-world colored light with sublevel colored block light (per-channel RGB
 * max) and applies Sable's sublevel sky-light occlusion walk via {@link PackedLightData}.
 */
@Pseudo
@Mixin(value = Particle.class, priority = 1500)
public abstract class SableParticleMixin {
    @Shadow
    @Final
    protected ClientLevel level;

    @Shadow
    protected double x;

    @Shadow
    protected double y;

    @Shadow
    protected double z;

    @Unique
    private List<ClientSubLevel> colorfullighting$nearbySubLevels;

    @WrapMethod(method = "getLightColor")
    private int colorfullighting$sableGetLightColor(float partialTicks, Operation<Integer> original) {
        if (!ColoredLightEngine.isEnabled()
                || !SableCompat.isAvailable()
                || this.level == null
                || !(this.level instanceof LevelAttachments attachments)
                || attachments.colorfullighting$getEngine() == null) {
            return original.call(partialTicks);
        }

        BlockPos pos = BlockPos.containing(this.x, this.y, this.z);
        if (!this.level.hasChunkAt(pos)) {
            return 0;
        }

        int baseLight = LevelRenderer.getLightColor(this.level, pos);
        if (this.level.getBlockState(pos).emissiveRendering(this.level, pos)) {
            return baseLight;
        }

        SubLevel tracking = ((Object) this instanceof ParticleExtension ext) ? ext.sable$getTrackingSubLevel() : null;
        if (tracking instanceof ClientSubLevel trackingSub) {
            if (trackingSub.isRemoved()) {
                return baseLight;
            }
            PackedLightData combined = PackedLightData.unpackData(baseLight);
            colorfullighting$applySubLevel(
                    combined,
                    trackingSub,
                    new Vector3d(this.x, this.y, this.z),
                    new Vector3d(),
                    new BlockPos.MutableBlockPos(),
                    new BlockPos.MutableBlockPos()
            );
            return PackedLightData.packData(combined.skyLight4, combined.red8, combined.green8, combined.blue8);
        }

        if (this.colorfullighting$nearbySubLevels == null) {
            List<ClientSubLevel> nearby = new ObjectArrayList<>(4);
            for (SubLevel sub : Sable.HELPER.getAllIntersecting(this.level, new BoundingBox3d(pos).expand(8.0))) {
                if (sub instanceof ClientSubLevel clientSub && !clientSub.isRemoved()) {
                    nearby.add(clientSub);
                }
            }
            this.colorfullighting$nearbySubLevels = nearby;
        }

        if (this.colorfullighting$nearbySubLevels.isEmpty()) {
            return baseLight;
        }

        BoundingBox3d queryBox = new BoundingBox3d(pos).expand(0.5);
        PackedLightData combined = null;
        Vector3d worldVec = null;
        Vector3d subVec = null;
        BlockPos.MutableBlockPos subBlockPos = null;
        BlockPos.MutableBlockPos walkPos = null;

        for (ClientSubLevel clientSub : this.colorfullighting$nearbySubLevels) {
            if (clientSub.isRemoved()) {
                continue;
            }
            BoundingBox3dc subBounds = clientSub.boundingBox();
            if (subBounds == null || !subBounds.intersects(queryBox)) {
                continue;
            }
            if (combined == null) {
                combined = PackedLightData.unpackData(baseLight);
                worldVec = new Vector3d(this.x, this.y, this.z);
                subVec = new Vector3d();
                subBlockPos = new BlockPos.MutableBlockPos();
                walkPos = new BlockPos.MutableBlockPos();
            }
            colorfullighting$applySubLevel(combined, clientSub, worldVec, subVec, subBlockPos, walkPos);
        }

        if (combined == null) {
            return baseLight;
        }
        return PackedLightData.packData(combined.skyLight4, combined.red8, combined.green8, combined.blue8);
    }

    @Unique
    private void colorfullighting$applySubLevel(
            PackedLightData acc,
            ClientSubLevel clientSub,
            Vector3d worldVec,
            Vector3d subVec,
            BlockPos.MutableBlockPos subBlockPos,
            BlockPos.MutableBlockPos walkPos
    ) {
        LevelPlot plot = clientSub.getPlot();
        if (plot == null) {
            return;
        }
        BoundingBox3ic plotBounds = plot.getBoundingBox();
        if (plotBounds == null) {
            return;
        }

        ClientLevel subLevel = clientSub.getLevel();
        if (subLevel == null) {
            subLevel = this.level;
        }

        clientSub.renderPose().transformPositionInverse(worldVec, subVec);
        subBlockPos.set(subVec.x, subVec.y, subVec.z);

        // 1. Combine sublevel colored block light per RGB channel
        if (subLevel.hasChunkAt(subBlockPos)) {
            int subPacked = LevelRenderer.getLightColor(subLevel, subBlockPos);
            PackedLightData subData = PackedLightData.unpackData(subPacked);
            if (subData.red8 > acc.red8) acc.red8 = subData.red8;
            if (subData.green8 > acc.green8) acc.green8 = subData.green8;
            if (subData.blue8 > acc.blue8) acc.blue8 = subData.blue8;
        }

        // 2. Apply Sable's sky-light occlusion walk for sublevels shadowing the particle
        int startY = Math.min(subBlockPos.getY() + 1, plotBounds.maxY());
        walkPos.set(subBlockPos.getX(), startY, subBlockPos.getZ());
        boolean occluded = false;
        int minY = plotBounds.minY();
        while (walkPos.getY() >= minY) {
            if (!subLevel.getBlockState(walkPos).isAir()) {
                occluded = true;
                break;
            }
            walkPos.move(0, -1, 0);
        }
        if (occluded) {
            int subSky = clientSub.scaleSkyLight(subLevel.getBrightness(LightLayer.SKY, subBlockPos));
            int clampedSubSky = Math.max(0, Math.min(15, subSky));
            if (clampedSubSky < acc.skyLight4) {
                acc.skyLight4 = clampedSubSky;
            }
        }
    }
}
