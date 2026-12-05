package net.camacraft.colorfullighting.compat.flywheel;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.engine_room.flywheel.backend.gl.GlCompat;
import net.camacraft.colorfullighting.ColorfulLighting;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.Config;
import net.camacraft.colorfullighting.common.accessors.LevelAccessor;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.neoforged.fml.ModList;

public class FlywheelCompat {
    private static boolean isAvailable = false;

    /**
     * True when flywheel shaders compile below GLSL 430 and the colored light section data must
     * therefore travel as a buffer texture instead of an SSBO. Decided once on the render thread
     * before any flywheel program can exist; read by ColoredLightFlywheelStorage and GlProgramMixin.
     */
    private static boolean textureFallback;

    private static ColoredLightFlywheelStorage placeholder;
    private ColoredLightFlywheelStorage storage;

    public static void init() {
        if (!hasClass("dev.engine_room.flywheel.backend.engine.LightStorage")
                || !hasClass("dev.engine_room.flywheel.backend.engine.CpuArena")
                || !hasClass("dev.engine_room.flywheel.backend.engine.indirect.StagingBuffer")
                || !hasClass("dev.engine_room.flywheel.backend.gl.GlCompat")
                || !hasMethod("dev.engine_room.flywheel.backend.engine.LightStorage", "level")) {
            ColorfulLighting.LOGGER.warn("Flywheel is installed but not a supported version; colored light on flywheel-rendered objects is disabled");
            return;
        }
        if (!net.camacraft.colorfullighting.resourcemanager.InternalPackRegistration.flywheelShadersActive()) {
            return;
        }
        RenderSystem.recordRenderCall(() -> {
            isAvailable = ModList.get().isLoaded("flywheel");

            if (isAvailable) {
                textureFallback = FlwIndirect.checkVersion();
                ColorfulLighting.LOGGER.info("Flywheel colored light mode: {} (flywheel GLSL {})",
                        textureFallback ? "buffer texture" : "SSBO", GlCompat.MAX_GLSL_VERSION);
                placeholder = new ColoredLightFlywheelStorage(null);
            } else {
                textureFallback = true;
            }
        });
    }

    private static boolean hasClass(String className) {
        try {
            Class.forName(className, false, FlywheelCompat.class.getClassLoader());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean hasMethod(String className, String methodName) {
        try {
            Class.forName(className, false, FlywheelCompat.class.getClassLoader()).getMethod(methodName);
            return true;
        } catch (Throwable t) {
            return false;
        }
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
        StringBuilder report = new StringBuilder();
        ColoredLightEngine.forEach(engine -> {
            LevelAccessor accessor = engine.getLevel();
            FlywheelCompat compat = ((LevelAttachments) accessor).colorfullighting$getFlywheelCompat();
            if (compat != null && compat.storage != null) {
                if (!report.isEmpty()) report.append('\n');
                report.append(compat.storage.debugReport());
            }
        });
        return report.isEmpty() ? "No active Flywheel colored light storages" : report.toString();
    }

    public static String describeMode() {
        if (!isAvailable()) {
            return "Flywheel colored light is inactive";
        }
        String glsl = String.valueOf(GlCompat.MAX_GLSL_VERSION);
        return textureFallback
                ? "Flywheel colored light mode: buffer texture (flywheel GLSL " + glsl + ")"
                : "Flywheel colored light mode: SSBO (flywheel GLSL " + glsl + ")";
    }

    public FlywheelCompat() {
        storage = null;
    }

    public ColoredLightFlywheelStorage getStorage() {
        return storage == null ? placeholder : storage;
    }

    public void setStorage(ColoredLightFlywheelStorage strg) {
        if (storage != null && !storage.isDeleted()) {
            throw new RuntimeException("Replacing non-deleted light storage.");
        }
        storage = strg;
    }

    public void deleteStorage() {
        if (storage != null) {
            storage.delete();
        }
    }

    public void recollectAllTracked() {
        if (storage != null) {
            storage.recollectAllTracked();
        }
    }

    public void onLightUpdate(int sectionX, int sectionY, int sectionZ, long dirtySection, net.minecraft.world.level.Level level) {
        ColoredLightFlywheelStorage s = getStorage();
        if (s != null) {
            s.recollectSectionIfTracked(dirtySection);
        }
        if (isAvailable && level != null) {
            var manager = dev.engine_room.flywheel.impl.visualization.VisualizationManagerImpl.get(level);
            if (manager != null) {
                manager.onLightUpdate(net.minecraft.core.SectionPos.of(sectionX, sectionY, sectionZ), net.minecraft.world.level.LightLayer.BLOCK);
            }
        }
    }
}
