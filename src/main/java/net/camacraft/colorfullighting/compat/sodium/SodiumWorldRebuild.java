package net.camacraft.colorfullighting.compat.sodium;

import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;

/**
 * Isolated helper for scheduling Sodium 0.6/0.8 section rebuilds.
 * Only ever referenced behind a {@link SodiumCompat#isSodiumLoaded()} check so
 * Sodium classes are never loaded when running on the vanilla renderer.
 */
public final class SodiumWorldRebuild {
    private SodiumWorldRebuild() {}

    public static void scheduleRebuild(int sectionX, int sectionY, int sectionZ, boolean important) {
        SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        if (renderer != null) {
            renderer.scheduleRebuildForChunk(sectionX, sectionY, sectionZ, important);
        }
    }
}
