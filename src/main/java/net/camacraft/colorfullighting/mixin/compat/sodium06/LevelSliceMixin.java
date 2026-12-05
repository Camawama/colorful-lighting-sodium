package net.camacraft.colorfullighting.mixin.compat.sodium06;

import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.camacraft.colorfullighting.common.BlockEntityNbtCache;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.accessors.LevelAccessor;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.camacraft.colorfullighting.compat.CompatRegistry;
import net.camacraft.colorfullighting.compat.distanthorizons.DhColorCache;
import net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat;
import net.camacraft.colorfullighting.compat.flywheel.FlywheelCompat;
import net.camacraft.colorfullighting.compat.valkyrienskies.VsCompat;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

@Pseudo
@Mixin(value = LevelSlice.class, remap = false)
public class LevelSliceMixin implements LevelAttachments, CompatRegistry<Level> {
    @Shadow
    @Final
    private ClientLevel level;

    @Override
    public ColoredLightEngine colorfullighting$getEngine() {
        return ((LevelAttachments) (Object) this.level).colorfullighting$getEngine();
    }

    @Override
    public VsCompat colorfullighting$getVSCompat() {
        return ((LevelAttachments) (Object) this.level).colorfullighting$getVSCompat();
    }

    @Override
    public DynamicLightsCompat colorfullighting$getDynamicLights() {
        return ((LevelAttachments) (Object) this.level).colorfullighting$getDynamicLights();
    }

    @Override
    public LevelAccessor colorfullighting$getAccessor() {
        return ((LevelAttachments) (Object) this.level).colorfullighting$getAccessor();
    }

    @Override
    public BlockEntityNbtCache colorfullighting$getNbtCache() {
        return ((LevelAttachments) (Object) this.level).colorfullighting$getNbtCache();
    }

    @Override
    public FlywheelCompat colorfullighting$getFlywheelCompat() {
        return ((LevelAttachments) (Object) this.level).colorfullighting$getFlywheelCompat();
    }

    @Override
    public DhColorCache colorfullighting$getDhColorCache() {
        return ((LevelAttachments) (Object) this.level).colorfullighting$getDhColorCache();
    }

    @Override
    public void colorfullighting$setDhColorCache(DhColorCache cache) {
        ((LevelAttachments) (Object) this.level).colorfullighting$setDhColorCache(cache);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T colorfullighting$getCompatInstance(CompatKey<Level, T> key) {
        return ((CompatRegistry<Level>) (Object) this.level).colorfullighting$getCompatInstance(key);
    }
}
