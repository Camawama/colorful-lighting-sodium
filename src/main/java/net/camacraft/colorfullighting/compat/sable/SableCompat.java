package net.camacraft.colorfullighting.compat.sable;

import net.camacraft.colorfullighting.ColorfulLighting;
import net.camacraft.colorfullighting.compat.valkyrienskies.VsCompat;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * Sable / Create Aeronautics compatibility facade.
 *
 * <p>Deliberately references no Sable classes so it is always safe to load when Sable is absent;
 * all Sable-specific logic lives in {@link SableCompatImpl}.
 */
public final class SableCompat {
    private static boolean available;

    private SableCompat() {}

    public static void init() {
        if (!ModList.get().isLoaded("sable")) {
            available = false;
            return;
        }
        if (!hasClass("dev.ryanhcode.sable.Sable")
                || !hasClass("dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer")
                || !hasClass("dev.ryanhcode.sable.sublevel.ClientSubLevel")
                || !hasClass("dev.ryanhcode.sable.companion.math.Pose3dc")) {
            ColorfulLighting.LOGGER.warn("Sable is installed but expected API classes were not found; Sable sublevel lighting compat is disabled");
            available = false;
            return;
        }
        available = true;
    }

    private static boolean hasClass(String className) {
        try {
            Class.forName(className, false, SableCompat.class.getClassLoader());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isAvailable() {
        return available;
    }

    /** Per-level sublevel tracker used by {@link VsCompat}; null when Sable is absent. */
    public interface Handler {
        void tick(Level level);
        @Nullable
        double[] renderWorldToShip(Level level, long shipId);
    }

    @Nullable
    public static Handler createHandler(VsCompat host) {
        if (!available) return null;
        return new SableCompatImpl(host);
    }

    /** Marks a Sable sublevel render section dirty when colored light finishes propagating (vanilla renderer path). */
    public static void markSectionDirty(Level level, int sectionX, int sectionY, int sectionZ) {
        if (!available) return;
        SableCompatImpl.markSectionDirty(level, sectionX, sectionY, sectionZ);
    }

    /** Computes colored packed light for an entity accounting for Sable sublevel shadows and colored light. */
    public static int getEntityPackedLight(Entity entity, float partialTicks) {
        return SableCompatImpl.getEntityPackedLight(entity, partialTicks);
    }
}
