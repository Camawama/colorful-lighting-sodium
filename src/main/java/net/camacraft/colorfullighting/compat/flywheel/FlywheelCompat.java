package net.camacraft.colorfullighting.compat.flywheel;

import net.camacraft.colorfullighting.common.Config;

/**
 * Flywheel compatibility facade.
 *
 * <p>TODO(1.21.1): Flywheel mixins and ColoredLightFlywheelStorage are temporarily excluded during
 * Phase 1 (core + vanilla renderer); re-enable when Flywheel 1.21.1 compat is restored.
 */
public class FlywheelCompat {
    private static boolean isAvailable = false;
    private static boolean textureFallback = false;

    public static void init() {
        isAvailable = false;
    }

    public static boolean isAvailable() {
        return isAvailable;
    }

    public static boolean isTextureFallback() {
        return textureFallback;
    }

    public static float nightVibrancy() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.level == null) return 0f;
        float night = mc.level.getStarBrightness(mc.getTimer().getGameTimeDeltaPartialTick(false));
        return Math.max(0f, Math.min(1f, night * Config.getMoonVibrancy(mc.level.getMoonPhase())));
    }

    public static String debugReportAll() {
        return "Flywheel colored light is inactive (not yet enabled on NeoForge 1.21.1)";
    }

    public static String describeMode() {
        return "Flywheel colored light is not yet enabled on NeoForge 1.21.1";
    }

    public FlywheelCompat() {}

    public void deleteStorage() {}

    public void recollectAllTracked() {}

    public void onLightUpdate(int sectionX, int sectionY, int sectionZ, long dirtySection, net.minecraft.world.level.Level level) {}
}
