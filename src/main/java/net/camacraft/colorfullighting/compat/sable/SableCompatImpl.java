package net.camacraft.colorfullighting.compat.sable;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.companion.math.Pose3dc;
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
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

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

    /**
     * Exact closed-form world -> sublevel-plot affine rows matching {@link Pose3dc#transformPositionInverse}:
     * {@code local = S^-1 * R(q)^T * (world - pos) + rotPt = L * world + (rotPt - L * pos)}.
     *
     * <p>We normalize {@code q} in double precision and avoid {@code bakeIntoMatrix().invert()} because
     * Sable plot coordinates live near {@code ~2e7}. In JOML, {@code Matrix4d.scale(1, 1, 1)} preserves
     * {@code PROPERTY_ORTHONORMAL}, so {@code invert()} uses {@code R^T} rather than {@code R^-1}; any
     * {@code 1e-7} quaternion norm drift from float32/interpolated physics snapshots gets multiplied by
     * {@code rotPt (~2e7)} and shifts the inverted transform by several blocks.
     */
    private static double[] worldToShipRows(Pose3dc pose) {
        Vector3dc pos = pose.position();
        Vector3dc rotPt = pose.rotationPoint();
        Vector3dc scale = pose.scale();
        Quaterniondc o = pose.orientation();

        double qx = o.x(), qy = o.y(), qz = o.z(), qw = o.w();
        double lenSq = qx * qx + qy * qy + qz * qz + qw * qw;
        if (lenSq > 1.0e-18) {
            double invLen = 1.0 / Math.sqrt(lenSq);
            qx *= invLen;
            qy *= invLen;
            qz *= invLen;
            qw *= invLen;
        } else {
            qx = qy = qz = 0.0;
            qw = 1.0;
        }

        double xx = qx * qx, yy = qy * qy, zz = qz * qz;
        double xy = qx * qy, xz = qx * qz, yz = qy * qz;
        double xw = qx * qw, yw = qy * qw, zw = qz * qw;
        // Forward rotation matrix R (row-major: r_row_col)
        double r00 = 1.0 - 2.0 * (yy + zz), r01 = 2.0 * (xy - zw),       r02 = 2.0 * (xz + yw);
        double r10 = 2.0 * (xy + zw),       r11 = 1.0 - 2.0 * (xx + zz), r12 = 2.0 * (yz - xw);
        double r20 = 2.0 * (xz - yw),       r21 = 2.0 * (yz + xw),       r22 = 1.0 - 2.0 * (xx + yy);

        double invSx = Math.abs(scale.x()) > 1.0e-12 ? 1.0 / scale.x() : 1.0;
        double invSy = Math.abs(scale.y()) > 1.0e-12 ? 1.0 / scale.y() : 1.0;
        double invSz = Math.abs(scale.z()) > 1.0e-12 ? 1.0 / scale.z() : 1.0;

        // L = S^-1 * R^T (row i of R^T is column i of R)
        double l00 = r00 * invSx, l01 = r10 * invSx, l02 = r20 * invSx;
        double l10 = r01 * invSy, l11 = r11 * invSy, l12 = r21 * invSy;
        double l20 = r02 * invSz, l21 = r12 * invSz, l22 = r22 * invSz;

        double px = pos.x(), py = pos.y(), pz = pos.z();
        double tx = rotPt.x() - (l00 * px + l01 * py + l02 * pz);
        double ty = rotPt.y() - (l10 * px + l11 * py + l12 * pz);
        double tz = rotPt.z() - (l20 * px + l21 * py + l22 * pz);

        return new double[]{
                l00, l01, l02, tx,
                l10, l11, l12, ty,
                l20, l21, l22, tz
        };
    }

    /**
     * Exact closed-form sublevel-plot -> world affine rows matching {@link Pose3dc#transformPosition}:
     * {@code world = R(q) * S * (local - rotPt) + pos = M * local + (pos - M * rotPt)},
     * with {@code q} normalized in double precision.
     */
    private static double[] shipToWorldRows(Pose3dc pose) {
        Vector3dc pos = pose.position();
        Vector3dc rotPt = pose.rotationPoint();
        Vector3dc scale = pose.scale();
        Quaterniondc o = pose.orientation();

        double qx = o.x(), qy = o.y(), qz = o.z(), qw = o.w();
        double lenSq = qx * qx + qy * qy + qz * qz + qw * qw;
        if (lenSq > 1.0e-18) {
            double invLen = 1.0 / Math.sqrt(lenSq);
            qx *= invLen;
            qy *= invLen;
            qz *= invLen;
            qw *= invLen;
        } else {
            qx = qy = qz = 0.0;
            qw = 1.0;
        }

        double xx = qx * qx, yy = qy * qy, zz = qz * qz;
        double xy = qx * qy, xz = qx * qz, yz = qy * qz;
        double xw = qx * qw, yw = qy * qw, zw = qz * qw;
        double sx = scale.x(), sy = scale.y(), sz = scale.z();

        double m00 = (1.0 - 2.0 * (yy + zz)) * sx, m01 = (2.0 * (xy - zw)) * sy,       m02 = (2.0 * (xz + yw)) * sz;
        double m10 = (2.0 * (xy + zw)) * sx,       m11 = (1.0 - 2.0 * (xx + zz)) * sy, m12 = (2.0 * (yz - xw)) * sz;
        double m20 = (2.0 * (xz - yw)) * sx,       m21 = (2.0 * (yz + xw)) * sy,       m22 = (1.0 - 2.0 * (xx + yy)) * sz;

        double rx = rotPt.x(), ry = rotPt.y(), rz = rotPt.z();
        double tx = pos.x() - (m00 * rx + m01 * ry + m02 * rz);
        double ty = pos.y() - (m10 * rx + m11 * ry + m12 * rz);
        double tz = pos.z() - (m20 * rx + m21 * ry + m22 * rz);

        return new double[]{
                m00, m01, m02, tx,
                m10, m11, m12, ty,
                m20, m21, m22, tz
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
        return worldToShipRows(clientSub.renderPose());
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
                Pose3dc logicalPose = sub.logicalPose();
                mirrors.add(new VsCompat.ShipMirror(
                        id,
                        localBounds.minX(), localBounds.minY(), localBounds.minZ(),
                        localBounds.maxX() + 1, localBounds.maxY() + 1, localBounds.maxZ() + 1,
                        worldBounds.minX(), worldBounds.minY(), worldBounds.minZ(),
                        worldBounds.maxX(), worldBounds.maxY(), worldBounds.maxZ(),
                        shipToWorldRows(logicalPose),
                        worldToShipRows(logicalPose)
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
