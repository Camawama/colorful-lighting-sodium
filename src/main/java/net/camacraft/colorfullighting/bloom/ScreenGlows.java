package net.camacraft.colorfullighting.bloom;

import net.camacraft.colorfullighting.common.ColorfulLightingConfig;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The bloom's screens (2.14.10): blocks whose block entity draws a picture over more than their own block, WaterFrames'
 * frames, TVs and projectors. The bloom finds light sources by the block a pixel shows, and such a block gives light from
 * its own cell alone: a big TV's picture covers six blocks and only the one that holds the block glowed, as hard as a lamp,
 * its glow cut off at that block's edges.
 *
 * <p>To the bloom a screen's own cell is no light source; its picture is. The box its block entity draws in (Forge's render
 * bounding box, which WaterFrames makes the picture's) is handed to the first pass, and a pixel in that box glows faintly
 * by its own brightness, as a lit screen does: {@code bloomScreenStrength}, times the block's light level over 15, so a
 * dimmed screen glows less and one that gives no light (switched off, paused without light, lit off) not at all.
 *
 * <p>Which blocks are screens: {@code bloomScreenBlocks} (block ids, or namespaces for all of a mod's blocks; WaterFrames' by
 * default). The emitter volume notes the screens that give light while it reads its window (one lookup per light-giving
 * block type, kept); their boxes are read once a game tick on the render thread and the nearest {@link #MAX} handed to
 * the first pass. Nothing is done while no screen gives light in the window.
 */
public final class ScreenGlows {
    public static final int MAX = 8;
    /** The most screens one look at the window notes. */
    static final int MAX_NOTED = 64;

    /** Which blocks are screens, by block; cleared when the list in the config changes. */
    private static final Map<Block, Boolean> SCREEN_BLOCKS = new ConcurrentHashMap<>();
    private static volatile Object screenList;

    // the render thread
    private static final long[] noted = new long[MAX_NOTED];
    private static int notedCount;
    private static boolean dirty;
    private static long refreshedTick = Long.MIN_VALUE;
    private static ClientLevel refreshedFor;
    /** World boxes: min x, y, z, max x, y, z and the strength, a screen. */
    private static final double[] boxes = new double[MAX_NOTED * 7];
    private static int boxCount;
    private static final double[] distance = new double[MAX_NOTED];
    private static final int[] order = new int[MAX_NOTED];
    private static final BlockPos.MutableBlockPos AT = new BlockPos.MutableBlockPos();
    private static int lastCount;

    private ScreenGlows() {}

    /** Whether a block is a screen to the bloom. Any thread; one lookup by the block, kept. */
    static boolean isScreen(Block block) {
        List<? extends String> list = ColorfulLightingConfig.bloomScreenBlocks();
        if (list != screenList) {
            SCREEN_BLOCKS.clear();
            screenList = list;
        }
        Boolean known = SCREEN_BLOCKS.get(block);
        if (known != null) return known;
        boolean screen = false;
        ResourceLocation id = ForgeRegistries.BLOCKS.getKey(block);
        if (id != null && !list.isEmpty()) {
            String full = id.toString();
            for (String entry : list) {
                String e = entry.trim();
                if (e.indexOf(':') >= 0 ? e.equals(full) : e.equals(id.getNamespace())) {
                    screen = true;
                    break;
                }
            }
        }
        SCREEN_BLOCKS.put(block, screen);
        return screen;
    }

    /** What the screens' list is, for the volume to see a change (a new list is a new object). */
    static Object configKey() {
        return ColorfulLightingConfig.bloomScreenBlocks();
    }

    /** The screens of the window the volume now holds (block positions as longs). Render thread. */
    static void noted(long[] positions) {
        int n = Math.min(positions.length, MAX_NOTED);
        boolean same = n == notedCount;
        for (int i = 0; i < n && same; i++) same = noted[i] == positions[i];
        if (same) return;
        System.arraycopy(positions, 0, noted, 0, n);
        notedCount = n;
        dirty = true;
    }

    /** The volume holds nothing (another world, the bloom off). Render thread. */
    static void clear() {
        notedCount = 0;
        boxCount = 0;
        lastCount = 0;
        refreshedFor = null;
    }

    /**
     * The nearest screens' boxes for the first pass, relative to the camera: {@code min} gets x, y, z and the strength,
     * {@code max} x, y, z and 0, four floats a screen. Returns how many. Render thread.
     */
    static int collect(ClientLevel level, Vec3 cam, float[] min, float[] max) {
        if (notedCount == 0 || level == null) return lastCount = 0;
        long tick = level.getGameTime();
        if (dirty || tick != refreshedTick || level != refreshedFor) refresh(level, tick);
        if (boxCount == 0) return lastCount = 0;
        for (int i = 0; i < boxCount; i++) {
            int o = i * 7;
            double dx = (boxes[o] + boxes[o + 3]) * 0.5 - cam.x, dy = (boxes[o + 1] + boxes[o + 4]) * 0.5 - cam.y, dz = (boxes[o + 2] + boxes[o + 5]) * 0.5 - cam.z;
            distance[i] = dx * dx + dy * dy + dz * dz;
            order[i] = i;
        }
        // nearest first (a handful at most)
        for (int i = 1; i < boxCount; i++) {
            int v = order[i];
            int j = i - 1;
            while (j >= 0 && distance[order[j]] > distance[v]) {
                order[j + 1] = order[j];
                j--;
            }
            order[j + 1] = v;
        }
        int n = Math.min(MAX, boxCount);
        for (int k = 0; k < n; k++) {
            int o = order[k] * 7, p = k * 4;
            min[p] = (float) (boxes[o] - cam.x);
            min[p + 1] = (float) (boxes[o + 1] - cam.y);
            min[p + 2] = (float) (boxes[o + 2] - cam.z);
            min[p + 3] = (float) boxes[o + 6];
            max[p] = (float) (boxes[o + 3] - cam.x);
            max[p + 1] = (float) (boxes[o + 4] - cam.y);
            max[p + 2] = (float) (boxes[o + 5] - cam.z);
            max[p + 3] = 0f;
        }
        return lastCount = n;
    }

    /** The boxes of the noted screens that give light now, read from their block entities. */
    private static void refresh(ClientLevel level, long tick) {
        dirty = false;
        refreshedTick = tick;
        refreshedFor = level;
        boxCount = 0;
        float strength = ColorfulLightingConfig.bloomScreenStrength();
        if (strength <= 0f) return;
        for (int i = 0; i < notedCount; i++) {
            AT.set(noted[i]);
            BlockState state = level.getBlockState(AT);
            if (!isScreen(state.getBlock())) continue;
            int light = state.getLightEmission(level, AT);
            if (light <= 0) continue;
            BlockEntity be = level.getBlockEntity(AT);
            if (be == null) continue;
            AABB box;
            try {
                box = be.getRenderBoundingBox();
            } catch (RuntimeException e) {
                continue;
            }
            if (box == null || !Double.isFinite(box.minX) || !Double.isFinite(box.maxX) || !Double.isFinite(box.minY)
                    || !Double.isFinite(box.maxY) || !Double.isFinite(box.minZ) || !Double.isFinite(box.maxZ)
                    || box.getXsize() > 256 || box.getYsize() > 256 || box.getZsize() > 256) continue;
            int o = boxCount * 7;
            boxes[o] = box.minX;
            boxes[o + 1] = box.minY;
            boxes[o + 2] = box.minZ;
            boxes[o + 3] = box.maxX;
            boxes[o + 4] = box.maxY;
            boxes[o + 5] = box.maxZ;
            boxes[o + 6] = strength * Math.min(15, light) / 15.0;
            boxCount++;
        }
    }

    /** For tests and '/cl bloom': the screens handed to the last pass. */
    public static int count() {
        return lastCount;
    }

    /** For tests: the screens the volume noted in its window. */
    public static int noted() {
        return notedCount;
    }
}
