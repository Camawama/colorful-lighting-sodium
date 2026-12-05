package net.camacraft.colorfullighting.mixin.compat.sable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.engine_room.flywheel.backend.engine.CpuArena;
import dev.engine_room.flywheel.backend.engine.indirect.StagingBuffer;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import net.camacraft.colorfullighting.compat.flywheel.ColoredLightFlywheelStorage;
import net.camacraft.colorfullighting.compat.flywheel.ColoredLightStorageHolder;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps {@link ColoredLightFlywheelStorage} synchronized with Sable's {@code SableFlywheelLightStorage}.
 *
 * <p>Sable replaces Flywheel's {@code LightStorage} with {@code SableFlywheelLightStorage}, which
 * overrides {@code uploadChangedSections} and routes section allocation/freeing through
 * {@code collectSection(int sceneId, long section)} and {@code removeUnusedSections()} without
 * calling the superclass's single-scene hooks. Mirroring the exact arena slot index allocated by
 * Sable guarantees 1:1 slot parity with {@code SableLightLut} on the GPU for both scene 0 (world)
 * and all Sable sublevel scenes.
 */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.neoforge.compatibility.flywheel.SableFlywheelLightStorage", remap = false)
public abstract class SableFlywheelLightStorageMixin {
    @Shadow
    @Final
    private Int2ObjectMap<Long2IntMap> scene2SectionArenaIndexMap;

    @Inject(method = "collectSection(IJ)V", at = @At("TAIL"))
    private void colorfullighting$collectSection(int sceneId, long section, CallbackInfo ci) {
        ColoredLightFlywheelStorage storage = ((ColoredLightStorageHolder) (Object) this).colorfullighting$getColoredLightStorage();
        if (storage == null) return;
        Long2IntMap map = scene2SectionArenaIndexMap.get(sceneId);
        if (map == null) return;
        int arenaIndex = map.get(section);
        if (arenaIndex >= 0) {
            storage.collectSectionAtIndex(arenaIndex, section);
        }
    }

    @WrapOperation(
            method = "removeUnusedSections",
            at = @At(
                    value = "INVOKE",
                    target = "Ldev/engine_room/flywheel/backend/engine/CpuArena;free(I)V"
            )
    )
    private void colorfullighting$removeUnusedSection(CpuArena arena, int index, Operation<Void> original) {
        original.call(arena, index);
        ColoredLightFlywheelStorage storage = ((ColoredLightStorageHolder) (Object) this).colorfullighting$getColoredLightStorage();
        if (storage != null) {
            storage.removeSectionAtIndex(index);
        }
    }

    @Inject(method = "uploadChangedSections", at = @At("TAIL"))
    private void colorfullighting$uploadChangedSections(StagingBuffer staging, int dstVbo, CallbackInfo ci) {
        ColoredLightFlywheelStorage storage = ((ColoredLightStorageHolder) (Object) this).colorfullighting$getColoredLightStorage();
        if (storage != null) {
            storage.uploadChangedSections(staging);
        }
    }
}
