package net.camacraft.colorfullighting.resourcemanager;

import com.mojang.datafixers.util.Pair;
import net.camacraft.colorfullighting.ColorfulLighting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.PackSource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import net.neoforged.neoforgespi.language.IModFileInfo;
import net.neoforged.neoforgespi.language.IModInfo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.List;

public class InternalPackRegistration {
    private static final String BUILT_IN_PACK_FOLDER = "resourcepacks";
    private static Path cachedPackPath;
    private static final List<Pair<ResourceLocation, Component>> packs = new ArrayList<>();
	private static final List<InternalPack> registerPacks = new ArrayList<>();

    public static void register(IEventBus bus) {
		registerPacks.add(makePack(
				ResourceLocation.parse("colorful_lighting:colorful_lighting_assets"),
				Component.literal("Colorful Lighting Assets"),
				true,
				Pack.Position.BOTTOM
		));
		registerPacks.add(makePack(
				ResourceLocation.parse("colorful_lighting:colorful_lighting_core_shaders"),
				Component.literal("Colorful Lighting Core Shaders"),
				false
		));
		// TODO(1.21.1): re-enable HBM shader override if HBM Modernized releases for 1.21.1
		if (ModList.get().isLoaded("embeddium")) {
			registerPacks.add(makePack(
					ResourceLocation.parse("colorful_lighting:colorful_lighting_embeddium_shaders"),
					Component.literal("Colorful Lighting Sodium Shaders"),
					false
			));
		} else if (ModList.get().isLoaded("rubidium")) {
			registerPacks.add(makePack(
					ResourceLocation.parse("colorful_lighting:colorful_lighting_rubidium_shaders"),
					Component.literal("Colorful Lighting Rubidium Shaders"),
					false
			));
		} else if (ModList.get().isLoaded("sodium")) {
			registerPacks.add(makePack(
					ResourceLocation.parse("colorful_lighting:colorful_lighting_sodium_shaders"),
					Component.literal("Colorful Lighting Sodium Shaders"),
					false
			));
		}
	    if (ModList.get().isLoaded("acedium")) {
		    registerPacks.add(makePack(
				    ResourceLocation.parse("colorful_lighting:colorful_lighting_acedium"),
				    Component.literal("Colorful Lighting Acedium Assets"),
				    false
		    ));
	    }
	    // Flywheel's shaders: the overrides that are the same for every supported Flywheel (instance shaders, fragment
	    // stage, the colored light includes), plus Flywheel's own internal vertex shaders with Colorful Lighting's lines,
	    // taken from the copy written for exactly the shaders this Flywheel ships. A stale copy (the 1.0.5 one under
	    // Flywheel 1.0.6) and an embedded pipeline it didn't cover failed to compile and dropped Flywheel to 'off' for the
	    // whole session; a Flywheel whose internal shaders match no copy now gets no overrides and keeps its own lighting.
	    if (ModList.get().isLoaded("flywheel")) {
		    flywheelShaderFamily = findFlywheelShaderFamily();
		    if (flywheelShaderFamily != null) {
			    if (ModList.get().isLoaded("sable")) {
				    if (sableFlywheelShadersMatch()) {
					    registerPacks.add(makePack(
							    ResourceLocation.parse("colorful_lighting:colorful_lighting_flywheel_shaders_sable"),
							    Component.literal("Colorful Lighting Flywheel Shaders (Sable)"),
							    false
					    ));
					    flywheelShaderFamily = flywheelShaderFamily + "+sable";
					    ColorfulLighting.LOGGER.info("Sable + Flywheel ({}) detected; colored light on Flywheel-rendered objects uses the Sable multi-scene shader pack",
							    flywheelShaderFamily);
				    } else {
					    flywheelShaderFamily = null;
					    ColorfulLighting.LOGGER.warn(
							    "Sable is installed with unrecognized Flywheel shader overrides; Flywheel-rendered objects keep Sable/Flywheel's own lighting");
				    }
			    } else {
				    registerPacks.add(makePack(
						    ResourceLocation.parse("colorful_lighting:colorful_lighting_flywheel_shaders"),
						    Component.literal("Colorful Lighting Flywheel Shaders"),
						    false
				    ));
				    registerPacks.add(makePack(
						    ResourceLocation.parse("colorful_lighting:colorful_lighting_flywheel_shaders_" + flywheelShaderFamily),
						    Component.literal("Colorful Lighting Flywheel Shaders (" + flywheelShaderFamily + ")"),
						    false
				    ));
				    ColorfulLighting.LOGGER.info("Flywheel ships the {} internal shaders; colored light on Flywheel-rendered objects uses the matching shader copies",
						    flywheelShaderFamily);
			    }
		    } else {
			    ColorfulLighting.LOGGER.warn(
					    "Flywheel ships internal shaders Colorful Lighting has no patched copy of (Flywheel updated?); Flywheel-rendered objects keep Flywheel's own lighting");
		    }
	    }

	    bus.addListener(EventPriority.LOWEST, InternalPackRegistration::addPackFinders);
    }
	
	private static InternalPack makePack(ResourceLocation id, MutableComponent displayName, boolean display) {
		IModFileInfo info = getPackInfo(id);
		// Important: findResource(String... path) expects path *segments*, not a single "a/b/c" string.
		// Passing a single string can produce a non-existent path inside the mod jar, making the pack empty.
		Path resourcePath = info.getFile().findResource(BUILT_IN_PACK_FOLDER, id.getPath());
		
		return new InternalPack(
				id, displayName,
				info, resourcePath,
				display
		);
	}
	
	private static InternalPack makePack(ResourceLocation id, MutableComponent displayName, boolean display, Pack.Position position) {
		IModFileInfo info = getPackInfo(id);
		// Important: findResource(String... path) expects path *segments*, not a single "a/b/c" string.
		// Passing a single string can produce a non-existent path inside the mod jar, making the pack empty.
		Path resourcePath = info.getFile().findResource(BUILT_IN_PACK_FOLDER, id.getPath());
		
		return new InternalPack(
				id, displayName,
				info, resourcePath,
				display, position
		);
	}
	
	public static void addPackFinders(AddPackFindersEvent event) {
        if (event.getPackType() == PackType.CLIENT_RESOURCES) {
	        for (InternalPack registerPack : registerPacks) {
		        if (!Files.exists(registerPack.resourcePath)) {
			        ColorfulLighting.LOGGER.error(
					        "Built-in core shader pack root not found at {} (mod file: {}). The pack will not load.",
					        registerPack.resourcePath, registerPack.info.getFile().getFilePath()
			        );
			        return;
		        }
		        
		        final PackLocationInfo locationInfo = new PackLocationInfo(
				        registerPack.addID,
				        registerPack.displayName,
				        PackSource.BUILT_IN,
				        Optional.empty()
		        );
		        final Pack.ResourcesSupplier supplier = new Pack.ResourcesSupplier() {
			        @Override
			        public PackResources openPrimary(PackLocationInfo location) {
				        return new PathPackResources(location, registerPack.resourcePath);
			        }

			        @Override
			        public PackResources openFull(PackLocationInfo location, Pack.Metadata metadata) {
				        return new PathPackResources(location, registerPack.resourcePath);
			        }
		        };
		        final Pack pack = Pack.readMetaAndCreate(
				        locationInfo,
				        supplier,
				        PackType.CLIENT_RESOURCES,
				        new PackSelectionConfig(!registerPack.display, registerPack.position, !registerPack.display)
		        );
		        if (pack != null) {
			        event.addRepositorySource((packConsumer) -> packConsumer.accept(pack));
		        }
	        }
			
	        seedInitialPackSelection();
        }
    }

    /**
     * Pre-selects the core shader pack in the options' saved pack list so the initial resource
     * load already includes it. This event fires from ClientModLoader.begin, after Options is
     * constructed but before Minecraft calls options.loadSelectedResourcePacks, so the id seeded
     * here is picked up by the very first resource load and updateShaderPack() has nothing to
     * reload at the title screen.
     * The pack is selected unconditionally (even when the engine is disabled): the patched
     * shaders must always be active to decode chunk meshes baked in the colored vertex format;
     * they render vanilla lighting when the engine is off via u_ColoredLightingEnabled.
     * Note: fixed-position packs are never written back by Options.updateResourcePacks, so this
     * has to run every boot; it cannot rely on a previous session having persisted the selection.
     */
    private static void seedInitialPackSelection() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.options == null) return;
        List<String> selectedIds = minecraft.options.resourcePacks;
	    for (InternalPack registerPack : registerPacks) {
		    if (!selectedIds.contains(registerPack.addID)) {
			    selectedIds.add(registerPack.addID);
		    }
	    }
    }

    private static boolean fileExists(IModInfo info, String path) {
        return Files.exists(info.getOwningFile().getFile().findResource(path.split("/")));
    }

    /**
     * The HBM shader override pack replaces HBM's block_lit shaders with copies extended to
     * decode colored light, so it may only load when the installed HBM ships exactly the shaders
     * the copies were derived from. On any mismatch (HBM updated its renderer) the pack stays
     * unregistered and no colored samples are encoded — machines keep correct brightness.
     */
    private static boolean hbmShadersMatchReference() {
        try {
            Path shaderDir = ModList.get().getModFileById("hbm_m").getFile()
                    .findResource("assets", "hbm_m", "shaders", "core");
            return resourceMatches(shaderDir.resolve("block_lit.vsh"), "/internal/hbm_reference_block_lit.vsh")
                    && resourceMatches(shaderDir.resolve("block_lit.fsh"), "/internal/hbm_reference_block_lit.fsh");
        } catch (Exception e) {
            ColorfulLighting.LOGGER.warn("Could not inspect HBM Modernized's shaders", e);
            return false;
        }
    }

    /**
     * The Flywheel shader families Colorful Lighting has patched copies of, newest first: {@code fw106} for Flywheel
     * 1.0.6 (builds 280 on: {@code flw_vertexId} counts from the model's base vertex), {@code fw105} for 1.0.4, 1.0.5
     * and the 1.0.6 betas. {@code /internal/flywheel_reference_<family>_*.vert} are Flywheel's own files for each.
     */
    private static final String[] FLYWHEEL_SHADER_FAMILIES = {"fw106", "fw105"};
    /** The family whose copies are loaded, or null (no Flywheel, or one Colorful Lighting has no copies for). */
    private static String flywheelShaderFamily;

    /** Whether Colorful Lighting's Flywheel shader copies are loaded (FlywheelCompat stays off without them). */
    public static boolean flywheelShadersActive() {
        return flywheelShaderFamily != null;
    }

    /** Whether Sable ships the multi-scene Flywheel shader overrides expected by colorful_lighting_flywheel_shaders_sable. */
    private static boolean sableFlywheelShadersMatch() {
        try {
            Path internal = ModList.get().getModFileById("sable").getFile()
                    .findResource("assets", "flywheel", "flywheel", "internal");
            Path lut = internal.resolve("light_lut.glsl");
            Path common = internal.resolve("common.vert");
            Path apiFrag = internal.resolve("api_impl.frag");
            if (!Files.exists(lut) || !Files.exists(common) || !Files.exists(apiFrag)) {
                return false;
            }
            String lutSrc = Files.readString(lut, java.nio.charset.StandardCharsets.UTF_8);
            String commonSrc = Files.readString(common, java.nio.charset.StandardCharsets.UTF_8);
            String apiFragSrc = Files.readString(apiFrag, java.nio.charset.StandardCharsets.UTF_8);
            return lutSrc.contains("_flw_chunkCoordToSectionIndex(uint sceneId,")
                    && commonSrc.contains("_flw_lightingSceneId")
                    && commonSrc.contains("_flw_lightingSceneMatrix")
                    && apiFragSrc.contains("flw_vertexLightingSceneId");
        } catch (Exception e) {
            ColorfulLighting.LOGGER.warn("Could not inspect Sable's Flywheel shader overrides", e);
            return false;
        }
    }

    /** The family whose reference copies match the internal vertex shaders the loaded Flywheel ships, or null. */
    private static String findFlywheelShaderFamily() {
        try {
            Path internal = ModList.get().getModFileById("flywheel").getFile()
                    .findResource("assets", "flywheel", "flywheel", "internal");
            for (String family : FLYWHEEL_SHADER_FAMILIES) {
                if (resourceMatches(internal.resolve("common.vert"), "/internal/flywheel_reference_" + family + "_common.vert")
                        && resourceMatches(internal.resolve("api_impl.vert"), "/internal/flywheel_reference_" + family + "_api_impl.vert")) {
                    return family;
                }
            }
        } catch (Exception e) {
            ColorfulLighting.LOGGER.warn("Could not inspect Flywheel's shaders", e);
        }
        return null;
    }

    private static boolean resourceMatches(Path installed, String referenceClasspath) throws java.io.IOException {
        if (!Files.exists(installed)) return false;
        try (var stream = ColorfulLighting.class.getResourceAsStream(referenceClasspath)) {
            if (stream == null) return false;
            String reference = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            String actual = Files.readString(installed, java.nio.charset.StandardCharsets.UTF_8);
            return normalizeShader(actual).equals(normalizeShader(reference));
        }
    }

    /** Line-ending and trailing-whitespace tolerant comparison; the GLSL itself must be identical. */
    private static String normalizeShader(String source) {
        StringBuilder result = new StringBuilder(source.length());
        for (String line : source.split("\n", -1)) {
            result.append(line.replace("\r", "").stripTrailing()).append('\n');
        }
        return result.toString().strip();
    }

    private static IModFileInfo getPackInfo(ResourceLocation pack) {
        if (!FMLLoader.isProduction()) {
            for (IModInfo mod : ModList.get().getMods()) {
                if (mod.getModId().startsWith("generated_") && fileExists(mod, "resourcepacks/" + pack.getPath())) {
                    return mod.getOwningFile();
                }
            }
        }
        return ModList.get().getModFileById(pack.getNamespace());
    }
	
	public static void enforcePacks(Minecraft mc, PackRepository repo) {
		boolean changed = false;
		for (InternalPack registerPack : registerPacks) {
			if (repo.getPack(registerPack.addID) != null && !repo.getSelectedIds().contains(registerPack.addID)) {
				repo.addPack(registerPack.addID);
				changed = true;
			}
		}
		if (changed)
			mc.reloadResourcePacks();
	}
}
