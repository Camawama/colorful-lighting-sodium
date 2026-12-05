package net.camacraft.colorfullighting.compat.sable;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.ClientLevelPlot;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.ViewArea;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.camacraft.colorfullighting.common.util.ColorRGB8;
import net.camacraft.colorfullighting.common.util.EntityLightHelper;
import net.camacraft.colorfullighting.compat.valkyrienskies.VsCompat;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sable 2.0+ sublevel compatibility (also covers Create Aeronautics vehicles/airships).
 *
 * <p>Keeps a {@link ColoredLightEngine.LightRegion}, empty-chunk snapshot, and coordinate mirror
 * alive for every loaded {@link ClientSubLevel}, enabling colored light propagation inside sublevel
 * plots, cross-boundary world <-> sublevel light mirroring, bloom on moving airships, and
 * sublevel-aware colored entity lighting.
 */
final class SableCompatImpl implements SableCompat.Handler {
    private static final long SABLE_ID_TAG = 1L << 62;

    private final VsCompat compat;
    private final Map<Long, TrackedSubLevel> tracked = new HashMap<>();
    private final Map<Long, UUID> idToUuid = new ConcurrentHashMap<>();
    private final Matrix4d scratchShipToWorld = new Matrix4d();
    private final Matrix4d scratchWorldToShip = new Matrix4d();

    private record SubLevelShape(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, int loadedChunkCount) {}
    private record TrackedSubLevel(SubLevelShape shape, VsCompat.ShipSnapshot snapshot, ColoredLightEngine.LightRegion region) {}

    SableCompatImpl(VsCompat compat) {
        this.compat = compat;
    }

    private static long subLevelId(ClientSubLevel sub) {
        UUID uuid = sub.getUniqueId();
        if (uuid != null) {
            return (uuid.getMostSignificantBits() ^ uuid.getLeastSignificantBits()) | SABLE_ID_TAG;
        }
        return ((long) System.identityHashCode(sub)) | SABLE_ID_TAG;
    }

    private static double[] affineRows(Matrix4dc m) {
        return new double[]{
                m.m00(), m.m10(), m.m20(), m.m30(),
                m.m01(), m.m11(), m.m21(), m.m31(),
                m.m02(), m.m12(), m.m22(), m.m32()
        };
    }

    @Override
    @Nullable
    public double[] renderWorldToShip(Level level, long shipId) {
        if (!(level instanceof ClientLevel clientLevel)) return null;
        UUID uuid = idToUuid.get(shipId);
        if (uuid == null) return null;
        ClientSubLevelContainer container = SubLevelContainer.getContainer(clientLevel);
        if (container == null) return null;
        SubLevel found = container.getSubLevel(uuid);
        if (!(found instanceof ClientSubLevel clientSub) || clientSub.isRemoved()) return null;
        Matrix4d m = clientSub.renderPose().bakeIntoMatrix(new Matrix4d());
        m.invert();
        return affineRows(m);
    }

    @Override
    public void tick(Level level) {
        if (!(level instanceof ClientLevel clientLevel)) return;
        ColoredLightEngine engine = ((LevelAttachments) level).colorfullighting$getEngine();
        if (engine == null) {
            if (!tracked.isEmpty()) {
                tracked.clear();
                idToUuid.clear();
                compat.publish(new VsCompat.ShipSnapshot[0]);
            }
            compat.publishMirrors(new VsCompat.ShipMirror[0]);
            return;
        }

        ClientSubLevelContainer container = SubLevelContainer.getContainer(clientLevel);
        List<ClientSubLevel> subLevels = container != null ? container.getAllSubLevels() : List.of();

        boolean snapshotChanged = false;
        Set<Long> seen = new HashSet<>();
        List<VsCompat.ShipMirror> mirrors = new ArrayList<>();

        for (ClientSubLevel sub : subLevels) {
            if (sub == null || sub.isRemoved()) continue;
            ClientLevelPlot plot = sub.getPlot();
            if (plot == null) continue;
            Collection<PlotChunkHolder> loadedHolders = plot.getLoadedChunks();
            BoundingBox3ic localBounds = plot.getBoundingBox();
            if (loadedHolders == null || loadedHolders.isEmpty() || localBounds == null) continue;
            if (localBounds.minX() > localBounds.maxX()
                    || localBounds.minY() > localBounds.maxY()
                    || localBounds.minZ() > localBounds.maxZ()) {
                continue;
            }

            long id = subLevelId(sub);
            seen.add(id);
            UUID uuid = sub.getUniqueId();
            if (uuid != null) {
                idToUuid.put(id, uuid);
            }

            // Republish transforms every tick so cross-boundary light mirroring and bloom track moving/rotating sublevels.
            BoundingBox3dc worldBounds = sub.boundingBox();
            if (worldBounds != null) {
                sub.logicalPose().bakeIntoMatrix(scratchShipToWorld);
                scratchShipToWorld.invert(scratchWorldToShip);
                mirrors.add(new VsCompat.ShipMirror(
                        id,
                        localBounds.minX(), localBounds.minY(), localBounds.minZ(),
                        localBounds.maxX() + 1, localBounds.maxY() + 1, localBounds.maxZ() + 1,
                        worldBounds.minX(), worldBounds.minY(), worldBounds.minZ(),
                        worldBounds.maxX(), worldBounds.maxY(), worldBounds.maxZ(),
                        affineRows(scratchShipToWorld),
                        affineRows(scratchWorldToShip)
                ));
            }

            SubLevelShape shape = new SubLevelShape(
                    localBounds.minX(), localBounds.minY(), localBounds.minZ(),
                    localBounds.maxX(), localBounds.maxY(), localBounds.maxZ(),
                    loadedHolders.size()
            );
            TrackedSubLevel previous = tracked.get(id);
            if (previous != null && previous.shape().equals(shape)) continue;

            LongOpenHashSet activeChunks = new LongOpenHashSet();
            Set<ChunkPos> chunksToQueue = new HashSet<>();
            int minCx = localBounds.minX() >> 4;
            int minCz = localBounds.minZ() >> 4;
            int maxCx = localBounds.maxX() >> 4;
            int maxCz = localBounds.maxZ() >> 4;

            for (PlotChunkHolder holder : loadedHolders) {
                if (holder == null || holder.getChunk() == null) continue;
                ChunkPos cp = holder.getChunk().getPos();
                activeChunks.add(ChunkPos.asLong(cp.x, cp.z));
                chunksToQueue.add(cp);
                if (cp.x < minCx) minCx = cp.x;
                if (cp.z < minCz) minCz = cp.z;
                if (cp.x > maxCx) maxCx = cp.x;
                if (cp.z > maxCz) maxCz = cp.z;
            }
            if (activeChunks.isEmpty()) continue;

            // 1-chunk border around the sublevel plot's active chunks, matching ViewArea's border.
            ViewArea area = new ViewArea(minCx - 1, minCz - 1, maxCx + 1, maxCz + 1);
            tracked.put(id, new TrackedSubLevel(
                    shape,
                    new VsCompat.ShipSnapshot(area, activeChunks),
                    new ColoredLightEngine.LightRegion(area, chunksToQueue)
            ));
            snapshotChanged = true;
        }

        if (tracked.keySet().retainAll(seen)) {
            idToUuid.keySet().retainAll(seen);
            snapshotChanged = true;
        }

        compat.publishMirrors(mirrors.toArray(new VsCompat.ShipMirror[0]));

        if (snapshotChanged) {
            compat.publish(tracked.values().stream()
                    .map(TrackedSubLevel::snapshot)
                    .toArray(VsCompat.ShipSnapshot[]::new));
        }

        Map<Long, ColoredLightEngine.LightRegion> desired = new HashMap<>();
        for (Map.Entry<Long, TrackedSubLevel> entry : tracked.entrySet()) {
            desired.put(entry.getKey(), entry.getValue().region());
        }
        engine.syncExtraRegions(desired);
    }

    static void markSectionDirty(Level level, int sectionX, int sectionY, int sectionZ) {
        if (!(level instanceof ClientLevel clientLevel)) return;
        ClientSubLevelContainer container = SubLevelContainer.getContainer(clientLevel);
        if (container == null || !container.inBounds(sectionX, sectionZ)) return;
        LevelPlot plot = container.getPlot(new ChunkPos(sectionX, sectionZ));
        if (plot != null && plot.getSubLevel() instanceof ClientSubLevel clientSub) {
            var renderData = clientSub.getRenderData();
            if (renderData != null) {
                renderData.setDirty(sectionX, sectionY, sectionZ, true);
            }
        }
    }

    /**
     * Sublevel-aware colored entity lighting. Mirrors Sable's {@code EntityRendererMixin} sky-light
     * occlusion walk and nearby sublevel light sampling, but preserves full RGB colored light
     * instead of collapsing through {@code LightTexture.pack(block, sky)}.
     */
    static int getEntityPackedLight(Entity entity, float partialTicks) {
        Level level = entity.level();
        ColoredLightEngine engine = ((LevelAttachments) level).colorfullighting$getEngine();

        Vec3 probeOffset = entity.getLightProbePosition(partialTicks).subtract(entity.getEyePosition(partialTicks));
        Vec3 eyePos = Sable.HELPER.getEyePositionInterpolated(entity, partialTicks);
        Vec3 worldProbe = eyePos.add(probeOffset);
        BlockPos probeBlockPos = BlockPos.containing(worldProbe);

        EntityLightHelper.SampledEntityLight base = EntityLightHelper.sampleBaseLight(entity, partialTicks, probeBlockPos, worldProbe);
        int skyLight = base.skyLight();
        int r = base.color().red;
        int g = base.color().green;
        int b = base.color().blue;

        Vector3d worldVec = new Vector3d(worldProbe.x, worldProbe.y, worldProbe.z);
        Vector3d subVec = new Vector3d();
        BlockPos.MutableBlockPos subBlockPos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos walkPos = new BlockPos.MutableBlockPos();

        // 1. Sky-light occlusion from intersecting sublevels (e.g. standing under an airship)
        for (SubLevel sub : Sable.HELPER.getAllIntersecting(level, new BoundingBox3d(probeBlockPos))) {
            if (!(sub instanceof ClientSubLevel clientSub) || clientSub.isRemoved()) continue;
            LevelPlot plot = clientSub.getPlot();
            if (plot == null) continue;
            BoundingBox3ic plotBounds = plot.getBoundingBox();
            if (plotBounds == null) continue;

            clientSub.renderPose().transformPositionInverse(worldVec, subVec);
            subBlockPos.set(subVec.x, subVec.y, subVec.z);
            walkPos.setWithOffset(subBlockPos, Direction.UP);
            boolean occluded = false;
            while (walkPos.getY() >= plotBounds.minY()) {
                if (!level.getBlockState(walkPos).isAir()) {
                    occluded = true;
                    break;
                }
                walkPos.move(Direction.DOWN);
            }
            if (occluded) {
                int subSky = clientSub.scaleSkyLight(level.getBrightness(LightLayer.SKY, subBlockPos));
                skyLight = Math.min(skyLight, Math.max(0, Math.min(15, subSky)));
            }
        }

        // 2. Colored block light emitted by nearby / enclosing sublevels
        if (engine != null) {
            for (SubLevel sub : Sable.HELPER.getAllIntersecting(level, new BoundingBox3d(probeBlockPos).expand(2.0))) {
                if (!(sub instanceof ClientSubLevel clientSub) || clientSub.isRemoved()) continue;
                LevelPlot plot = clientSub.getPlot();
                if (plot == null) continue;

                clientSub.renderPose().transformPositionInverse(worldVec, subVec);
                if (!plot.contains(subVec)) continue;

                ColorRGB8 subColor = engine.sampleTrilinearLightColor(new Vec3(subVec.x, subVec.y, subVec.z));
                if (subColor.red > r) r = subColor.red;
                if (subColor.green > g) g = subColor.green;
                if (subColor.blue > b) b = subColor.blue;
            }
        }

        return EntityLightHelper.finalizeEntityLight(entity, skyLight, ColorRGB8.fromRGB8(r, g, b));
    }
}
