package net.camacraft.colorfullighting.compat.distanthorizons;

import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModList;

import javax.annotation.Nullable;

/**
 * Distant Horizons compatibility facade.
 *
 * <p>TODO(1.21.1): DhCompatImpl and DhTerrainColorShaderProgram are temporarily excluded from the
 * Phase 1 NeoForge 1.21.1 build; re-wire calls to DhCompatImpl once DH 1.21.1 API is added.
 */
public final class DhCompat {
    public static final String MOD_ID = "distanthorizons";
    public static final int SUPPORTED_API_MAJOR = 7;

    private static Boolean loaded;
    private static volatile int debugMode = 0;

    private DhCompat() {}

    public static boolean isLoaded() {
        if (loaded == null) loaded = ModList.get().isLoaded(MOD_ID);
        return loaded;
    }

    public static boolean isOverrideEnabled() {
        return false;
    }

    public static int getDebugMode() { return debugMode; }
    public static void setDebugMode(int mode) { debugMode = mode; }

    public static void init() {}

    public static String setOverrideEnabled(boolean enable) {
        return "Distant Horizons compat is not yet enabled on NeoForge 1.21.1";
    }

    public static void onSectionsDirty(ColoredLightEngine engine, long[] sectionPositions) {}

    @Nullable
    public static DhColorCache getActiveCache() {
        return null;
    }

    public static void requestEmergencyUnbind() {}

    public static void clientTick() {}

    public static void onLevelUnload(Level level) {}

    @Nullable
    public static DhColorVolume getOrCreateVolume() {
        return null;
    }

    public static String describeStatus() {
        return "Distant Horizons: compat not yet enabled on NeoForge 1.21.1";
    }
}
