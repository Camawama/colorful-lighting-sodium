package net.camacraft.colorfullighting.common.api;

import net.camacraft.colorfullighting.api.CLBlockLightColorProvider;
import net.camacraft.colorfullighting.api.CLEntityLightColorProvider;
import net.camacraft.colorfullighting.common.util.ColorRGB4;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Backing store for the API's dynamic color providers. Genuinely global (registrations are
 * config-like, not per-level state), and read on the propagator/meshing hot paths, hence the
 * copy-on-write lists and the cheap empty checks before any iteration.
 */
public final class ApiProviderRegistry {
    private static final List<CLBlockLightColorProvider> BLOCK_PROVIDERS = new CopyOnWriteArrayList<>();
    private static final List<CLEntityLightColorProvider> ENTITY_PROVIDERS = new CopyOnWriteArrayList<>();
    /**
     * The overrides by block (2.14.4): a new map at every registration, never changed once published, so the light worker
     * and the meshing threads read it without a lock. Block has no equals/hashCode of its own, so a lookup is an identity
     * hash and a reference compare; empty (and skipped at once) in a pack where no mod registers one.
     */
    private static volatile Map<Block, CLBlockLightColorProvider[]> overrides = Collections.emptyMap();

    private ApiProviderRegistry() {}

    /** Adds an override for one block; several for one block are asked in the order they came. */
    public static synchronized void registerOverride(Block block, CLBlockLightColorProvider provider) {
        if (block == null || provider == null) return;
        Map<Block, CLBlockLightColorProvider[]> next = new IdentityHashMap<>(overrides);
        CLBlockLightColorProvider[] before = next.get(block);
        CLBlockLightColorProvider[] after;
        if (before == null) {
            after = new CLBlockLightColorProvider[] {provider};
        } else {
            after = java.util.Arrays.copyOf(before, before.length + 1);
            after[before.length] = provider;
        }
        next.put(block, after);
        overrides = next;
    }

    /** Whether some mod overrides this block's light colour (false at once while none does). */
    public static boolean hasOverride(Block block) {
        Map<Block, CLBlockLightColorProvider[]> map = overrides;
        return !map.isEmpty() && map.containsKey(block);
    }

    /**
     * The colour an override gives this placed block (the first non-negative answer of the block's overrides), or null when
     * the block has none or every one defers: the configured colour then stands. Any thread.
     */
    @Nullable
    public static ColorRGB4 getOverrideColor(Level level, BlockPos pos, BlockState state) {
        Map<Block, CLBlockLightColorProvider[]> map = overrides;
        if (map.isEmpty()) return null;
        CLBlockLightColorProvider[] providers = map.get(state.getBlock());
        if (providers == null) return null;
        for (CLBlockLightColorProvider provider : providers) {
            int rgb8 = provider.getLightColor(level, pos, state);
            if (rgb8 >= 0) return fromRGB8(rgb8);
        }
        return null;
    }

    public static void registerBlock(CLBlockLightColorProvider provider) {
        if (provider != null) BLOCK_PROVIDERS.add(provider);
    }

    public static void registerEntity(CLEntityLightColorProvider provider) {
        if (provider != null) ENTITY_PROVIDERS.add(provider);
    }

    public static boolean hasBlockProviders() {
        return !BLOCK_PROVIDERS.isEmpty();
    }

    /** First provider answer for this block, converted to RGB4, or null when all defer. */
    @Nullable
    public static ColorRGB4 getBlockColor(Level level, BlockPos pos, BlockState state) {
        if (BLOCK_PROVIDERS.isEmpty()) return null;
        for (CLBlockLightColorProvider provider : BLOCK_PROVIDERS) {
            int rgb8 = provider.getLightColor(level, pos, state);
            if (rgb8 >= 0) return fromRGB8(rgb8);
        }
        return null;
    }

    /** First provider answer for this entity, converted to RGB4, or null when all defer. */
    @Nullable
    public static ColorRGB4 getEntityColor(Entity entity) {
        if (ENTITY_PROVIDERS.isEmpty()) return null;
        for (CLEntityLightColorProvider provider : ENTITY_PROVIDERS) {
            int rgb8 = provider.getLightColor(entity);
            if (rgb8 >= 0) return fromRGB8(rgb8);
        }
        return null;
    }

    private static ColorRGB4 fromRGB8(int rgb8) {
        return ColorRGB4.fromRGB8((rgb8 >>> 16) & 0xFF, (rgb8 >>> 8) & 0xFF, rgb8 & 0xFF);
    }
}
