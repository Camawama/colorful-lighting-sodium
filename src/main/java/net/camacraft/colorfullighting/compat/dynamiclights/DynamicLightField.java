package net.camacraft.colorfullighting.compat.dynamiclights;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.camacraft.colorfullighting.ColorfulLighting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Where each dynamic light's light may go (2.10.0). Per light a cube of cells round its cell (a slab) holds, per cell, how much
 * longer the way through the blocks from the light's cell is than the straight grid way (the detour: 0 in the open, a few blocks
 * round a corner, unreachable behind a wall) and the tint picked up through filter blocks on the way; nothing of how bright. The
 * shaders and the CPU samples compute each light's own falloff at the exact point (the analytic light: round or diamond, a spot's
 * cone, at the light's position for the frame) and multiply it by the slab's answer: 1 in the open, less by the detour's share of
 * the reach left at the point, 0 where the way is too long. So in the open the light is exactly the smooth, round light of 2.8.0,
 * moving with its source every frame, and a wall still stops it, a corner still wraps and fades, glass still tints. 2.9.x stored the
 * summed light levels per cell and interpolated them, which drew a faceted light that stepped and flickered as it moved
 * (2026-11-09). A slab is rebuilt on a worker only when its light enters another cell, a spot turns more than
 * {@link #TURN_COS} allows, or the blocks under it change (the volume's cells in its box, hashed), never for a level, colour or
 * sub-block move; the propagation is a shortest-path search over the cells (six neighbours for a diamond light, twenty-six for a
 * round one or a spot, a diagonal step needing its face neighbours open), impassable through opaque cells, pruned to a spot's
 * cone plus a margin, to the slab's edge. Slabs are kept in three 3D textures by reach (up to 15, 24 and 48 blocks; units
 * {@link #TEXTURE_UNITS}), each a stack of slabs along z, uploaded whole when rebuilt. Lights whose cell is outside the block
 * volume, or beyond the slots, are left to the shaders' analytic light with nothing in the way. Sampled trilinearly half a block
 * out along the face's normal, as vanilla's smooth lighting reads the blocks in front of a face.
 */
public final class DynamicLightField {
    public static final int SIZE = VoxelOcclusion.SIZE;
    /** The slab classes: the light's cell plus this many cells each way; reaches up to 15, 24 and 48 blocks. */
    static final int[] HALF = {16, 25, 49};
    /** Slabs wanted per class (fewer when the GPU's 3D textures are too short for the stack). */
    /**
     * 2.14.5: 64 of the smallest while lamps on ships are searched in their ships' grids (each takes two slabs: its ship's grid
     * and the world's), else 32; the GPU's 3D size may allow fewer.
     */
    private static final int[] WANT_SLOTS = {"true".equalsIgnoreCase(System.getProperty("colorfullighting.shipGrid", "false")) ? 64 : 32, 16, 4};
    /**
     * The first of the three texture units the slabs are bound at: 24 since 2.10.3, {@code -Dcolorfullighting.slabTextureUnit}
     * for another. They were 12 to 14, and Chunks Fade In keeps its sky texture at 13: two samplers of different kinds on one
     * unit in one program, which a driver may refuse to draw with. It drew while the slabs were read by the vertices alone and
     * drew no terrain at all once the fragments read them too ({@link ShaderDynamicLights} names such a clash in the log).
     */
    public static final int FIRST_TEXTURE_UNIT = Math.max(8, Math.min(41, Integer.getInteger("colorfullighting.slabTextureUnit", 24)));
    public static final int[] TEXTURE_UNITS = {FIRST_TEXTURE_UNIT, FIRST_TEXTURE_UNIT + 1, FIRST_TEXTURE_UNIT + 2};
    /** A spot's propagation is pruned beyond its outer half angle plus this (degrees): it wraps a corner a little, never behind itself. */
    private static final double WRAP_MARGIN = Math.toRadians(30);
    /** The longest {@link #setUpdateInterval}: beyond half a second a walking light's shadows trail it by more than two blocks. */
    public static final int MAX_UPDATE_INTERVAL = 10;
    /** A spot's slab is rebuilt when its direction has turned more than this (the cosine of 12 degrees) from the one it was built with. */
    private static final double TURN_COS = Math.cos(Math.toRadians(12));
    /**
     * A spot light whose cone grew or shrank by more than this since its slab was built gets a new slab (2.14.3): the slab is
     * pruned to the cone it was built for plus {@link #WRAP_MARGIN}, so a beam widened past that (a zoom flashlight opened
     * up, a provider's headlight whose angle changes) was cut at the old cone's edge for as long as it stood still.
     */
    private static final double CONE_STEP = Math.toRadians(1.0);
    private static final float SQRT2 = (float) Math.sqrt(2.0), SQRT3 = (float) Math.sqrt(3.0);
    /** Switch: {@code -Dcolorfullighting.slabWorker=common} builds slabs in one batch at a time on the common pool, as 2.10.2. */
    private static final boolean OWN_WORKER = !"common".equalsIgnoreCase(System.getProperty("colorfullighting.slabWorker", "own"));
    /** Switch: {@code -Dcolorfullighting.slabSubCell=false} tints a slab from its light's cell alone, rebuilt only on a new cell, as 2.10.2. */
    private static final boolean SUB_CELL = !"false".equalsIgnoreCase(System.getProperty("colorfullighting.slabSubCell", "true"));
    /** Switch: {@code -Dcolorfullighting.slabExactPrune=false} prunes a spot's slab from its cell's centre, as 2.10.2. */
    private static final boolean EXACT_PRUNE = !"false".equalsIgnoreCase(System.getProperty("colorfullighting.slabExactPrune", "true"));
    /** A light that moved this far within its cell has its slab's tint worked out again (blocks). */
    private static final double NUDGE = 0.2;
    /**
     * The fewest ticks between two rebuilds of one moving light's slab (2.10.4, {@link #setUpdateInterval}; 1: as often as the
     * light moves). {@code -Dcolorfullighting.slabUpdateTicks} is where it starts.
     */
    private static volatile int updateInterval = Math.max(1, Math.min(MAX_UPDATE_INTERVAL, Integer.getInteger("colorfullighting.slabUpdateTicks", 1)));
    /** A spot's cells this near its position are always spread from, and so are cells this near its widened cone (cells). */
    private static final double NEAR_KEEP = 2.5, SKIRT = 1.75;
    /*
     * A spot's light goes round corners as a lamp's does: its detour weighed against the reach it has left, like a point
     * light's (2.14.14). 2.14.12 gave spots a straight line of sight (a cell lit only as far as the straight line to it was
     * open) and cut their way round a corner at three blocks of detour: hard shadows behind every block in a beam, the very
     * ray-cast shadows that were taken out on 2026-11-09, and both were worked out from the cell the light stood in, so their
     * edges jumped a block whenever the holder moved and changed with each zoom step of a flashlight. Removed, not switched:
     * dynamic light never casts straight-line shadows.
     */

    /**
     * Switch (2.14.5, off by default): {@code -Dcolorfullighting.shipGrid=true} gives a light on a moving structure (a lamp on a
     * Valkyrien Skies ship) two slabs: the structure's blocks in the structure's own grid, and the world's own blocks in the
     * world's grid (its world part), their shares multiplied. Off, its way is searched in the world's grid with the
     * structure's blocks written into it, as before. Off by default: its world parts were rebuilt as often as the old slabs
     * with ships that stir, and a lamp a ship brings still has no slab for its first frame or two.
     */
    public static final boolean SHIP_GRID = "true".equalsIgnoreCase(System.getProperty("colorfullighting.shipGrid", "false"));
    /**
     * The key bit of a structure light's second slab (2.14.5): the light in the world's grid over the world's own blocks, the
     * structure's left out. The shaders take its share times the first slab's, which holds the structure's blocks alone.
     */
    public static final long WORLD_PART = 0x0080000000000000L;
    /** A world part's slab follows its light to another cell only when the light went this far from where it was built (blocks). */
    private static final double WORLD_PART_SLACK = 1.0;
    /** The most structures whose axes the shaders take in a frame (2.14.5): a light on a ninth has no slab that frame. */
    public static final int MAX_STRUCTURES = 8;
    /** A structure's slab is looked at again when its light went this far in the world (blocks) or its axes turned this much. */
    private static final double STRUCTURE_MOVED = 0.25, STRUCTURE_TURNED = 0.05;
    /** The fewest ticks between two looks a structure's going asks for (a block changed in its box is looked at sooner). */
    private static final int STRUCTURE_POSE_TICKS = 2;

    /**
     * A light's place on a moving structure whose blocks the level keeps at other coordinates (2.14.5): the structure, the light
     * in the structure's coordinates, and the rotation from the world's axes to the structure's, row by row, of unit scale.
     */
    record Pose(long structure, double sx, double sy, double sz, float[] axes) {
        int cellX() { return (int) Math.floor(sx); }
        int cellY() { return (int) Math.floor(sy); }
        int cellZ() { return (int) Math.floor(sz); }
    }

    /**
     * One light as the field takes it: world position, level (0..15, a point light's to 31 since 2.10.1), the falloff and reach,
     * the cone for a spot, and (2.14.5) its place on a moving structure, or null.
     */
    record Light(long key, double x, double y, double z, float level, int falloff, float range, boolean spot, double dx, double dy, double dz, float outerCos,
                 @org.jetbrains.annotations.Nullable Pose pose, boolean worldOnly) {
        Light(long key, double x, double y, double z, float level, int falloff, float range, boolean spot, double dx, double dy, double dz, float outerCos,
              @org.jetbrains.annotations.Nullable Pose pose) {
            this(key, x, y, z, level, falloff, range, spot, dx, dy, dz, outerCos, pose, false);
        }

        /** The second slab of a light on a structure: the same light in the world's grid, over the world's own blocks alone. */
        Light worldPart() {
            return new Light(key ^ WORLD_PART, x, y, z, level, falloff, range, spot, dx, dy, dz, outerCos, null, true);
        }

        int cellX() { return (int) Math.floor(x); }
        int cellY() { return (int) Math.floor(y); }
        int cellZ() { return (int) Math.floor(z); }
        boolean round() { return falloff == 1 || spot; }
        /** Whether its slab is searched in its structure's grid. */
        boolean onStructure() { return pose != null && SHIP_GRID; }
        /** The cell its slab is centred on: in its structure's grid for a light on one, else the world's. */
        int slabCellX() { return onStructure() ? pose.cellX() : cellX(); }
        int slabCellY() { return onStructure() ? pose.cellY() : cellY(); }
        int slabCellZ() { return onStructure() ? pose.cellZ() : cellZ(); }
    }

    /** Whether a spot's cone differs from the one its slab was built for by more than {@link #CONE_STEP}. */
    private static boolean coneChanged(float builtCos, float nowCos) {
        if (builtCos == nowCos) return false;
        double was = Math.acos(Math.max(-1.0, Math.min(1.0, builtCos)));
        double now = Math.acos(Math.max(-1.0, Math.min(1.0, nowCos)));
        return Math.abs(now - was) > CONE_STEP;
    }

    /** One slot of one texture, holding one light's slab. Written on the render thread; the worker reads a job's copy. */
    private static final class Slab {
        final long key;
        final int cls, slot;
        /** What the uploaded data was built for: the light's cell, its kind, a spot's direction and cone, the blocks' build and their hash in the box. */
        int cellX = Integer.MIN_VALUE, cellY, cellZ;
        boolean round, spot;
        double dx, dy, dz;
        float outerCos = 1f;
        int blocksId = -1;
        long regionHash;
        boolean uploaded;
        boolean building;
        long lastSeen;
        /** The light as it was last gathered; a build takes it as it is when the build starts. */
        volatile Light latest;
        /** Its light is gone while a build of it waits: the build is skipped. */
        volatile boolean dropped;
        /** Where exactly the light was for the uploaded data, whether a filter block lies in its box, when it was built and how long that took. */
        double builtX, builtY, builtZ;
        boolean tinted;
        long builtTick;
        float buildMs;
        /** Built in its structure's grid (2.14.5): its cells are the structure's, its corner is in the structure's coordinates. */
        boolean structure;
        /** The structure's axes it was built or last checked with. */
        float[] builtAxes;
        /** A block in its box changed (in the structure, or in the world round it): it is looked at again. */
        volatile boolean structureDirty;
        /**
         * The class its light's reach asks for (2.14.12), and whether this slab is of a smaller one (its class's slots were
         * taken): then the light is drawn up to the slab's edge only, never past it with nothing in its way.
         */
        final int want;
        final boolean cut;

        Slab(long key, int cls, int slot) {
            this(key, cls, slot, cls);
        }

        Slab(long key, int cls, int slot, int want) {
            this.key = key;
            this.cls = cls;
            this.slot = slot;
            this.want = want;
            this.cut = cls < want;
        }

        int originX() { return cellX - HALF[cls]; }
        int originY() { return cellY - HALF[cls]; }
        int originZ() { return cellZ - HALF[cls]; }
    }

    /**
     * A rebuild to do: the slab, the light as it was when asked for, how urgent (0 a light in another cell or turned, 1 a light that
     * moved within its cell, 2 a check of the blocks alone), its place in the queue and when it was asked for.
     */
    private record Job(Slab slab, Light light, boolean checkOnly, int priority, long sequence, long asked) {}

    /** The level the worker reads a structure's blocks and the world round it from (2.14.5). */
    private static volatile ClientLevel workLevel;
    /** The slabs built in their structures' grids, for the block changes to look through (2.14.5). Render thread writes. */
    private static volatile Slab[] structureSlabs = new Slab[0];
    /** The volume side the search reads: the world's volume, or a structure's grid while one is built (the worker's). */
    private static int vol = SIZE;

    /**
     * A finished rebuild: the light it was built for, the slab's new data (null when the check found the blocks unchanged), the hash
     * of the blocks in its box and their build's number, whether a filter block lies in the box, the milliseconds it took.
     */
    private record Result(Job job, Light light, byte[] data, long regionHash, int blocksId, boolean tinted, float ms) {}

    private static volatile boolean enabled;
    private static final int[] textureIds = {-1, -1, -1};
    private static final int[] slots = {0, 0, 0};
    private static ByteBuffer upload;
    private static final Slab[][] bySlot = new Slab[3][];
    /** The slabs by light key: what the shaders and the CPU samples read. */
    private static final Map<Long, Slab> byKey = new ConcurrentHashMap<>();
    private static final ConcurrentLinkedQueue<Result> results = new ConcurrentLinkedQueue<>();
    private static CompletableFuture<Void> building;
    private static ClientLevel builtFor;
    /**
     * Since 2.10.6 a job's urgency and its slab's size are a head start in the queue, not a rank: a less urgent job is passed
     * by at most {@link #URGENCY_HEAD_START} jobs asked for after it per step of urgency, a larger slab by at most
     * {@link #SIZE_HEAD_START} per class. Ranked, the largest slabs were never rebuilt while the worker was full of smaller
     * ones (100 point lights and 100 beams walking at once: not one build of the largest class in ten seconds, so a long
     * beam's paths stayed where the beam had been). {@code -Dcolorfullighting.slabQueueAging=false} ranks them as before.
     */
    private static final boolean QUEUE_AGING = !"false".equalsIgnoreCase(System.getProperty("colorfullighting.slabQueueAging"));
    private static final long URGENCY_HEAD_START = 32L, SIZE_HEAD_START = 8L;
    /** The mod's own slab worker (2.10.3): the most urgent and the smallest slab first, never behind another mod's work on the common pool. */
    private static final java.util.concurrent.PriorityBlockingQueue<Job> queue = new java.util.concurrent.PriorityBlockingQueue<>(64, QUEUE_AGING
            ? java.util.Comparator.<Job>comparingLong(j -> j.sequence + j.priority * URGENCY_HEAD_START + j.slab.cls * SIZE_HEAD_START).thenComparingLong(j -> j.sequence)
            : java.util.Comparator.<Job>comparingInt(j -> j.priority).thenComparingInt(j -> j.slab.cls).thenComparingLong(j -> j.sequence));
    private static Thread worker;
    private static long sequence;
    /** Client ticks counted here (the game time stands still while the world is frozen). */
    private static long ticks;
    // what the builds cost, per class: full builds, their nanoseconds and the longest, checks that found nothing, the wait from asked to begun and the longest
    private static final long[][] stats = new long[3][8];
    private static boolean hashTinted;
    /** The latest slab data by key, for the CPU samples; the worker's output, swapped in on the render thread. */
    private static final Map<Long, byte[]> dataByKey = new ConcurrentHashMap<>();
    private static final ArrayDeque<byte[]>[] pool = new ArrayDeque[]{new ArrayDeque<>(), new ArrayDeque<>(), new ArrayDeque<>()};
    private static volatile Set<Long> held = java.util.Collections.emptySet();
    private static volatile int lightsHeld;

    // the worker's scratch: a local grid per slab (the shortest path length, the transmittance along it, a visit stamp) and a binary heap
    private static float[] bestPath = new float[0], transR = new float[0], transG = new float[0], transB = new float[0];
    /** Per cell: how much of a block the partly covered cells before it on the light's way add up to (0 after any other cell). */
    private static float[] runCover = new float[0];
    private static int[] stamp = new int[0], done = new int[0];
    private static int generation;
    private static int[] heapIdx = new int[1024];
    private static float[] heapKey = new float[1024];
    private static int heapSize;

    private DynamicLightField() {}

    public static void setEnabled(boolean value) {
        enabled = value;
        if (!value) forgetAll();
    }

    /**
     * The fewest ticks between two rebuilds of one moving light's slab, 1 to {@link #MAX_UPDATE_INTERVAL} (2.10.4). At 1 a slab
     * follows its light every tick it enters another cell, turns or, behind a filter block, moves a fifth of a block. At more,
     * where the light may go (its shadows and the tint behind glass) follows it that many ticks apart, and the light itself, its
     * place and falloff, still moves every frame. A light's first slab, a change of its kind and a change of the blocks are
     * never held back.
     */
    public static void setUpdateInterval(int ticks) {
        updateInterval = Math.max(1, Math.min(MAX_UPDATE_INTERVAL, ticks));
    }

    public static int updateInterval() {
        return updateInterval;
    }

    public static boolean enabled() {
        return enabled;
    }

    /** Whether the shaders and the CPU samples have slabs now. */
    public static boolean active() {
        return enabled && !byKey.isEmpty();
    }

    /** Whether a light (its key from the provider) has a slab the shaders and the CPU samples read. */
    public static boolean holds(long key) {
        return held.contains(key);
    }

    /** For tests: the lights with a slab now. */
    public static int lightsHeld() {
        return lightsHeld;
    }

    /** The cells a side of each class's slabs, for the shaders. */
    public static float[] slabSizes() {
        return new float[]{2 * HALF[0] + 1, 2 * HALF[1] + 1, 2 * HALF[2] + 1};
    }

    /** The slabs stacked in each class's texture, for the shaders. */
    public static float[] slabCounts() {
        return new float[]{Math.max(1, slots[0]), Math.max(1, slots[1]), Math.max(1, slots[2])};
    }

    /**
     * A light's slab for the shaders: {@code out} takes the slab's corner relative to the camera and its class times 1000 plus its
     * slot; false (and -1 in {@code out[3]}) when the light has no uploaded slab.
     */
    public static boolean slabUniform(long key, Vec3 camera, float[] out) {
        return slabUniform(key, camera, out, null, 0, 0, 0, -1);
    }

    /**
     * {@link #slabUniform(long, Vec3, float[])} for a light that may sit on a moving structure (2.14.5): {@code pose} its place on
     * it at the frame's moment, {@code x, y, z} where it is in the world then, {@code structureIndex} the row of the structures'
     * axes the shaders read it by. A slab built in the structure's grid takes its corner where the frame draws it, and its class
     * and slot gain a hundred times the structure's row plus one; without a pose or a row it has none this frame.
     */
    public static boolean slabUniform(long key, Vec3 camera, float[] out, @org.jetbrains.annotations.Nullable Pose pose, double x, double y, double z, int structureIndex) {
        Slab s = byKey.get(key);
        if (s == null || !s.uploaded) {
            out[3] = -1f;
            return false;
        }
        if (s.structure) {
            if (pose == null || structureIndex < 0 || structureIndex >= MAX_STRUCTURES) {
                out[3] = -1f;
                return false;
            }
            // the corner's place in the world: the light's, and the corner's offset from it in the structure turned back
            float[] a = pose.axes();
            double cx = s.originX() - pose.sx(), cy = s.originY() - pose.sy(), cz = s.originZ() - pose.sz();
            out[0] = (float) (x + a[0] * cx + a[3] * cy + a[6] * cz - camera.x);
            out[1] = (float) (y + a[1] * cx + a[4] * cy + a[7] * cz - camera.y);
            out[2] = (float) (z + a[2] * cx + a[5] * cy + a[8] * cz - camera.z);
            out[3] = (s.cut ? s.cls + 3 : s.cls) * 1000 + (structureIndex + 1) * 100 + s.slot;
            return true;
        }
        out[0] = (float) (s.originX() - camera.x);
        out[1] = (float) (s.originY() - camera.y);
        out[2] = (float) (s.originZ() - camera.z);
        // a slab smaller than its light's reach (2.14.12): its class plus 3, nothing drawn past its edge
        out[3] = (s.cut ? s.cls + 3 : s.cls) * 1000 + s.slot;
        return true;
    }

    /**
     * The CPU twin of the shaders' sample for one light at a block: {@code out} takes the share of the light left per channel (0..1)
     * after the detour the slab records for the block's cell and the tint on the way, given the reach the light has left there
     * ({@code remaining}, blocks). False when the light has no slab (nothing in the way, then). Thread-safe.
     */
    public static boolean visibility(long key, int blockX, int blockY, int blockZ, double remaining, float[] out) {
        Slab s = byKey.get(key);
        byte[] data = s == null ? null : dataByKey.get(key);
        if (s == null || data == null) return false;
        int half = HALF[s.cls], side = 2 * half + 1;
        int x = blockX - s.originX(), y = blockY - s.originY(), z = blockZ - s.originZ();
        if (s.structure) {
            // the block's centre in the structure's grid (2.14.5), from where its light was at the tick
            Light l = s.latest;
            Pose p = l == null ? null : l.pose();
            if (p == null) {
                out[0] = out[1] = out[2] = 1f;
                return true;
            }
            float[] a = p.axes();
            double wx = blockX + 0.5 - l.x(), wy = blockY + 0.5 - l.y(), wz = blockZ + 0.5 - l.z();
            x = (int) Math.floor(p.sx() + a[0] * wx + a[1] * wy + a[2] * wz) - s.originX();
            y = (int) Math.floor(p.sy() + a[3] * wx + a[4] * wy + a[5] * wz) - s.originY();
            z = (int) Math.floor(p.sz() + a[6] * wx + a[7] * wy + a[8] * wz) - s.originZ();
            // the share the structure's blocks leave, times the share the world's own leave (its world part)
            float r = 1f, g = 1f, b = 1f;
            if (x >= 0 && y >= 0 && z >= 0 && x < side && y < side && z < side) {
                int i = ((z * side + y) * side + x) * 4;
                float detour = (data[i + 3] & 0xFF) / 255f * half;
                float share = share(detour, remaining, half);
                r = (data[i] & 0xFF) / 255f * share;
                g = (data[i + 1] & 0xFF) / 255f * share;
                b = (data[i + 2] & 0xFF) / 255f * share;
            }
            if (visibility(key ^ WORLD_PART, blockX, blockY, blockZ, remaining, out)) {
                r *= out[0];
                g *= out[1];
                b *= out[2];
            }
            out[0] = r;
            out[1] = g;
            out[2] = b;
            return true;
        }
        if (x < 0 || y < 0 || z < 0 || x >= side || y >= side || z >= side) {
            // past a slab smaller than its light's reach: nothing (2.14.12)
            out[0] = out[1] = out[2] = s.cut ? 0f : 1f;
            return true;
        }
        int i = ((z * side + y) * side + x) * 4;
        float detour = (data[i + 3] & 0xFF) / 255f * half;
        float share = share(detour, remaining, half);
        out[0] = (data[i] & 0xFF) / 255f * share;
        out[1] = (data[i + 1] & 0xFF) / 255f * share;
        out[2] = (data[i + 2] & 0xFF) / 255f * share;
        return true;
    }

    /**
     * The share of a light a cell gets for the detour its light takes to get there (blocks), with the reach the light has left
     * there; the same as the shaders' {@code cl_dynVisibility}. The detour is weighed against the reach left, but never against
     * more than the slab's half size (2.14.14): a cell the light never reached is stored as a detour of the half size, and a beam
     * with more reach left than that (a headlight of 63 to 90 blocks, a flashlight zoomed to 90) kept 16 to 43 percent of its
     * light behind a solid floor or wall near it. With the cap such a cell gets nothing, and the share still falls continuously
     * as a detour grows (2.14.12's cut of never-reached cells to nothing made a step where the light's way round crossed the
     * slab's edge, which flickered as the light moved). A light with less reach left than the half size is weighed as before.
     */
    static float share(float detour, double remaining, int half) {
        double against = Math.min(remaining, half);
        if (against <= 1.0e-3) return 0f;
        return (float) Math.max(0.0, Math.min(1.0, 1.0 - detour / against));
    }

    /** Once a client tick, after the level's sources were gathered: gives the nearest lights slabs and rebuilds the ones that need it. */
    static void tick(ClientLevel level, List<Light> lights) {
        if (!enabled) return;
        if (builtFor != level) {
            builtFor = level;
            forgetSlabs();
        }
        byte[] blocks = VoxelOcclusion.current();
        if (blocks == null) return;
        int[] origin = VoxelOcclusion.currentOrigin();
        int blocksId = VoxelOcclusion.buildId();
        int ox = origin[0], oy = origin[1], oz = origin[2];
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        List<Light> inside = new ArrayList<>();
        boolean structures = false;
        for (Light l : lights) {
            int cx = l.cellX() - ox, cy = l.cellY() - oy, cz = l.cellZ() - oz;
            if (cx < 0 || cy < 0 || cz < 0 || cx >= SIZE || cy >= SIZE || cz >= SIZE) continue;
            inside.add(l);
            // a light on a structure has two slabs (2.14.5): its structure's blocks in the structure's grid, the world's own in the world's
            if (l.onStructure()) {
                inside.add(l.worldPart());
                structures = true;
            }
        }
        VoxelOcclusion.keepWorld(structures);
        inside.sort((a, b) -> Double.compare(dist2(a, cam), dist2(b, cam)));
        // the lights that get a slab this tick (2.14.12): a light keeps the slab it has while that slab's class has room, the
        // nearest first (a light in a smaller class than its reach asks for moves up when its own class has room); the others
        // take their own class's free slots, nearest first, and failing that a smaller class's: a slab that holds less than
        // the light's reach, the light drawn up to its edge. Before, a light past its class's slots (the fifth long beam near
        // the camera: four slots of the largest class) had no slab and was drawn with nothing in its way, through floors.
        int[] taken = new int[3];
        Map<Long, Light> wanted = new HashMap<>();
        Map<Long, Integer> assigned = new HashMap<>();
        List<Light> chosen = new ArrayList<>();
        List<Integer> chosenCls = new ArrayList<>();
        for (int pass = 0; pass < 3; pass++) {
            for (Light l : inside) {
                if (assigned.containsKey(l.key)) continue;
                int want = classOf(l);
                Slab had = byKey.get(l.key);
                int cls = -1;
                if (pass == 0) {
                    // a slab of its own class
                    if (had != null && had.want == want && had.cls == want && room(taken, want)) cls = want;
                } else if (pass == 1) {
                    // a slab of a smaller class: its own class if there is room now, else the one it has
                    if (had == null || had.want != want || had.cls >= want) continue;
                    if (room(taken, want)) cls = want;
                    else if (room(taken, had.cls)) cls = had.cls;
                } else {
                    for (int c = want; c >= 0 && cls < 0; c--) if (room(taken, c)) cls = c;
                }
                if (cls < 0) continue;
                taken[cls]++;
                assigned.put(l.key, cls);
                chosen.add(l);
                chosenCls.add(cls);
                wanted.put(l.key, l);
            }
        }
        // the lights in the volume with no slab at all (every class full): not drawn, rather than drawn through the blocks
        Set<Long> without = new HashSet<>();
        for (Light l : inside) if (!assigned.containsKey(l.key)) without.add(l.key);
        unslotted = without;
        long now = level.getGameTime();
        // slabs whose light is gone, or changed class, are freed
        for (Map.Entry<Long, Slab> e : new ArrayList<>(byKey.entrySet())) {
            Slab s = e.getValue();
            Light l = wanted.get(e.getKey());
            Integer cls = assigned.get(e.getKey());
            if (l != null && cls != null && cls == s.cls && s.want == classOf(l)) {
                s.lastSeen = now;
                s.dropped = false;
                continue;
            }
            if (s.building) {
                s.dropped = true; // freed once its build is back
                continue;
            }
            free(s);
            reason(11);
        }
        ticks++;
        boolean ownWorker = OWN_WORKER;
        boolean workerIdle = ownWorker || building == null || building.isDone();
        List<Job> jobs = new ArrayList<>();
        for (int i = 0; i < chosen.size(); i++) {
            Light l = chosen.get(i);
            int cls = chosenCls.get(i);
            Slab s = byKey.get(l.key);
            if (s == null) {
                if (bySlot[cls] == null) continue; // the textures aren't up yet (no render pass has bound them)
                int slot = freeSlot(cls);
                if (slot < 0) continue;
                s = new Slab(l.key, cls, slot, classOf(l));
                s.lastSeen = now;
                bySlot[cls][slot] = s;
                byKey.put(l.key, s);
                reason(10);
            }
            s.latest = l;
            if (!workerIdle || s.building) continue;
            boolean onStructure = l.onStructure();
            if (onStructure || s.structure) {
                // a light on a moving structure (2.14.5): its slab lies in the structure's grid, holds the structure's blocks
                // alone and moves and turns with it, so only a block of the structure in its box or another cell asks for it
                boolean fresh = s.cellX == Integer.MIN_VALUE || onStructure != s.structure;
                boolean moved = !fresh && (s.cellX != l.slabCellX() || s.cellY != l.slabCellY() || s.cellZ != l.slabCellZ()
                        || s.round != l.round() || s.spot != l.spot || l.spot && coneChanged(s.outerCos, l.outerCos));
                boolean posed = READ_WORLD_INTO_STRUCTURE && !fresh && !moved && onStructure
                        && ticks - s.builtTick >= Math.max(STRUCTURE_POSE_TICKS, updateInterval) && poseChanged(s, l);
                boolean dirty = s.structureDirty;
                if (!fresh && !moved && !posed && !dirty) continue;
                s.structureDirty = false;
                synchronized (structureStats) {
                    if (dirty) structureStats[5]++;
                    else if (posed) structureStats[6]++;
                }
                // the structure's blocks and the world round it may read the same as they did: the worker compares before it searches
                boolean check = !fresh && !moved && onStructure;
                s.building = true;
                jobs.add(new Job(s, l, check, fresh || moved ? 0 : check ? 1 : 0, sequence++, System.nanoTime()));
                continue;
            }
            // a slab that has data follows its light at most every updateInterval ticks (2.10.4); its first build never waits
            boolean due = s.cellX == Integer.MIN_VALUE || ticks - s.builtTick >= updateInterval;
            boolean moved = due && (s.cellX != l.cellX() || s.cellY != l.cellY() || s.cellZ != l.cellZ());
            // a structure's light in the world's grid (2.14.5) is rebuilt when it went a block from where it was built, not at
            // every cell border: a ship that stirs on the spot takes its lamps back and forth over one
            if (moved && l.worldOnly() && s.cellX != Integer.MIN_VALUE && Math.abs(l.x - s.builtX) < WORLD_PART_SLACK
                    && Math.abs(l.y - s.builtY) < WORLD_PART_SLACK && Math.abs(l.z - s.builtZ) < WORLD_PART_SLACK) moved = false;
            boolean kind = s.round != l.round() || s.spot != l.spot;
            boolean turned = due && l.spot && s.spot && (s.dx * l.dx + s.dy * l.dy + s.dz * l.dz) < TURN_COS;
            // a cone that changed (2.14.3): a wider one reaches past the old slab's pruning, a narrower one is rebuilt exact
            boolean reshaped = due && l.spot && s.spot && coneChanged(s.outerCos, l.outerCos);
            boolean blocksChanged = s.blocksId != blocksId;
            // a light that moved within its cell with a filter block in its box: the tint behind the block follows it (2.10.3), as
            // often as its slab's builds allow (a tick for a small slab, four for the largest)
            boolean nudged = false;
            if (SUB_CELL && due && s.tinted && !moved && !kind && !turned && !reshaped) {
                double mx = l.x - s.builtX, my = l.y - s.builtY, mz = l.z - s.builtZ;
                nudged = mx * mx + my * my + mz * mz > NUDGE * NUDGE && ticks - s.builtTick >= Math.max(1, Math.min(4, (int) Math.ceil(s.buildMs / 15f)));
            }
            if (!moved && !kind && !turned && !reshaped && !blocksChanged && !nudged) continue;
            // the blocks were rebuilt under a slab that otherwise stands: the worker hashes its box and rebuilds only on a change
            boolean checkOnly = !moved && !kind && !turned && !reshaped && !nudged && s.cellX != Integer.MIN_VALUE;
            if (s.cellX == Integer.MIN_VALUE) reason(0);
            else if (moved) {
                reason(1);
                double far = Math.max(Math.abs(l.x - s.builtX), Math.max(Math.abs(l.y - s.builtY), Math.abs(l.z - s.builtZ)));
                reason(far < 0.25 ? 12 : far < 0.5 ? 13 : far < 1.0 ? 14 : 15);
            } else if (kind) reason(2);
            else if (turned) reason(3);
            else if (reshaped) reason(4);
            else if (nudged) reason(5);
            else reason(6);
            s.building = true;
            jobs.add(new Job(s, l, checkOnly, checkOnly ? 2 : nudged ? 1 : 0, sequence++, System.nanoTime()));
        }
        Set<Long> keys = new HashSet<>();
        List<Slab> onStructures = new ArrayList<>();
        for (Slab s : byKey.values()) {
            if (s.uploaded) keys.add(s.key);
            if (s.structure) onStructures.add(s);
        }
        held = keys;
        lightsHeld = keys.size();
        workLevel = level;
        if (onStructures.size() != structureSlabs.length || !onStructures.isEmpty()) structureSlabs = onStructures.toArray(new Slab[0]);
        if (jobs.isEmpty()) return;
        if (ownWorker) {
            queue.addAll(jobs);
            if (worker == null || !worker.isAlive()) {
                worker = new Thread(DynamicLightField::work, "Colorful Lighting slabs");
                worker.setDaemon(true);
                worker.setPriority(Thread.NORM_PRIORITY - 1);
                worker.start();
            }
            return;
        }
        building = CompletableFuture.runAsync(() -> {
            for (Job job : jobs) results.add(run(job));
        });
    }

    /**
     * A light drawn this frame that has no slab and that the field doesn't know yet (2.14.5: a lamp a ship just brought, shown
     * at once): its slab is queued now instead of at the next tick, so it has one a frame or two later and a lamp inside a
     * closed hull doesn't light the outside meanwhile. Its world part with it. Nothing when it can't have one (outside the
     * volume, no free slot, the field off); the next tick takes it over as any light. Render thread.
     */
    public static void requestNow(ClientLevel level, long key, double x, double y, double z, float lvl, int falloff, float range, boolean spot,
                                  double dx, double dy, double dz, float outerCos, @org.jetbrains.annotations.Nullable Pose pose) {
        if (!enabled || !OWN_WORKER || byKey.containsKey(key) || builtFor != level) return;
        if (VoxelOcclusion.current() == null) return;
        int[] origin = VoxelOcclusion.currentOrigin();
        Light l = new Light(key, x, y, z, Math.min(31f, lvl), falloff, Math.max(1f, range), spot, dx, dy, dz, outerCos, SHIP_GRID ? pose : null);
        int cx = l.cellX() - origin[0], cy = l.cellY() - origin[1], cz = l.cellZ() - origin[2];
        if (cx < 0 || cy < 0 || cz < 0 || cx >= SIZE || cy >= SIZE || cz >= SIZE) return;
        workLevel = level;
        queueNow(l, level);
        if (l.onStructure()) {
            VoxelOcclusion.keepWorld(true);
            queueNow(l.worldPart(), level);
        }
    }

    private static void queueNow(Light l, ClientLevel level) {
        if (byKey.containsKey(l.key)) return;
        int want = classOf(l), cls = -1, slot = -1;
        for (int c = want; c >= 0 && slot < 0; c--) {
            if (bySlot[c] == null) continue;
            slot = freeSlot(c);
            cls = c;
        }
        if (slot < 0) return;
        Slab s = new Slab(l.key, cls, slot, want);
        s.lastSeen = level.getGameTime();
        s.latest = l;
        s.building = true;
        bySlot[cls][slot] = s;
        byKey.put(l.key, s);
        synchronized (structureStats) {
            structureStats[7]++;
        }
        queue.add(new Job(s, l, false, 0, sequence++, System.nanoTime()));
        if (worker == null || !worker.isAlive()) {
            worker = new Thread(DynamicLightField::work, "Colorful Lighting slabs");
            worker.setDaemon(true);
            worker.setPriority(Thread.NORM_PRIORITY - 1);
            worker.start();
        }
    }

    private static void work() {
        while (true) {
            Job job;
            try {
                job = queue.take();
            } catch (InterruptedException e) {
                return;
            }
            results.add(run(job));
        }
    }

    /**
     * Why slabs were asked for and what came of it, for tests (2.14.5): {first builds, another cell, another kind, turned,
     * reshaped, nudged, a check after the blocks were rebuilt, checks that found the box unchanged, checks that found it
     * changed, of those with the light in another cell than the slab's, slabs made, slabs freed, cell changes by under 0.25
     * blocks from where the slab was built, under 0.5, under 1, further}.
     */
    private static final long[] reasons = new long[16];

    private static void reason(int i) {
        synchronized (reasons) {
            reasons[i]++;
        }
    }

    public static String reasonStats() {
        synchronized (reasons) {
            long[] r = reasons;
            return String.format(java.util.Locale.ROOT, "first %d, cell %d (by <0.25 %d, <0.5 %d, <1 %d, >=1 %d), kind %d, turned %d, reshaped %d, nudged %d, checks %d "
                    + "(unchanged %d, changed %d, of those in another cell %d), made %d, freed %d", r[0], r[1], r[12], r[13], r[14], r[15], r[2], r[3], r[4], r[5], r[6],
                    r[7], r[8], r[9], r[10], r[11]);
        }
    }

    public static void resetReasonStats() {
        synchronized (reasons) {
            Arrays.fill(reasons, 0L);
        }
    }

    private static Result run(Job job) {
        try {
            return build(job);
        } catch (RuntimeException | Error e) {
            ColorfulLighting.LOGGER.warn("Building a dynamic light's slab failed; the light shines through everything this tick", e);
            // with the blocks' number of now, so the slab waits for a change instead of failing every tick
            return new Result(job, job.light, null, job.slab.regionHash, VoxelOcclusion.buildId(), job.slab.tinted, 0f);
        }
    }

    /**
     * For tests: per slab class, full builds, their mean and longest milliseconds, checks that found nothing, the mean and longest
     * wait before a build began, and the uploads to the texture with their mean milliseconds on the render thread.
     */
    public static String stats() {
        StringBuilder sb = new StringBuilder();
        synchronized (stats) {
            for (int c = 0; c < 3; c++) {
                long[] s = stats[c];
                long jobs = s[0] + s[3];
                sb.append(String.format(java.util.Locale.ROOT, "%sclass %d: %d builds, %.2f ms mean, %.2f ms longest, %d checks, wait %.2f ms mean, %.2f ms longest, %d uploads, %.3f ms mean", c == 0 ? "" : "; ",
                        c, s[0], s[0] == 0 ? 0.0 : s[1] / 1.0e6 / s[0], s[2] / 1.0e6, s[3], jobs == 0 ? 0.0 : s[4] / 1.0e6 / jobs, s[5] / 1.0e6,
                        s[6], s[6] == 0 ? 0.0 : s[7] / 1.0e6 / s[6]));
            }
        }
        return sb.toString();
    }

    /**
     * For tests: per slab class {builds, their nanoseconds, the longest, checks that found nothing, the nanoseconds waited before
     * builds and checks began, the longest wait, uploads, their nanoseconds on the render thread}.
     */
    public static long[][] statsRaw() {
        long[][] out = new long[3][];
        synchronized (stats) {
            for (int c = 0; c < 3; c++) out[c] = stats[c].clone();
        }
        return out;
    }

    public static void resetStats() {
        synchronized (stats) {
            for (long[] s : stats) Arrays.fill(s, 0L);
        }
    }

    /** Whether a structure's light went far enough in the world, or its structure turned enough, for the world round it to shift. */
    private static boolean poseChanged(Slab s, Light l) {
        double mx = l.x - s.builtX, my = l.y - s.builtY, mz = l.z - s.builtZ;
        if (mx * mx + my * my + mz * mz > STRUCTURE_MOVED * STRUCTURE_MOVED) return true;
        float[] was = s.builtAxes, now = l.pose.axes();
        if (was == null) return true;
        for (int i = 0; i < 9; i++) if (Math.abs(was[i] - now[i]) > STRUCTURE_TURNED) return true;
        return false;
    }

    /**
     * A block changed on this client (2.14.5, with {@link VoxelOcclusion#blockChanged}): a slab built in a structure's grid whose
     * box holds the place, in the structure's coordinates or in the world round its light, is looked at again. Nothing when no
     * light has such a slab. Render thread.
     */
    public static void blockChanged(int x, int y, int z) {
        Slab[] slabs = structureSlabs;
        if (slabs.length == 0) return;
        for (Slab s : slabs) {
            int half = HALF[s.cls];
            if (x >= s.originX() && y >= s.originY() && z >= s.originZ() && x <= s.cellX + half && y <= s.cellY + half && z <= s.cellZ + half) {
                s.structureDirty = true;
                continue;
            }
            if (!READ_WORLD_INTO_STRUCTURE) continue; // the world's blocks are its world part's, which the volume's builds look after
            // in the world round the light: within the slab's reach of where it was built
            double dx = x + 0.5 - s.builtX, dy = y + 0.5 - s.builtY, dz = z + 0.5 - s.builtZ;
            double reach = half * 1.75;
            if (dx * dx + dy * dy + dz * dz <= reach * reach) s.structureDirty = true;
        }
    }

    /**
     * A chunk came to this client (2.14.5): a slab built in a structure's grid whose box reaches into it, in the structure's
     * coordinates (a ship's chunk, which comes after the ship itself may) or in the world round its light, is looked at again.
     */
    public static void chunkLoaded(int chunkX, int chunkZ) {
        Slab[] slabs = structureSlabs;
        if (slabs.length == 0) return;
        int x0 = chunkX << 4, z0 = chunkZ << 4;
        for (Slab s : slabs) {
            int half = HALF[s.cls];
            if (x0 + 15 >= s.originX() && x0 <= s.cellX + half && z0 + 15 >= s.originZ() && z0 <= s.cellZ + half) {
                s.structureDirty = true;
                continue;
            }
            if (!READ_WORLD_INTO_STRUCTURE) continue;
            double dx = Math.max(0.0, Math.max(x0 - s.builtX, s.builtX - (x0 + 16))), dz = Math.max(0.0, Math.max(z0 - s.builtZ, s.builtZ - (z0 + 16)));
            double reach = half * 1.75;
            if (dx * dx + dz * dz <= reach * reach) s.structureDirty = true;
        }
    }

    /** Whether a light's uploaded slab lies in its structure's grid (its uniform then needs the structure's axes). */
    public static boolean structureSlab(long key) {
        Slab s = byKey.get(key);
        return s != null && s.uploaded && s.structure;
    }

    /** Whether a class has a slot left this tick (its textures bound and its slots not all taken). */
    private static boolean room(int[] taken, int cls) {
        return bySlot[cls] != null && taken[cls] < slots[cls];
    }

    /** The lights in the block volume that got no slab at the last tick, every class being full (2.14.12). */
    private static volatile Set<Long> unslotted = Set.of();

    /**
     * Whether a light is in the block volume with no slab to be had (2.14.12): it is not drawn (the shaders take its level as 0,
     * the samples leave it out) rather than drawn with nothing in its way. A light the field hasn't seen yet, or whose slab is
     * being built, is not one of them.
     */
    public static boolean unslotted(long key) {
        return enabled && unslotted.contains(key);
    }

    /** The slab class a light's reach wants (0 to 2); a reach beyond the largest is cut to it. */
    private static int classOf(Light l) {
        int reach = (int) Math.ceil(Math.max(1f, l.range));
        if (reach <= HALF[0] - 1) return 0;
        if (reach <= HALF[1] - 1) return 1;
        return 2;
    }

    private static int freeSlot(int cls) {
        Slab[] arr = bySlot[cls];
        if (arr == null) return -1;
        for (int i = 0; i < arr.length; i++) if (arr[i] == null) return i;
        return -1;
    }

    private static void free(Slab s) {
        byKey.remove(s.key);
        byte[] data = dataByKey.remove(s.key);
        if (data != null) recycle(s.cls, data);
        if (bySlot[s.cls] != null && s.slot < bySlot[s.cls].length && bySlot[s.cls][s.slot] == s) bySlot[s.cls][s.slot] = null;
    }

    private static void recycle(int cls, byte[] data) {
        synchronized (pool) {
            if (pool[cls].size() < 4) pool[cls].push(data);
        }
    }

    private static byte[] take(int cls) {
        synchronized (pool) {
            byte[] b = pool[cls].poll();
            if (b != null) return b;
        }
        int side = 2 * HALF[cls] + 1;
        return new byte[side * side * side * 4];
    }

    private static double dist2(Light l, Vec3 cam) {
        double dx = l.x - cam.x, dy = l.y - cam.y, dz = l.z - cam.z;
        return dx * dx + dy * dy + dz * dz;
    }

    // ---- the worker ----

    private static Result build(Job job) {
        long start = System.nanoTime();
        Slab slab = job.slab;
        // the light as it is now, not as it was when the build was asked for
        Light l = slab.latest;
        if (l == null || classOf(l) != slab.want) l = job.light;
        // a check alone stands only while the light is where the check was asked for
        boolean checkOnly = job.checkOnly && l.cellX() == job.light.cellX() && l.cellY() == job.light.cellY() && l.cellZ() == job.light.cellZ()
                && l.round() == job.light.round() && l.spot == job.light.spot;
        int cls = slab.cls, half = HALF[cls];
        // nothing changes on the slab: whatever asked for the build is asked again should the light come back
        if (slab.dropped) return new Result(job, l, null, slab.regionHash, slab.blocksId, slab.tinted, 0f);
        if (l.onStructure()) return buildOnStructure(job, l, job.checkOnly && slab.structure && l.slabCellX() == slab.cellX
                && l.slabCellY() == slab.cellY && l.slabCellZ() == slab.cellZ, start);
        VoxelOcclusion.Snapshot snap = VoxelOcclusion.pinLatest();
        try {
            if (snap == null) return new Result(job, l, null, slab.regionHash, slab.blocksId, slab.tinted, 0f);
            // a structure light's world part reads the world's own blocks (2.14.5), the whole volume when none are kept apart yet
            byte[] blocks = l.worldOnly() && snap.world() != null ? snap.world() : snap.data();
            int ox = snap.x(), oy = snap.y(), oz = snap.z();
            long hash = regionHash(blocks, ox, oy, oz, l.cellX() - half, l.cellY() - half, l.cellZ() - half, 2 * half + 1);
            boolean tinted = hashTinted;
            if (checkOnly && hash == slab.regionHash) {
                synchronized (stats) {
                    stats[cls][3]++;
                    stats[cls][4] += start - job.asked;
                    stats[cls][5] = Math.max(stats[cls][5], start - job.asked);
                }
                reason(7);
                return new Result(job, l, null, hash, snap.id(), tinted, 0f);
            }
            if (job.checkOnly) {
                reason(8);
                if (l.cellX() != slab.cellX || l.cellY() != slab.cellY || l.cellZ() != slab.cellZ) reason(9);
            }
            byte[] out = take(cls);
            propagate(l, half, blocks, ox, oy, oz, out, tinted);
            dilate(blocks, ox, oy, oz, l.cellX() - half, l.cellY() - half, l.cellZ() - half, 2 * half + 1, out);
            long took = System.nanoTime() - start;
            synchronized (stats) {
                stats[cls][0]++;
                stats[cls][1] += took;
                stats[cls][2] = Math.max(stats[cls][2], took);
                stats[cls][4] += start - job.asked;
                stats[cls][5] = Math.max(stats[cls][5], start - job.asked);
            }
            return new Result(job, l, out, hash, snap.id(), tinted, took / 1.0e6f);
        } finally {
            VoxelOcclusion.unpin();
        }
    }

    // ---- slabs in a structure's grid (2.14.5) ----

    /**
     * Switch: {@code -Dcolorfullighting.shipGridWorld=true} reads the world's blocks into a structure's grid too, in one slab, as
     * the first build of 2.14.5 did (no world part). The ground under a turning ship then flickers.
     */
    private static final boolean READ_WORLD_INTO_STRUCTURE = Boolean.getBoolean("colorfullighting.shipGridWorld");

    /** The structures' grids being built into, by class: the worker's. */
    private static final byte[][] structureGrids = new byte[3][];
    /**
     * {builds, their nanoseconds, the longest, checks that found the grid unchanged, the nanoseconds reading the grids, looks a
     * changed block asked for, looks the structure's going asked for}.
     */
    private static final long[] structureStats = new long[8];

    /**
     * For tests: the slabs built in structures' grids since the last reset: builds, their mean and longest milliseconds, checks
     * that found the structure and the world round it unchanged (no search, no upload), and the mean milliseconds of reading a
     * grid.
     */
    public static String structureStats() {
        synchronized (structureStats) {
            long b = structureStats[0], c = structureStats[3];
            return String.format(java.util.Locale.ROOT, "%d builds, %.2f ms mean, %.2f ms longest, %d unchanged, read %.2f ms mean, asked by %d block changes and %d moves, %d queued at a frame", b,
                    b == 0 ? 0.0 : structureStats[1] / 1.0e6 / b, structureStats[2] / 1.0e6, c, b + c == 0 ? 0.0 : structureStats[4] / 1.0e6 / (b + c),
                    structureStats[5], structureStats[6], structureStats[7]);
        }
    }

    public static void resetStructureStats() {
        synchronized (structureStats) {
            Arrays.fill(structureStats, 0L);
        }
    }

    /**
     * A slab in its structure's grid (2.14.5). The cells are the structure's own, along its axes: each holds the structure's block
     * there (read from the level at the structure's coordinates, as a ship's blocks are kept in the shipyard), or where the
     * structure has none, the world's block where the cell's centre is drawn now. The search then runs over that grid as over
     * the world's volume, so the structure's walls stop the light exactly however it is turned, and the world's blocks it shines
     * onto stop it as they lie under the structure, to a cell of the structure's grid. A check reads the grid again and searches
     * only when it reads differently (the structure flying through open air reads the same).
     */
    private static Result buildOnStructure(Job job, Light l, boolean checkOnly, long start) {
        Slab slab = job.slab;
        int cls = slab.cls, half = HALF[cls], d = 2 * half + 1;
        ClientLevel level = workLevel;
        Pose p = l.pose();
        if (level == null || p == null) return new Result(job, l, null, slab.regionHash, slab.blocksId, slab.tinted, 0f);
        int bx = p.cellX() - half, by = p.cellY() - half, bz = p.cellZ() - half;
        byte[] grid = structureGrids[cls];
        if (grid == null) grid = structureGrids[cls] = new byte[d * d * d * 4];
        long readStart = System.nanoTime();
        long hash = readStructure(level, l, p, bx, by, bz, d, grid);
        boolean tinted = hashTinted;
        long read = System.nanoTime() - readStart;
        if (checkOnly && hash == slab.regionHash) {
            synchronized (structureStats) {
                structureStats[3]++;
                structureStats[4] += read;
            }
            return new Result(job, l, null, hash, slab.blocksId, tinted, 0f);
        }
        // the light in the structure's grid: its place there, a spot's axis turned into the structure's axes
        float[] a = p.axes();
        Light local = new Light(l.key(), p.sx(), p.sy(), p.sz(), l.level(), l.falloff(), l.range(), l.spot(),
                a[0] * l.dx() + a[1] * l.dy() + a[2] * l.dz(), a[3] * l.dx() + a[4] * l.dy() + a[5] * l.dz(), a[6] * l.dx() + a[7] * l.dy() + a[8] * l.dz(),
                l.outerCos(), null);
        byte[] out = take(cls);
        vol = d;
        try {
            propagate(local, half, grid, bx, by, bz, out, tinted);
            dilate(grid, bx, by, bz, bx, by, bz, d, out);
        } finally {
            vol = SIZE;
        }
        long took = System.nanoTime() - start;
        synchronized (structureStats) {
            structureStats[0]++;
            structureStats[1] += took;
            structureStats[2] = Math.max(structureStats[2], took);
            structureStats[4] += read;
        }
        synchronized (stats) {
            stats[cls][0]++;
            stats[cls][1] += took;
            stats[cls][2] = Math.max(stats[cls][2], took);
            stats[cls][4] += start - job.asked;
            stats[cls][5] = Math.max(stats[cls][5], start - job.asked);
        }
        return new Result(job, l, out, hash, slab.blocksId, tinted, took / 1.0e6f);
    }

    /**
     * Reads a structure's grid round its light into {@code grid} (four bytes a cell, as the volume holds them) and returns its
     * hash; {@link #hashTinted} says whether a filter block lies in it. A cell's block is the structure's at that place of its
     * coordinates; where that is air, the world's block at the point the cell's centre is drawn at (the light's place in the
     * world, and the cell's offset from the light in the structure turned into the world's axes). A chunk not loaded reads as
     * air, as the volume's do.
     */
    private static long readStructure(ClientLevel level, Light l, Pose p, int bx, int by, int bz, int d, byte[] grid) {
        net.camacraft.colorfullighting.accessors.LevelWrapper accessor = new net.camacraft.colorfullighting.accessors.LevelWrapper(level);
        net.minecraft.core.BlockPos.MutableBlockPos pos = new net.minecraft.core.BlockPos.MutableBlockPos();
        float[] a = p.axes();
        int minY = level.getMinBuildHeight(), maxY = level.getMaxBuildHeight();
        long h = 17;
        boolean filter = false;
        int shipChunkX = Integer.MIN_VALUE, shipChunkZ = 0, worldChunkX = Integer.MIN_VALUE, worldChunkZ = 0;
        net.minecraft.world.level.chunk.LevelChunk shipChunk = null, worldChunk = null;
        for (int z = 0; z < d; z++) {
            int sz = bz + z;
            for (int y = 0; y < d; y++) {
                int sy = by + y;
                for (int x = 0; x < d; x++) {
                    int sx = bx + x;
                    int i = ((z * d + y) * d + x) * 4;
                    net.minecraft.world.level.block.state.BlockState state = null;
                    if (sy >= minY && sy < maxY) {
                        if ((sx >> 4) != shipChunkX || (sz >> 4) != shipChunkZ) {
                            shipChunkX = sx >> 4;
                            shipChunkZ = sz >> 4;
                            net.minecraft.world.level.chunk.ChunkAccess c = level.getChunk(shipChunkX, shipChunkZ, net.minecraft.world.level.chunk.ChunkStatus.FULL, false);
                            shipChunk = c instanceof net.minecraft.world.level.chunk.LevelChunk lc ? lc : null;
                        }
                        if (shipChunk != null) {
                            net.minecraft.world.level.chunk.LevelChunkSection section = shipChunk.getSection(shipChunk.getSectionIndex(sy));
                            if (!section.hasOnlyAir()) {
                                state = section.getBlockState(sx & 15, sy & 15, sz & 15);
                                if (state.isAir()) state = null;
                                else pos.set(sx, sy, sz);
                            }
                        }
                    }
                    if (state == null && READ_WORLD_INTO_STRUCTURE) {
                        // the world where this cell's centre is drawn (the one-slab way: its ground flickers under a turning ship)
                        double ox = sx + 0.5 - p.sx(), oy = sy + 0.5 - p.sy(), oz = sz + 0.5 - p.sz();
                        int wx = (int) Math.floor(l.x() + a[0] * ox + a[3] * oy + a[6] * oz);
                        int wy = (int) Math.floor(l.y() + a[1] * ox + a[4] * oy + a[7] * oz);
                        int wz = (int) Math.floor(l.z() + a[2] * ox + a[5] * oy + a[8] * oz);
                        if (wy >= minY && wy < maxY) {
                            if ((wx >> 4) != worldChunkX || (wz >> 4) != worldChunkZ) {
                                worldChunkX = wx >> 4;
                                worldChunkZ = wz >> 4;
                                net.minecraft.world.level.chunk.ChunkAccess c = level.getChunk(worldChunkX, worldChunkZ, net.minecraft.world.level.chunk.ChunkStatus.FULL, false);
                                worldChunk = c instanceof net.minecraft.world.level.chunk.LevelChunk lc ? lc : null;
                            }
                            if (worldChunk != null) {
                                net.minecraft.world.level.chunk.LevelChunkSection section = worldChunk.getSection(worldChunk.getSectionIndex(wy));
                                if (!section.hasOnlyAir()) {
                                    state = section.getBlockState(wx & 15, wy & 15, wz & 15);
                                    if (state.isAir()) state = null;
                                    else pos.set(wx, wy, wz);
                                }
                            }
                        }
                    }
                    if (state == null) {
                        grid[i] = grid[i + 1] = grid[i + 2] = (byte) 255;
                    } else {
                        VoxelOcclusion.write(grid, i, level, accessor, pos, state);
                    }
                    grid[i + 3] = 0;
                    int v = (grid[i] & 0xFF) << 16 | (grid[i + 1] & 0xFF) << 8 | (grid[i + 2] & 0xFF);
                    if (v != 0 && v != 0xFFFFFF) filter = true;
                    h = h * 31 + v;
                }
            }
        }
        hashTinted = filter;
        return h;
    }

    /**
     * A hash of what the volume holds in a slab's box (cells outside the volume count as air), so unchanged blocks rebuild nothing.
     * Leaves in {@link #hashTinted} whether a filter block (neither clear nor opaque) lies in the box.
     */
    private static long regionHash(byte[] blocks, int ox, int oy, int oz, int bx, int by, int bz, int side) {
        long h = 17;
        boolean filter = false;
        for (int z = 0; z < side; z++) {
            int vz = bz + z - oz;
            for (int y = 0; y < side; y++) {
                int vy = by + y - oy;
                for (int x = 0; x < side; x++) {
                    int vx = bx + x - ox;
                    int v;
                    if (vx < 0 || vy < 0 || vz < 0 || vx >= SIZE || vy >= SIZE || vz >= SIZE) v = 0xFFFFFF;
                    else {
                        int i = ((vz * SIZE + vy) * SIZE + vx) * 4;
                        v = (blocks[i] & 0xFF) << 16 | (blocks[i + 1] & 0xFF) << 8 | (blocks[i + 2] & 0xFF);
                        if (v != 0 && v != 0xFFFFFF) filter = true;
                        v |= (blocks[i + 3] & 0xFF) << 24; // how much of the cell a structure's block takes up
                    }
                    h = h * 31 + v;
                }
            }
        }
        hashTinted = filter;
        return h;
    }

    /**
     * Fills a light's slab: a shortest-path search over the cells from the light's cell (six neighbours for a diamond light,
     * twenty-six for a round one or a spot), impassable through opaque cells, carrying the filter transmittance met along the way,
     * out to the slab's edge. Each cell reached records the way's length over the straight grid way to it (the detour, as a share of
     * the slab's half size in the alpha byte) and the transmittance (the colour bytes); a cell never reached keeps the full detour.
     *
     * <p>Since 2.10.3 two things are measured from the light's exact place instead of its cell's centre. A spot's cells outside its
     * widened cone are written but not spread from, with a skirt of cells round the cone: pruned from the centre, up to 0.87 blocks
     * from where the drawn cone starts, the unwritten cells reached into the lit patch of a flashlight held near the ground and
     * showed as a jagged edge. And with a filter block in the box ({@code tinted}) a cell's tint is its own transmittance times the
     * tints of the cells the straight line to the light came through (the up to four cells one step back along the line's longest
     * axis, weighted by where the line crosses them), so the colour behind stained glass moves with the light inside its cell; the
     * path's own tint, which changes only when the light enters another cell, remains for cells no straight line reaches.
     *
     * <p>Since 2.10.5 a cell may be partly covered by a moving structure's filter block ({@link VoxelOcclusion.BlockWriter#cover}).
     * One such cell lets through what its share leaves. Partly covered cells one after another on the light's way are one block
     * crossed in parts (a wall of glass half a block off the grid lies in two layers of cells): their shares add up to at most
     * one whole block ({@link #partial}), where the product of the cells would let a quarter of the stopped colours through.
     */
    private static void propagate(Light l, int half, byte[] blocks, int ox, int oy, int oz, byte[] out, boolean tinted) {
        int d = 2 * half + 1;
        int cells = d * d * d;
        Arrays.fill(out, (byte) 0xFF);
        if (bestPath.length < cells) {
            bestPath = new float[cells];
            transR = new float[cells];
            transG = new float[cells];
            transB = new float[cells];
            runCover = new float[cells];
            stamp = new int[cells];
            done = new int[cells];
        }
        generation++;
        if (generation == Integer.MAX_VALUE) {
            Arrays.fill(stamp, 0);
            Arrays.fill(done, 0);
            generation = 1;
        }
        heapSize = 0;
        int sx = l.cellX(), sy = l.cellY(), sz = l.cellZ();
        int bx = sx - half, by = sy - half, bz = sz - half; // world origin of the slab
        boolean round = l.round();
        int neighbours = round ? 26 : 6;
        double pruneAngle = l.spot ? Math.min(Math.PI, Math.acos(Math.max(-1.0, Math.min(1.0, l.outerCos))) + WRAP_MARGIN) : Math.PI;
        double pruneCos = l.spot ? Math.cos(pruneAngle) : -2.0;
        boolean exactPrune = l.spot && EXACT_PRUNE;
        boolean subCell = tinted && SUB_CELL;
        // the light's exact place among the slab's cells (a cell's centre is its index and a half)
        double px = l.x - bx, py = l.y - by, pz = l.z - bz;
        int si = (half * d + half) * d + half;
        relax(si, 0f, 1f, 1f, 1f, 0f);
        while (heapSize > 0) {
            int li = pop();
            float path = bestPath[li];
            if (-heapKey[heapSize] > path + 1.0e-4f) continue; // a stale entry: the cell was reached shorter since
            int lx = li % d, ly = (li / d) % d, lz = li / (d * d);
            float free = freePath(Math.abs(lx - half), Math.abs(ly - half), Math.abs(lz - half), round);
            float detour = Math.max(0f, path - free);
            int vx = bx + lx - ox, vy = by + ly - oy, vz = bz + lz - oz;
            double wx = lx + 0.5 - px, wy = ly + 0.5 - py, wz = lz + 0.5 - pz;
            if (subCell && li != si && blendBack(lx, ly, lz, d, wx, wy, wz, blocks, vx, vy, vz)) {
                float or = 1f, og = 1f, ob = 1f, run = 0f;
                if (vx >= 0 && vy >= 0 && vz >= 0 && vx < vol && vy < vol && vz < vol) {
                    int bi = ((vz * vol + vy) * vol + vx) * 4;
                    int share = blocks[bi + 3] & 0xFF;
                    if (share == 0) {
                        or = (blocks[bi] & 0xFF) / 255f;
                        og = (blocks[bi + 1] & 0xFF) / 255f;
                        ob = (blocks[bi + 2] & 0xFF) / 255f;
                    } else {
                        run = partial(blocks, bi, share, blend[3]);
                        or = factor[0];
                        og = factor[1];
                        ob = factor[2];
                    }
                }
                // what spreads on from here carries it too
                transR[li] = or * blend[0];
                transG[li] = og * blend[1];
                transB[li] = ob * blend[2];
                runCover[li] = run;
            }
            done[li] = generation;
            int oi = li * 4;
            out[oi] = (byte) Math.round(transR[li] * 255f);
            out[oi + 1] = (byte) Math.round(transG[li] * 255f);
            out[oi + 2] = (byte) Math.round(transB[li] * 255f);
            // the detour alone, for spots as for points: the readers weigh it against the reach left, at most the half size
            // (share()), so a cell the light never reached (255, a detour of the half size) and one reached by a detour as long
            // get nothing, and the share falls continuously in between
            out[oi + 3] = (byte) Math.min(255, Math.round(detour / half * 255f));
            if (path >= half) continue; // the slab's edge: nothing beyond is kept
            if (exactPrune && li != si) {
                double len = Math.sqrt(wx * wx + wy * wy + wz * wz);
                if (len > NEAR_KEEP) {
                    double cos = (wx * l.dx + wy * l.dy + wz * l.dz) / len;
                    if (cos < pruneCos) {
                        // outside the widened cone: spread from only within the skirt round it
                        double over = Math.acos(Math.max(-1.0, Math.min(1.0, cos))) - pruneAngle;
                        if (over >= Math.PI / 2 || len * Math.sin(over) > SKIRT) continue;
                    }
                }
            }
            for (int n = 0; n < neighbours; n++) {
                int nx = lx + NX[n], ny = ly + NY[n], nz = lz + NZ[n];
                if (nx < 0 || ny < 0 || nz < 0 || nx >= d || ny >= d || nz >= d) continue;
                int nvx = vx + NX[n], nvy = vy + NY[n], nvz = vz + NZ[n];
                int tr8 = 255, tg8 = 255, tb8 = 255, share = 0, bi = -1;
                if (nvx >= 0 && nvy >= 0 && nvz >= 0 && nvx < vol && nvy < vol && nvz < vol) {
                    bi = ((nvz * vol + nvy) * vol + nvx) * 4;
                    tr8 = blocks[bi] & 0xFF;
                    tg8 = blocks[bi + 1] & 0xFF;
                    tb8 = blocks[bi + 2] & 0xFF;
                    if (tr8 == 0 && tg8 == 0 && tb8 == 0) continue; // opaque
                    share = blocks[bi + 3] & 0xFF;
                }
                // a diagonal step passes between its two or three face neighbours: both must be open, or light would cut a corner through a wall
                if (n >= 6 && !diagonalOpen(blocks, vx, vy, vz, NX[n], NY[n], NZ[n])) continue;
                if (l.spot && !exactPrune) {
                    double ndx = nx - half, ndy = ny - half, ndz = nz - half;
                    double len = Math.sqrt(ndx * ndx + ndy * ndy + ndz * ndz);
                    if (len > 1.5 && (ndx * l.dx + ndy * l.dy + ndz * l.dz) / len < pruneCos) continue;
                }
                float step = n < 6 ? 1f : n < 18 ? SQRT2 : SQRT3;
                if (share == 0) {
                    relax((nz * d + ny) * d + nx, path + step, transR[li] * tr8 / 255f, transG[li] * tg8 / 255f, transB[li] * tb8 / 255f, 0f);
                } else {
                    float run = partial(blocks, bi, share, runCover[li]);
                    relax((nz * d + ny) * d + nx, path + step, transR[li] * factor[0], transG[li] * factor[1], transB[li] * factor[2], run);
                }
            }
        }
    }

    /** {@link #blendBack}'s answer: the tint per channel, and how much of a block the partly covered cells before add up to. */
    private static final float[] blend = new float[4];
    private static final float[] factor = new float[3];

    /**
     * What a partly covered cell lets through, per channel in {@link #factor}, after {@code run} of a block was crossed in the
     * partly covered cells just before it on the light's way; returns the run with this cell. The cell holds what its share
     * leaves of each channel, so what a whole block of it takes is that over the share; the cells of a run take together what
     * their shares add up to, at most one whole block.
     */
    private static float partial(byte[] blocks, int bi, int share, float run) {
        float c = share / 255f;
        float before = Math.min(1f, run), after = Math.min(1f, run + c);
        for (int ch = 0; ch < 3; ch++) {
            float whole = Math.min(1f, (255 - (blocks[bi + ch] & 0xFF)) / 255f / c);
            float left = 1f - before * whole;
            factor[ch] = left <= 1.0e-3f ? 1f : Math.max(0f, 1f - after * whole) / left;
        }
        return after;
    }

    /**
     * The tint arriving at a cell along the straight line from the light: the cells one step back along the line's longest axis,
     * weighted by where the line crosses their plane, of those already settled and not behind a corner. False when too little of
     * the line comes through settled cells (the path's tint stands then). {@code wx, wy, wz} is the cell's centre from the light.
     */
    private static boolean blendBack(int lx, int ly, int lz, int d, double wx, double wy, double wz, byte[] blocks, int vx, int vy, int vz) {
        double ax = Math.abs(wx), ay = Math.abs(wy), az = Math.abs(wz);
        double m = Math.max(ax, Math.max(ay, az));
        if (m < 1.0e-6) return false;
        // the longest axis has the share 1, so only the cells a step back along it count
        double fx = ax / m, fy = ay / m, fz = az / m;
        int sx = wx > 0 ? -1 : 1, sy = wy > 0 ? -1 : 1, sz = wz > 0 ? -1 : 1;
        float r = 0f, g = 0f, b = 0f, run = 0f, sum = 0f;
        for (int k = 1; k < 8; k++) {
            double w = ((k & 1) != 0 ? fx : 1.0 - fx) * ((k & 2) != 0 ? fy : 1.0 - fy) * ((k & 4) != 0 ? fz : 1.0 - fz);
            if (w < 1.0e-3) continue;
            int ux = (k & 1) != 0 ? sx : 0, uy = (k & 2) != 0 ? sy : 0, uz = (k & 4) != 0 ? sz : 0;
            int nx = lx + ux, ny = ly + uy, nz = lz + uz;
            if (nx < 0 || ny < 0 || nz < 0 || nx >= d || ny >= d || nz >= d) continue;
            int ni = (nz * d + ny) * d + nx;
            if (done[ni] != generation) continue;
            if (Integer.bitCount(k) > 1 && !diagonalOpen(blocks, vx, vy, vz, ux, uy, uz)) continue;
            float wf = (float) w;
            r += transR[ni] * wf;
            g += transG[ni] * wf;
            b += transB[ni] * wf;
            run += runCover[ni] * wf;
            sum += wf;
        }
        if (sum < 0.2f) return false;
        blend[0] = r / sum;
        blend[1] = g / sum;
        blend[2] = b / sum;
        blend[3] = run / sum;
        return true;
    }

    /** The shortest grid way to an offset with nothing in the way: Manhattan for six neighbours; the diagonal steps for twenty-six. */
    private static float freePath(int a, int b, int c, boolean round) {
        if (!round) return a + b + c;
        // sorted a >= b >= c: c steps along three axes, b - c along two, a - b along one
        if (a < b) { int t = a; a = b; b = t; }
        if (b < c) { int t = b; b = c; c = t; }
        if (a < b) { int t = a; a = b; b = t; }
        return c * SQRT3 + (b - c) * SQRT2 + (a - b);
    }

    /** Whether a diagonal step from a cell is open: every face neighbour it slips between lets light through. */
    private static boolean diagonalOpen(byte[] blocks, int vx, int vy, int vz, int sx, int sy, int sz) {
        if (sx != 0 && !open(blocks, vx + sx, vy, vz)) return false;
        if (sy != 0 && !open(blocks, vx, vy + sy, vz)) return false;
        return sz == 0 || open(blocks, vx, vy, vz + sz);
    }

    /** Whether a volume cell lets light through; a cell outside the volume is taken as air. */
    private static boolean open(byte[] blocks, int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= vol || y >= vol || z >= vol) return true;
        int i = ((z * vol + y) * vol + x) * 4;
        return blocks[i] != 0 || blocks[i + 1] != 0 || blocks[i + 2] != 0;
    }

    private static final int[] NX = {1, -1, 0, 0, 0, 0, 1, 1, -1, -1, 1, 1, -1, -1, 0, 0, 0, 0, 1, 1, 1, 1, -1, -1, -1, -1};
    private static final int[] NY = {0, 0, 1, -1, 0, 0, 1, -1, 1, -1, 0, 0, 0, 0, 1, 1, -1, -1, 1, 1, -1, -1, 1, 1, -1, -1};
    private static final int[] NZ = {0, 0, 0, 0, 1, -1, 0, 0, 0, 0, 1, -1, 1, -1, 1, -1, 1, -1, 1, -1, 1, -1, 1, -1, 1, -1};

    /** Records a shorter path to a cell (with the transmittance along it) and queues the cell. */
    private static void relax(int li, float path, float tr, float tg, float tb, float run) {
        boolean fresh = stamp[li] != generation;
        if (fresh) stamp[li] = generation;
        else if (path >= bestPath[li] - 1.0e-4f) return;
        bestPath[li] = path;
        transR[li] = tr;
        transG[li] = tg;
        transB[li] = tb;
        runCover[li] = run;
        push(li, -path);
    }

    private static void push(int idx, float key) {
        if (heapSize == heapIdx.length) {
            heapIdx = Arrays.copyOf(heapIdx, heapSize * 2);
            heapKey = Arrays.copyOf(heapKey, heapSize * 2);
        }
        int i = heapSize++;
        while (i > 0) {
            int parent = (i - 1) >> 1;
            if (heapKey[parent] >= key) break;
            heapIdx[i] = heapIdx[parent];
            heapKey[i] = heapKey[parent];
            i = parent;
        }
        heapIdx[i] = idx;
        heapKey[i] = key;
    }

    /** Pops the cell with the shortest path (the heap's keys are the negated path lengths); the popped key is left at {@code heapKey[heapSize]}. */
    private static int pop() {
        int top = heapIdx[0];
        float topKey = heapKey[0];
        heapSize--;
        if (heapSize > 0) {
            int idx = heapIdx[heapSize];
            float key = heapKey[heapSize];
            int i = 0;
            while (true) {
                int child = 2 * i + 1;
                if (child >= heapSize) break;
                if (child + 1 < heapSize && heapKey[child + 1] > heapKey[child]) child++;
                if (heapKey[child] <= key) break;
                heapIdx[i] = heapIdx[child];
                heapKey[i] = heapKey[child];
                i = child;
            }
            heapIdx[i] = idx;
            heapKey[i] = key;
        }
        heapKey[heapSize] = topKey;
        return top;
    }

    /**
     * Opaque cells take the best of their six neighbours (the shortest detour, with its tint), so a face sampled against a wall's
     * foot or a floor's edge (the shaders interpolate between the cells round the sample point) is not dragged dark by the solid
     * cell beside it, as vanilla's smooth lighting substitutes an opaque neighbour's light. Light never passes through: the written
     * value comes from the lit side's air and is read only where that air is sampled.
     */
    private static void dilate(byte[] blocks, int ox, int oy, int oz, int bx, int by, int bz, int side, byte[] out) {
        for (int z = 0; z < side; z++) {
            int vz = bz + z - oz;
            if (vz < 0 || vz >= vol) continue;
            for (int y = 0; y < side; y++) {
                int vy = by + y - oy;
                if (vy < 0 || vy >= vol) continue;
                for (int x = 0; x < side; x++) {
                    int vx = bx + x - ox;
                    if (vx < 0 || vx >= vol) continue;
                    int bi = ((vz * vol + vy) * vol + vx) * 4;
                    if (blocks[bi] != 0 || blocks[bi + 1] != 0 || blocks[bi + 2] != 0) continue;
                    int best = -1, bestDetour = 256;
                    for (int n = 0; n < 6; n++) {
                        int nx = x + NX[n], ny = y + NY[n], nz = z + NZ[n];
                        if (nx < 0 || ny < 0 || nz < 0 || nx >= side || ny >= side || nz >= side) continue;
                        if (!open(blocks, vx + NX[n], vy + NY[n], vz + NZ[n])) continue;
                        int j = ((nz * side + ny) * side + nx) * 4;
                        int detour = out[j + 3] & 0xFF;
                        if (detour < bestDetour) {
                            bestDetour = detour;
                            best = j;
                        }
                    }
                    if (best < 0) continue;
                    int i = ((z * side + y) * side + x) * 4;
                    out[i] = out[best];
                    out[i + 1] = out[best + 1];
                    out[i + 2] = out[best + 2];
                    out[i + 3] = out[best + 3];
                }
            }
        }
    }

    // ---- the render thread ----

    /**
     * Before a pass that samples the slabs: creates the textures when needed, takes the finished rebuilds (swapping each slab's
     * data and uploading it to its slot) and binds the three textures on their units. True when the slabs are up. Render thread.
     */
    public static boolean bind() {
        if (!enabled) return false;
        if (!RenderSystem.isOnRenderThread()) return textureIds[0] > 0;
        int previousUnit = GlStateManager._getActiveTexture();
        if (textureIds[0] <= 0) {
            int max3d = GL11C.glGetInteger(GL12C.GL_MAX_3D_TEXTURE_SIZE);
            int largest = 0;
            for (int c = 0; c < 3; c++) {
                int side = 2 * HALF[c] + 1;
                slots[c] = side > max3d ? 0 : Math.min(WANT_SLOTS[c], max3d / side);
                bySlot[c] = new Slab[slots[c]];
                if (slots[c] > 0) largest = Math.max(largest, side * side * side * 4);
            }
            upload = MemoryUtil.memAlloc(Math.max(16, largest));
            unpackState();
            for (int c = 0; c < 3; c++) {
                textureIds[c] = GL11C.glGenTextures();
                if (slots[c] == 0) continue;
                int side = 2 * HALF[c] + 1;
                GlStateManager._activeTexture(GL13C.GL_TEXTURE0 + TEXTURE_UNITS[c]);
                GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, textureIds[c]);
                GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
                GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
                GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
                GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
                GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL12C.GL_TEXTURE_WRAP_R, GL12C.GL_CLAMP_TO_EDGE);
                GL12C.glTexImage3D(GL12C.GL_TEXTURE_3D, 0, GL11C.GL_RGBA8, side, side, side * slots[c], 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            }
            ColorfulLighting.LOGGER.info("Dynamic light slabs: {} of {} cells, {} of {}, {} of {} (3D textures up to {})", slots[0], 2 * HALF[0] + 1, slots[1],
                    2 * HALF[1] + 1, slots[2], 2 * HALF[2] + 1, max3d);
        }
        Result r;
        boolean any = false;
        while ((r = results.poll()) != null) {
            Slab s = r.job.slab;
            s.building = false;
            s.blocksId = r.blocksId;
            s.regionHash = r.regionHash;
            s.tinted = r.tinted;
            if (byKey.get(s.key) != s) {
                // freed while building
                if (r.data != null) recycle(s.cls, r.data);
                if (!byKey.containsKey(s.key) && bySlot[s.cls] != null && s.slot < bySlot[s.cls].length && bySlot[s.cls][s.slot] == s) bySlot[s.cls][s.slot] = null;
                continue;
            }
            if (r.data == null) {
                // the blocks under it were unchanged; a structure's slab was checked where its light now is (2.14.5)
                if (s.structure && r.light.onStructure() && s.cellX != Integer.MIN_VALUE) {
                    s.builtX = r.light.x();
                    s.builtY = r.light.y();
                    s.builtZ = r.light.z();
                    s.builtAxes = r.light.pose().axes();
                    s.builtTick = ticks;
                }
                continue;
            }
            Light l = r.light;
            s.builtX = l.x;
            s.builtY = l.y;
            s.builtZ = l.z;
            s.builtTick = ticks;
            s.buildMs = r.ms;
            s.structure = l.onStructure();
            s.builtAxes = s.structure ? l.pose().axes() : null;
            s.cellX = l.slabCellX();
            s.cellY = l.slabCellY();
            s.cellZ = l.slabCellZ();
            s.round = l.round();
            s.spot = l.spot;
            s.dx = l.dx;
            s.dy = l.dy;
            s.dz = l.dz;
            s.outerCos = l.outerCos;
            byte[] old = dataByKey.put(s.key, r.data);
            if (old != null) recycle(s.cls, old);
            if (!any) {
                unpackState();
                any = true;
            }
            int side = 2 * HALF[s.cls] + 1;
            GlStateManager._activeTexture(GL13C.GL_TEXTURE0 + TEXTURE_UNITS[s.cls]);
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, textureIds[s.cls]);
            long uploadStart = System.nanoTime();
            upload.clear();
            upload.put(r.data, 0, side * side * side * 4).flip();
            GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, 0, 0, s.slot * side, side, side, side, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, upload);
            s.uploaded = true;
            long uploadTook = System.nanoTime() - uploadStart;
            synchronized (stats) {
                stats[s.cls][6]++;
                stats[s.cls][7] += uploadTook;
            }
        }
        for (int c = 0; c < 3; c++) {
            if (slots[c] == 0) continue;
            GlStateManager._activeTexture(GL13C.GL_TEXTURE0 + TEXTURE_UNITS[c]);
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, textureIds[c]);
        }
        GlStateManager._activeTexture(previousUnit);
        return true;
    }

    /** The unpack state is whatever the last upload left (vanilla's 16-wide lightmap every frame); the slabs want it plain. */
    private static void unpackState() {
        GlStateManager._pixelStore(GL11C.GL_UNPACK_ROW_LENGTH, 0);
        GlStateManager._pixelStore(GL11C.GL_UNPACK_SKIP_ROWS, 0);
        GlStateManager._pixelStore(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
        GlStateManager._pixelStore(GL11C.GL_UNPACK_ALIGNMENT, 4);
        GlStateManager._pixelStore(GL12C.GL_UNPACK_IMAGE_HEIGHT, 0);
        GlStateManager._pixelStore(GL12C.GL_UNPACK_SKIP_IMAGES, 0);
    }

    private static void forgetSlabs() {
        queue.clear();
        for (Slab s : new ArrayList<>(byKey.values())) free(s);
        byKey.clear();
        dataByKey.clear();
        for (int c = 0; c < 3; c++) if (bySlot[c] != null) Arrays.fill(bySlot[c], null);
        held = java.util.Collections.emptySet();
        lightsHeld = 0;
    }

    private static void forgetAll() {
        forgetSlabs();
        results.clear();
    }

    public static void onLevelUnload() {
        forgetAll();
        builtFor = null;
    }
}
