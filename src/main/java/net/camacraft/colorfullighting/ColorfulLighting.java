package net.camacraft.colorfullighting;

import com.mojang.logging.LogUtils;
import net.camacraft.colorfullighting.accessors.MinecraftWrapper;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.ColorfulLightingConfig;
import net.camacraft.colorfullighting.common.accessors.ClientAccessor;
import net.camacraft.colorfullighting.compat.create.CreateCompat;
import net.camacraft.colorfullighting.compat.distanthorizons.DhCompat;
import net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat;
import net.camacraft.colorfullighting.compat.flywheel.FlywheelCompat;
import net.camacraft.colorfullighting.compat.oculus.OculusCompat;
import net.camacraft.colorfullighting.compat.oculus.ShaderpackAutoPatcher;
import net.camacraft.colorfullighting.compat.sable.SableCompat;
import net.camacraft.colorfullighting.compat.truedarkness.TrueDarknessCompat;
import net.camacraft.colorfullighting.compat.valkyrienskies.VsCompat;
import net.camacraft.colorfullighting.event.ClientEventListener;
import net.camacraft.colorfullighting.resourcemanager.InternalPackRegistration;
import net.camacraft.colorfullighting.resourcemanager.ModResourceManagers;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

@Mod(value = ColorfulLighting.MOD_ID, dist = Dist.CLIENT)
public class ColorfulLighting
{
    public static final String MOD_ID = "colorful_lighting";
    public static final String BUILT_IN_RESOURCE_PACK_ID = "colorful_lighting_core_shaders";
    public static final String CORE_SHADER_PACK_ID = MOD_ID + ":add_pack/" + BUILT_IN_RESOURCE_PACK_ID;
    public static final String BUILT_IN_LIGHT_RESOURCE_PATH = "/resourcepacks/" + BUILT_IN_RESOURCE_PACK_ID + "/assets/colorful_lighting/light";
    public static final Logger LOGGER = LogUtils.getLogger();
    public static ClientAccessor clientAccessor;

    public ColorfulLighting(IEventBus modEventBus, ModContainer container)
    {
        container.registerConfig(ModConfig.Type.CLIENT, ColorfulLightingConfig.SPEC);

        // The texture-mode force exists to debug the flywheel buffer-texture path, so make every
        // such session self-documenting: flywheel dumps each assembled shader to
        // <gameDir>/flywheel_sources/. Set here because this runs before flywheel's Compilation
        // class loads (it reads the property once in its static initializer).
        if (ColorfulLightingConfig.flywheelForceTextureMode()) {
            System.setProperty("flw.dumpShaderSource", "true");
            LOGGER.info("flywheelForceTextureMode: enabling flywheel shader source dumps (flywheel_sources/)");
        }

        ModResourceManagers.register(modEventBus);
        InternalPackRegistration.register(modEventBus);
        NeoForge.EVENT_BUS.register(new ClientEventListener());
        modEventBus.addListener(ColorfulLighting::onClientSetup);
        modEventBus.addListener(ColorfulLighting::onLoadingComplete);
    }

    public static void onClientSetup(FMLClientSetupEvent event) {
        clientAccessor = new MinecraftWrapper(Minecraft.getInstance());
        ColoredLightEngine.setEnabled(ColorfulLightingConfig.ENABLED.get());
    }

    public static void onLoadingComplete(FMLLoadCompleteEvent event) {
        ColoredLightEngine.onPacksInitialized();
        if (ModList.get().isLoaded("rubidium") || ModList.get().isLoaded("embeddium") || ModList.get().isLoaded("sodium")) {
            LOGGER.info("Sodium/Embeddium detected!");
        }
        if (ModList.get().isLoaded("oculus") || ModList.get().isLoaded("iris")) {
            OculusCompat.init();
            LOGGER.info("Iris/Oculus detected!");
            ShaderpackAutoPatcher.runOnStartup();
        }
        if (ModList.get().isLoaded("flywheel")) {
            FlywheelCompat.init();
            LOGGER.info("Flywheel detected!");
        }
        if (ModList.get().isLoaded("create")) {
            CreateCompat.init();
            LOGGER.info("Create detected!");
        }
        if (ModList.get().isLoaded("sable")) {
            SableCompat.init();
            LOGGER.info("Sable detected! Colored light will propagate on Sable / Create Aeronautics sublevels.");
        }
        if (ModList.get().isLoaded("valkyrienskies") || SableCompat.isAvailable()) {
            VsCompat.init();
            if (ModList.get().isLoaded("valkyrienskies")) {
                LOGGER.info("Valkyrien Skies detected!");
            }
        }
        if (ModList.get().isLoaded("immersive_portals") || ModList.get().isLoaded("imm_ptl_core")) {
            LOGGER.info("Immersive Portals detected! Colored light will follow dimensions seen through portals.");
        }
        if (ModList.get().isLoaded("darkness")) {
            LOGGER.info("True Darkness detected! Its lightmap darkening will follow the dimension being rendered (Immersive Portals views){}",
                    TrueDarknessCompat.isAvailable() ? "." : " - but its Darkness class could not be hooked, see the warning above.");
        }
        if (ModList.get().isLoaded("nvidium") || ModList.get().isLoaded("acedium")) {
            LOGGER.info("Nvidium/Acedium detected! Terrain light will be converted in their vertex encoder.");
        }
        if (ModList.get().isLoaded("distanthorizons")) {
            DhCompat.init();
            LOGGER.info("Distant horizons detected!");
        }
        DynamicLightsCompat.init();
    }
}
