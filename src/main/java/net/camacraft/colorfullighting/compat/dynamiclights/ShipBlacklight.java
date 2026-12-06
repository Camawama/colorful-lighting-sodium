package net.camacraft.colorfullighting.compat.dynamiclights;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.camacraft.colorfullighting.ColorfulLighting;
import net.camacraft.colorfullighting.common.ColorfulLightingConfig;
import net.camacraft.colorfullighting.common.Config;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.camacraft.colorfullighting.compat.valkyrienskies.VsCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Ultraviolet blacklight fields for blocks placed on Sable sublevels / Valkyrien Skies ships.
 *
 * <p>Each nearby sublevel that carries at least one UV-emitting block ({@link Config#uvBlocks()})
 * gets a {@link #SIZE}-cubed 3D {@code RG8} field in its own block grid, padded by 16 blocks on
 * every side so UV light propagates cleanly both through the sublevel (occluded by its solid
 * blocks) and up to 15 blocks out into the surrounding world. Moving or rotating the sublevel
 * updates only its per-frame world-to-sublevel matrix (no field rebuild required).
 */
public final class ShipBlacklight {
    public static final int SLOTS = 4, SIZE = 64;
    public static final int TEXTURE_UNIT = DynamicLightField.FIRST_TEXTURE_UNIT + 7;
    private static final double REACH = 160.0;
    private static final int PAD = 16, RESCAN_TICKS = 10, MIN_TICKS = 4, CANDIDATES = 12;
    private static final long NEVER = Long.MIN_VALUE / 2;

    private record Cube(long ship, int x, int y, int z, byte[] data, int sources) {}
    private static final Cube[] EMPTY = new Cube[0];

    // client thread
    private static ClientLevel builtFor;
    private static long lastScanTick = NEVER;
    private static CompletableFuture<Void> building;
    private static volatile boolean dueNow;
    private static volatile boolean wanted;
    private static volatile Cube[] activeCubes = EMPTY;

    // worker -> render handoff
    private static final AtomicReference<Cube[]> finished = new AtomicReference<>();

    // render thread
    private static int textureId;
    private static ByteBuffer upload;
    private static final Cube[] uploaded = new Cube[SLOTS];
    private static volatile Cube[] shownCubes = EMPTY;
    private static volatile long builds, uploads;

    private ShipBlacklight() {}

    /** A block changed: if it falls inside any tracked ship UV cube, rescan soon. */
    public static void blockChanged(int x, int y, int z) {
        if (!wanted) return;
        for (Cube c : activeCubes) {
            if (x >= c.x && y >= c.y && z >= c.z && x < c.x + SIZE && y < c.y + SIZE && z < c.z + SIZE) {
                dueNow = true;
                return;
            }
        }
        // Also rescan if a UV block was just placed on a sublevel that didn't have one yet.
        ClientLevel level = builtFor;
        if (level != null && VsCompat.insideShipBlocks((LevelAttachments) level, x + 0.5, y + 0.5, z + 0.5)) {
            dueNow = true;
        }
    }

    /** Once a client tick: scans nearby sublevels for UV-emitting blocks when due. */
    public static void tick(ClientLevel level) {
        boolean want = level != null && ColorfulLightingConfig.blacklight()
                && !Config.uvBlocks().isEmpty() && VsCompat.isAvailable();
        if (!want) {
            if (wanted) {
                wanted = false;
                activeCubes = EMPTY;
                shownCubes = EMPTY;
                finished.set(EMPTY);
            }
            return;
        }
        wanted = true;
        if (builtFor != level) {
            builtFor = level;
            activeCubes = EMPTY;
            shownCubes = EMPTY;
            finished.set(EMPTY);
            lastScanTick = NEVER;
        }
        if (building != null && !building.isDone()) return;
        long tick = level.getGameTime();
        long since = tick - lastScanTick;
        if (!(dueNow && since >= MIN_TICKS) && since >= 0 && since < RESCAN_TICKS) return;
        lastScanTick = tick;
        dueNow = false;

        VsCompat.ShipFrame[] ships = VsCompat.ships((LevelAttachments) level);
        if (ships.length == 0) {
            if (activeCubes.length != 0) {
                activeCubes = EMPTY;
                finished.set(EMPTY);
            }
            return;
        }
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        List<VsCompat.ShipFrame> near = new ArrayList<>();
        for (VsCompat.ShipFrame ship : ships) {
            if (ship.distanceTo(cam.x, cam.y, cam.z) <= REACH) near.add(ship);
        }
        if (near.isEmpty()) {
            if (activeCubes.length != 0) {
                activeCubes = EMPTY;
                finished.set(EMPTY);
            }
            return;
        }
        near.sort((a, b) -> Double.compare(a.distanceTo(cam.x, cam.y, cam.z), b.distanceTo(cam.x, cam.y, cam.z)));
        final Cube[] previous = activeCubes;
        final Set<Block> uv = Config.uvBlocks();
        building = CompletableFuture.runAsync(() -> {
            try {
                List<Cube> found = new ArrayList<>(SLOTS);
                for (int i = 0; i < near.size() && i < CANDIDATES && found.size() < SLOTS; i++) {
                    Cube cube = buildShip(level, near.get(i), cam, uv);
                    if (cube == null) continue;
                    for (Cube old : previous) {
                        if (old.ship == cube.ship && old.x == cube.x && old.y == cube.y && old.z == cube.z
                                && Arrays.equals(old.data, cube.data)) {
                            cube = old;
                            break;
                        }
                    }
                    found.add(cube);
                }
                Cube[] result = found.isEmpty() ? EMPTY : found.toArray(EMPTY);
                activeCubes = result;
                finished.set(result);
                builds++;
            } catch (RuntimeException | LinkageError e) {
                ColorfulLighting.LOGGER.warn("Blacklight: ship UV field build failed", e);
            }
        });
    }

    private static int origin(int min, int max, double at) {
        int padMin = min - PAD;
        int padMax = max + PAD;
        if (padMax - padMin <= SIZE) return (padMin + padMax - SIZE) >> 1;
        return Math.max(padMin, Math.min(padMax - SIZE, (int) Math.floor(at) - SIZE / 2));
    }

    private static Cube buildShip(ClientLevel level, VsCompat.ShipFrame ship, Vec3 cam, Set<Block> uv) {
        double[] at = ship.toShip(cam.x, cam.y, cam.z);
        int ox = origin(ship.minX(), ship.maxX(), at[0]);
        int oy = origin(ship.minY(), ship.maxY(), at[1]);
        int oz = origin(ship.minZ(), ship.maxZ(), at[2]);

        int scanX0 = Math.max(ox, ship.minX()), scanX1 = Math.min(ox + SIZE, ship.maxX());
        int scanY0 = Math.max(oy, ship.minY()), scanY1 = Math.min(oy + SIZE, ship.maxY());
        int scanZ0 = Math.max(oz, ship.minZ()), scanZ1 = Math.min(oz + SIZE, ship.maxZ());
        if (scanX0 >= scanX1 || scanY0 >= scanY1 || scanZ0 >= scanZ1) return null;

        int minSection = level.getMinSection();
        Map<BlockState, Integer> levels = new IdentityHashMap<>();
        IntArrayList sourceCells = new IntArrayList();
        IntArrayList sourceLevels = new IntArrayList();

        for (int cx = scanX0 >> 4; cx <= (scanX1 - 1) >> 4; cx++) {
            for (int cz = scanZ0 >> 4; cz <= (scanZ1 - 1) >> 4; cz++) {
                ChunkAccess access = level.getChunk(cx, cz, ChunkStatus.FULL, false);
                if (!(access instanceof LevelChunk chunk)) continue;
                LevelChunkSection[] column = chunk.getSections();
                for (int cy = scanY0 >> 4; cy <= (scanY1 - 1) >> 4; cy++) {
                    int si = cy - minSection;
                    if (si < 0 || si >= column.length) continue;
                    LevelChunkSection section = column[si];
                    if (section == null || section.hasOnlyAir() || !section.maybeHas(state -> uv.contains(state.getBlock()))) continue;
                    int x0 = Math.max(scanX0, cx << 4), x1 = Math.min(scanX1, (cx << 4) + 16);
                    int y0 = Math.max(scanY0, cy << 4), y1 = Math.min(scanY1, (cy << 4) + 16);
                    int z0 = Math.max(scanZ0, cz << 4), z1 = Math.min(scanZ1, (cz << 4) + 16);
                    for (int y = y0; y < y1; y++) {
                        for (int z = z0; z < z1; z++) {
                            for (int x = x0; x < x1; x++) {
                                BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                                if (!uv.contains(state.getBlock())) continue;
                                int l = BlacklightField.levelOf(state, levels);
                                if (l <= 0) continue;
                                sourceCells.add(((z - oz) * SIZE + (y - oy)) * SIZE + (x - ox));
                                sourceLevels.add(l);
                            }
                        }
                    }
                }
            }
        }
        if (sourceCells.isEmpty()) return null;

        // Gather loaded sections overlapping [ox..ox+SIZE]; unloaded sections outside the ship's
        // plot chunks are known empty air so UV spreads cleanly up to 15 blocks off the sublevel.
        int cx0 = ox >> 4, cy0 = oy >> 4, cz0 = oz >> 4;
        int secW = ((ox + SIZE - 1) >> 4) - cx0 + 1;
        int secH = ((oy + SIZE - 1) >> 4) - cy0 + 1;
        int secD = ((oz + SIZE - 1) >> 4) - cz0 + 1;
        LevelChunkSection[] sections = new LevelChunkSection[secW * secH * secD];
        for (int sx = 0; sx < secW; sx++) {
            for (int sz = 0; sz < secD; sz++) {
                ChunkAccess access = level.getChunk(cx0 + sx, cz0 + sz, ChunkStatus.FULL, false);
                if (!(access instanceof LevelChunk chunk)) continue;
                LevelChunkSection[] column = chunk.getSections();
                for (int sy = 0; sy < secH; sy++) {
                    int si = (cy0 + sy) - minSection;
                    if (si < 0 || si >= column.length) continue;
                    LevelChunkSection section = column[si];
                    if (section != null && !section.hasOnlyAir()) {
                        sections[(sz * secH + sy) * secW + sx] = section;
                    }
                }
            }
        }

        byte[] lit = new byte[SIZE * SIZE * SIZE];
        IntArrayList[] buckets = new IntArrayList[16];
        for (int l = 1; l <= 15; l++) buckets[l] = new IntArrayList();
        for (int i = 0; i < sourceCells.size(); i++) {
            int cell = sourceCells.getInt(i), l = sourceLevels.getInt(i);
            if (lit[cell] >= l) continue;
            lit[cell] = (byte) l;
            buckets[l].add(cell);
        }

        final int stepY = SIZE, stepZ = SIZE * SIZE;
        for (int l = 15; l >= 2; l--) {
            IntArrayList bucket = buckets[l];
            byte next = (byte) (l - 1);
            for (int i = 0; i < bucket.size(); i++) {
                int cell = bucket.getInt(i);
                if (lit[cell] != l) continue;
                int x = cell % SIZE, y = (cell / SIZE) % SIZE, z = cell / stepZ;
                if (x > 0) spread(cell - 1, ox + x - 1, oy + y, oz + z, cx0, cy0, cz0, secW, secH, next, lit, sections, buckets);
                if (x < SIZE - 1) spread(cell + 1, ox + x + 1, oy + y, oz + z, cx0, cy0, cz0, secW, secH, next, lit, sections, buckets);
                if (y > 0) spread(cell - stepY, ox + x, oy + y - 1, oz + z, cx0, cy0, cz0, secW, secH, next, lit, sections, buckets);
                if (y < SIZE - 1) spread(cell + stepY, ox + x, oy + y + 1, oz + z, cx0, cy0, cz0, secW, secH, next, lit, sections, buckets);
                if (z > 0) spread(cell - stepZ, ox + x, oy + y, oz + z - 1, cx0, cy0, cz0, secW, secH, next, lit, sections, buckets);
                if (z < SIZE - 1) spread(cell + stepZ, ox + x, oy + y, oz + z + 1, cx0, cy0, cz0, secW, secH, next, lit, sections, buckets);
            }
        }

        byte[] data = new byte[SIZE * SIZE * SIZE * 2];
        for (int cell = 0; cell < lit.length; cell++) {
            int l = lit[cell];
            if (l == 0) continue;
            data[cell * 2] = (byte) Math.round((l - 1) * (255f / 14f));
            data[cell * 2 + 1] = (byte) 255;
        }
        return new Cube(ship.id(), ox, oy, oz, data, sourceCells.size());
    }

    private static void spread(int cell, int wx, int wy, int wz, int cx0, int cy0, int cz0, int secW, int secH,
                               byte level, byte[] lit, LevelChunkSection[] sections, IntArrayList[] buckets) {
        if (lit[cell] >= level) return;
        int sx = (wx >> 4) - cx0;
        int sy = (wy >> 4) - cy0;
        int sz = (wz >> 4) - cz0;
        LevelChunkSection section = sections[(sz * secH + sy) * secW + sx];
        if (section != null) {
            BlockState state = section.getBlockState(wx & 15, wy & 15, wz & 15);
            if (!state.isAir()) {
                if (state.canOcclude() && state.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) return;
                if (state.getLightBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) >= 15) return;
            }
        }
        lit[cell] = level;
        buckets[level].add(cell);
    }

    /** Whether at least one nearby ship currently has a UV field ready. */
    public static boolean shown() {
        return wanted && (shownCubes.length > 0 || activeCubes.length > 0);
    }

    /** The 3D texture holding nearby sublevel/ship UV fields, or 0 when none are active. */
    public static int texture() {
        return wanted && shownCubes.length > 0 && textureId > 0 ? textureId : 0;
    }

    /**
     * Uploads any changed ship UV cubes (preserving {@code GL_ACTIVE_TEXTURE} and
     * {@code GL_TEXTURE_BINDING_3D} for Iris's sampler manager) and writes column-major
     * camera-relative world -> ship-cube matrices into {@code matrices}. Render thread.
     */
    public static int uploadAndPrepareForIris(ClientLevel level, Vec3 cam, float[] matrices) {
        if (!wanted || level == null || !RenderSystem.isOnRenderThread()) return 0;
        Cube[] ready = finished.getAndSet(null);
        if (ready != null) {
            shownCubes = ready;
        }
        Cube[] now = shownCubes;
        if (now.length == 0) return 0;

        int count = 0;
        boolean bound = false;
        int prevActive = 0;
        int prev3D = 0;
        try {
            for (int i = 0; i < now.length && count < SLOTS; i++) {
                Cube cube = now[i];
                double[] m = VsCompat.renderWorldToShip(level, cube.ship);
                if (m == null) continue;
                if (textureId <= 0 || uploaded[count] != cube) {
                    if (!bound) {
                        prevActive = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
                        GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + TEXTURE_UNIT);
                        prev3D = GL11C.glGetInteger(GL12C.GL_TEXTURE_BINDING_3D);
                        if (textureId <= 0) create();
                        else GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, textureId);
                        bound = true;
                    }
                    unpackState();
                    upload.clear();
                    upload.put(cube.data).flip();
                    GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, 0, 0, count * SIZE, SIZE, SIZE, SIZE,
                            GL30C.GL_RG, GL11C.GL_UNSIGNED_BYTE, upload);
                    uploaded[count] = cube;
                    uploads++;
                }
                int o = count * 16;
                int[] corner = {cube.x, cube.y, cube.z};
                for (int row = 0; row < 3; row++) {
                    double a = m[row * 4], b = m[row * 4 + 1], c = m[row * 4 + 2], d = m[row * 4 + 3];
                    matrices[o + row] = (float) a;
                    matrices[o + 4 + row] = (float) b;
                    matrices[o + 8 + row] = (float) c;
                    matrices[o + 12 + row] = (float) ((a * cam.x + b * cam.y + c * cam.z) + (d - corner[row]));
                }
                matrices[o + 3] = 0f;
                matrices[o + 7] = 0f;
                matrices[o + 11] = 0f;
                matrices[o + 15] = 1f;
                count++;
            }
        } finally {
            if (bound) {
                GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, prev3D);
                GL13C.glActiveTexture(prevActive);
            }
        }
        return count;
    }

    /**
     * Uploads any changed ship UV cubes, binds the 3D texture on {@link #TEXTURE_UNIT}, and writes
     * column-major camera-relative world -> ship-cube matrices into {@code matrices}. Restores the
     * active texture unit. Render thread.
     */
    public static int bind(ClientLevel level, Vec3 cam, float[] matrices) {
        if (!wanted || level == null || !RenderSystem.isOnRenderThread()) return 0;
        Cube[] ready = finished.getAndSet(null);
        if (ready != null) {
            shownCubes = ready;
        }
        Cube[] now = shownCubes;
        if (now.length == 0) return 0;

        int previousUnit = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + TEXTURE_UNIT);
        if (textureId <= 0) create();
        else GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, textureId);

        int count = 0;
        for (int i = 0; i < now.length && count < SLOTS; i++) {
            Cube cube = now[i];
            double[] m = VsCompat.renderWorldToShip(level, cube.ship);
            if (m == null) continue;
            if (uploaded[count] != cube) {
                unpackState();
                upload.clear();
                upload.put(cube.data).flip();
                GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, 0, 0, count * SIZE, SIZE, SIZE, SIZE,
                        GL30C.GL_RG, GL11C.GL_UNSIGNED_BYTE, upload);
                uploaded[count] = cube;
                uploads++;
            }
            int o = count * 16;
            int[] corner = {cube.x, cube.y, cube.z};
            for (int row = 0; row < 3; row++) {
                double a = m[row * 4], b = m[row * 4 + 1], c = m[row * 4 + 2], d = m[row * 4 + 3];
                matrices[o + row] = (float) a;
                matrices[o + 4 + row] = (float) b;
                matrices[o + 8 + row] = (float) c;
                matrices[o + 12 + row] = (float) ((a * cam.x + b * cam.y + c * cam.z) + (d - corner[row]));
            }
            matrices[o + 3] = 0f;
            matrices[o + 7] = 0f;
            matrices[o + 11] = 0f;
            matrices[o + 15] = 1f;
            count++;
        }
        GL13C.glActiveTexture(previousUnit);
        return count;
    }

    private static void create() {
        textureId = GL11C.glGenTextures();
        upload = MemoryUtil.memAlloc(SIZE * SIZE * SIZE * 2);
        GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, textureId);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL12C.GL_TEXTURE_WRAP_R, GL12C.GL_CLAMP_TO_EDGE);
        unpackState();
        GL12C.glTexImage3D(GL12C.GL_TEXTURE_3D, 0, GL30C.GL_RG8, SIZE, SIZE, SIZE * SLOTS, 0,
                GL30C.GL_RG, GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        Arrays.fill(uploaded, null);
    }

    private static void unpackState() {
        GlStateManager._pixelStore(GL11C.GL_UNPACK_ROW_LENGTH, 0);
        GlStateManager._pixelStore(GL11C.GL_UNPACK_SKIP_ROWS, 0);
        GlStateManager._pixelStore(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
        GlStateManager._pixelStore(GL11C.GL_UNPACK_ALIGNMENT, 1);
        GlStateManager._pixelStore(GL12C.GL_UNPACK_IMAGE_HEIGHT, 0);
        GlStateManager._pixelStore(GL12C.GL_UNPACK_SKIP_IMAGES, 0);
    }

    public static void onLevelUnload() {
        builtFor = null;
        wanted = false;
        activeCubes = EMPTY;
        shownCubes = EMPTY;
        finished.set(EMPTY);
        lastScanTick = NEVER;
        Arrays.fill(uploaded, null);
    }

    public static String stats() {
        int sources = 0;
        for (Cube c : shownCubes) sources += c.sources;
        return String.format(java.util.Locale.ROOT, "%d ships, %d sources, %d builds, %d uploads",
                shownCubes.length, sources, builds, uploads);
    }
}
