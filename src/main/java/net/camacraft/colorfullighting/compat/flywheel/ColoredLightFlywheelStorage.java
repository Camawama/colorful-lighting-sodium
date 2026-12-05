package net.camacraft.colorfullighting.compat.flywheel;

import dev.engine_room.flywheel.backend.engine.indirect.StagingBuffer;
import dev.engine_room.flywheel.backend.gl.GlTextureUnit;
import dev.engine_room.flywheel.backend.gl.TextureBuffer;
import dev.engine_room.flywheel.backend.gl.buffer.GlBuffer;
import dev.engine_room.flywheel.backend.gl.buffer.GlBufferType;
import dev.engine_room.flywheel.backend.gl.buffer.GlBufferUsage;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.camacraft.colorfullighting.ColorfulLighting;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.system.MemoryUtil;

import java.util.BitSet;

public class ColoredLightFlywheelStorage {
    public static final int BLOCKS_PER_SECTION = 18 * 18 * 18;
    public static final int LIGHT_SIZE_BYTES = BLOCKS_PER_SECTION * 4;
    public static final int SECTION_SIZE_BYTES = LIGHT_SIZE_BYTES;
    private static final int DEFAULT_ARENA_CAPACITY_SECTIONS = 64;
    private static final int INVALID_SECTION = -1;
    private static final long NO_SECTION = Long.MIN_VALUE;

    public static final int COLORED_LIGHT_BUFFER_BINDING = 8;
    /**
     * Texture unit for the buffer-texture fallback ({@link GlTextureUnit#T10} — keep in sync).
     * Flywheel's Samplers claim units 0-9 (DIFFUSE..NOISE), so 10 is the first free one; the
     * fragment-stage minimum of 16 combined units makes it safe everywhere flywheel runs.
     */
    public static final int COLORED_LIGHT_TEXTURE_UNIT = 10;
    /** Sampler uniform declared by colored_light.glsl below GLSL 430; bound by GlProgramMixin. */
    public static final String COLORED_LIGHT_SAMPLER_NAME = "_cl_coloredLightSections";

    @Nullable
    private final LevelAccessor level;

    private long arenaPtr;
    private int arenaCapacity;
    private final BitSet usedSlots = new BitSet();
    private final Long2IntMap section2ArenaIndex;
    private final Int2LongOpenHashMap index2Section;
    private final BitSet changed = new BitSet();
    private final SlowLightCollector collector;

    private final LongOpenHashSet pending = new LongOpenHashSet();
    private final LongOpenHashSet fresh = new LongOpenHashSet();
    private final Long2LongOpenHashMap collectedAt = new Long2LongOpenHashMap();
    private static final long TICK_NANOS = 50_000_000L;

    private int ssboHandle;
    private long ssboByteCapacity;

    private GlBuffer fallbackBuffer;
    private TextureBuffer fallbackTexture;
    private int maxFallbackSections = Integer.MAX_VALUE;
    private boolean warnedTextureLimit;

    private boolean deleted = false;

    public ColoredLightFlywheelStorage(@Nullable LevelAccessor level) {
        this.level = level;
        this.arenaCapacity = DEFAULT_ARENA_CAPACITY_SECTIONS;
        this.arenaPtr = MemoryUtil.nmemCalloc(arenaCapacity, SECTION_SIZE_BYTES);
        if (this.arenaPtr == 0L) {
            throw new OutOfMemoryError("Failed to allocate ColoredLightFlywheelStorage CPU arena");
        }
        this.section2ArenaIndex = new Long2IntOpenHashMap();
        this.section2ArenaIndex.defaultReturnValue(INVALID_SECTION);
        this.index2Section = new Int2LongOpenHashMap();
        this.index2Section.defaultReturnValue(NO_SECTION);
        this.collector = new SlowLightCollector(level);

        if (FlywheelCompat.isTextureFallback()) {
            maxFallbackSections = Math.max(1, TextureBuffer.MAX_TEXELS / BLOCKS_PER_SECTION);
            fallbackBuffer = new GlBuffer(GlBufferUsage.DYNAMIC_DRAW);
            fallbackBuffer.upload(arenaPtr, (long) capacity() * SECTION_SIZE_BYTES);
            fallbackTexture = new TextureBuffer(GL30C.GL_R32I);
            int previousActiveTexture = com.mojang.blaze3d.platform.GlStateManager._getActiveTexture();
            bindBuffers();
            com.mojang.blaze3d.platform.GlStateManager._activeTexture(previousActiveTexture);
        }
    }

    public int capacity() {
        return arenaCapacity;
    }

    private long indexToPointer(int index) {
        return arenaPtr + (long) index * SECTION_SIZE_BYTES;
    }

    private void ensureSlotCapacity(int minCapacity) {
        if (minCapacity <= arenaCapacity) return;
        int oldCap = arenaCapacity;
        int newCap = arenaCapacity;
        while (newCap < minCapacity) {
            newCap *= 2;
        }
        long newPtr = MemoryUtil.nmemRealloc(arenaPtr, (long) newCap * SECTION_SIZE_BYTES);
        if (newPtr == 0L) {
            throw new OutOfMemoryError("Failed to grow ColoredLightFlywheelStorage CPU arena to " + newCap + " sections");
        }
        MemoryUtil.memSet(newPtr + (long) oldCap * SECTION_SIZE_BYTES, 0, (long) (newCap - oldCap) * SECTION_SIZE_BYTES);
        arenaPtr = newPtr;
        arenaCapacity = newCap;
    }

    private int allocSlot() {
        int slot = usedSlots.nextClearBit(0);
        usedSlots.set(slot);
        ensureSlotCapacity(slot + 1);
        return slot;
    }

    private void freeSlot(int slot) {
        usedSlots.clear(slot);
    }

    public synchronized void delete() {
        if (deleted) return;
        pending.clear();
        fresh.clear();
        collectedAt.clear();
        if (arenaPtr != 0L) {
            MemoryUtil.nmemFree(arenaPtr);
            arenaPtr = 0L;
        }
        usedSlots.clear();
        if (fallbackTexture != null) {
            fallbackTexture.delete();
            fallbackTexture = null;
        }
        if (fallbackBuffer != null) {
            fallbackBuffer.delete();
            fallbackBuffer = null;
        }
        if (ssboHandle != 0) {
            GL15C.glDeleteBuffers(ssboHandle);
            ssboHandle = 0;
            ssboByteCapacity = 0;
        }
        section2ArenaIndex.clear();
        index2Section.clear();
        changed.clear();
        deleted = true;
    }

    private int indexForSection(long section) {
        if (level == null) return 0;
        int out = section2ArenaIndex.get(section);

        if (out == INVALID_SECTION) {
            out = allocSlot();
            section2ArenaIndex.put(section, out);
            index2Section.put(out, section);
            fresh.add(section);
        }
        return out;
    }

    public synchronized void removeSection(long section) {
        if (level == null) return;
        if (deleted) return;
        pending.remove(section);
        fresh.remove(section);
        collectedAt.remove(section);
        int index = section2ArenaIndex.remove(section);
        if (index != INVALID_SECTION) {
            index2Section.remove(index);
            freeSlot(index);
        }
    }

    public synchronized void collectSection(long section) {
        if (level == null) return;
        if (deleted) return;
        indexForSection(section);
        pending.add(section);
    }

    /**
     * Explicit-index mirroring for subclasses that replace {@code LightStorage}'s allocation path
     * (e.g. Sable's {@code SableFlywheelLightStorage}): pins {@code section} to the exact arena
     * index Sable placed in {@code SableLightLut}, guaranteeing 1:1 GPU index parity across scene 0
     * and all sublevel scenes.
     */
    public synchronized void collectSectionAtIndex(int index, long section) {
        if (level == null || deleted || index < 0) return;
        ensureSlotCapacity(index + 1);
        usedSlots.set(index);

        long previous = index2Section.get(index);
        if (previous != NO_SECTION && previous != section) {
            section2ArenaIndex.remove(previous);
            pending.remove(previous);
            fresh.remove(previous);
            collectedAt.remove(previous);
        }

        int existing = section2ArenaIndex.get(section);
        if (existing != index) {
            if (existing != INVALID_SECTION) {
                index2Section.remove(existing);
            }
            section2ArenaIndex.put(section, index);
            index2Section.put(index, section);
            fresh.add(section);
        }
        pending.add(section);
    }

    /** Frees the section occupying explicit arena slot {@code index} (used by Sable interop). */
    public synchronized void removeSectionAtIndex(int index) {
        if (level == null || deleted || index < 0) return;
        usedSlots.clear(index);
        long section = index2Section.remove(index);
        if (section != NO_SECTION) {
            pending.remove(section);
            fresh.remove(section);
            collectedAt.remove(section);
            section2ArenaIndex.remove(section);
        }
    }

    public synchronized void recollectSectionIfTracked(long section) {
        if (level == null) return;
        if (deleted) return;
        if (!section2ArenaIndex.containsKey(section)) return;
        pending.add(section);
    }

    private void collectPending() {
        if (pending.isEmpty()) return;
        long tick = System.nanoTime() / TICK_NANOS;
        for (LongIterator it = pending.iterator(); it.hasNext(); ) {
            long section = it.nextLong();
            int index = section2ArenaIndex.get(section);
            if (index == INVALID_SECTION) {
                it.remove();
                continue;
            }
            boolean isFresh = fresh.remove(section);
            if (!isFresh && collectedAt.containsKey(section) && collectedAt.get(section) == tick) continue;
            it.remove();
            collectedAt.put(section, tick);
            changed.set(index);
            long ptr = indexToPointer(index);
            MemoryUtil.memSet(ptr, 0, SECTION_SIZE_BYTES);
            collector.collectLightData(ptr, section);
        }
    }

    public synchronized void recollectAllTracked() {
        if (level == null) return;
        if (deleted) return;
        for (long section : section2ArenaIndex.keySet().toLongArray()) {
            pending.add(section);
            fresh.add(section);
        }
    }

    private void ensureSsboCapacity() {
        if (level == null) return;
        long needed = (long) capacity() * SECTION_SIZE_BYTES;
        if (ssboHandle != 0 && needed <= ssboByteCapacity) return;

        if (ssboHandle == 0) {
            ssboHandle = GL15C.glGenBuffers();
        }
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, ssboHandle);
        GL15C.glBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, needed, GL15C.GL_DYNAMIC_DRAW);
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, 0);
        ssboByteCapacity = needed;
        changed.set(0, capacity());
    }

    public synchronized void uploadChangedSections(StagingBuffer staging) {
        if (level == null) return;
        if (deleted) return;
        collectPending();
        ensureSsboCapacity();
        for (int i = changed.nextSetBit(0); i >= 0; i = changed.nextSetBit(i + 1)) {
            staging.enqueueCopy(indexToPointer(i), SECTION_SIZE_BYTES, ssboHandle, (long) i * SECTION_SIZE_BYTES);
        }
        changed.clear();
    }

    public synchronized void uploadChangedSectionsDirect() {
        if (level == null) return;
        if (deleted) return;
        collectPending();
        if (changed.isEmpty()) return;

        if (fallbackBuffer != null) {
            int sections = capacity();
            if (sections > maxFallbackSections) {
                if (!warnedTextureLimit) {
                    warnedTextureLimit = true;
                    ColorfulLighting.LOGGER.warn("Flywheel colored light needs {} sections but GL_MAX_TEXTURE_BUFFER_SIZE only fits {}; some flywheel-rendered objects will fall back to vanilla light", sections, maxFallbackSections);
                }
                sections = maxFallbackSections;
            }
            long needed = (long) sections * SECTION_SIZE_BYTES;
            if (fallbackBuffer.size() < needed) {
                fallbackBuffer.upload(indexToPointer(0), needed);
            } else {
                for (int i = changed.nextSetBit(0); i >= 0 && i < sections; i = changed.nextSetBit(i + 1)) {
                    fallbackBuffer.uploadSpan((long) i * SECTION_SIZE_BYTES, indexToPointer(i), SECTION_SIZE_BYTES);
                }
            }
            changed.clear();
            return;
        }

        ensureSsboCapacity();
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, ssboHandle);
        for (int i = changed.nextSetBit(0); i >= 0; i = changed.nextSetBit(i + 1)) {
            GL15C.glBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, (long) i * SECTION_SIZE_BYTES,
                    MemoryUtil.memByteBuffer(indexToPointer(i), SECTION_SIZE_BYTES));
        }
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, 0);
        changed.clear();
    }

    public synchronized void bindBuffers() {
        if (deleted) return;
        if (fallbackTexture != null) {
            GlTextureUnit.T10.makeActive();
            fallbackTexture.bind(fallbackBuffer.handle());
            return;
        }
        if (ssboHandle == 0) return;
        GL30C.glBindBufferRange(GL43C.GL_SHADER_STORAGE_BUFFER, COLORED_LIGHT_BUFFER_BINDING, ssboHandle, 0, ssboByteCapacity);
    }

    public synchronized String debugReport() {
        if (deleted) return "storage is deleted";
        int tracked = section2ArenaIndex.size();
        if (fallbackBuffer == null) {
            return "[" + describeLevel() + "] SSBO mode; tracked sections: " + tracked + ", buffer " + ssboByteCapacity + " bytes (handle " + ssboHandle + ")";
        }

        long bytes = Math.min(fallbackBuffer.size(), (long) Math.min(capacity(), maxFallbackSections) * SECTION_SIZE_BYTES);
        int ints = (int) (bytes / 4);

        long cpuNonZero = 0;
        long base = indexToPointer(0);
        for (int i = 0; i < ints; i++) {
            if (MemoryUtil.memGetInt(base + (long) i * 4) != 0) cpuNonZero++;
        }

        int[] gpuData = new int[ints];
        GlBufferType.COPY_READ_BUFFER.bind(fallbackBuffer.handle());
        GL15C.glGetBufferSubData(GlBufferType.COPY_READ_BUFFER.glEnum, 0, gpuData);
        long gpuNonZero = 0;
        for (int value : gpuData) {
            if (value != 0) gpuNonZero++;
        }

        return "[" + describeLevel() + "] texture mode; tracked sections: " + tracked
                + ", buffer " + fallbackBuffer.size() + " bytes (buffer handle " + fallbackBuffer.handle()
                + ", texture handle " + fallbackTexture.handle() + ", unit " + COLORED_LIGHT_TEXTURE_UNIT + ")"
                + ", CPU nonzero ints: " + cpuNonZero
                + ", GPU nonzero ints: " + gpuNonZero;
    }

    public String describeLevel() {
        if (level == null) return "placeholder";
        if (level instanceof Level realLevel) return realLevel.dimension().location().toString();
        return level.getClass().getSimpleName();
    }

    public boolean isDeleted() {
        return deleted;
    }
}
