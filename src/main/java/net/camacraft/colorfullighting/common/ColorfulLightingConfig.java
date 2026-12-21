package net.camacraft.colorfullighting.common;

import net.minecraftforge.common.ForgeConfigSpec;

public class ColorfulLightingConfig {
    private static final ForgeConfigSpec.Builder BUILDER = new ForgeConfigSpec.Builder();

    /**
     * How hard the colored light propagator is allowed to work.
     *
     * <p>Colored light is computed on a background thread after a chunk has already loaded, and every
     * chunk it finishes makes the renderer rebuild and re-upload that chunk's mesh. Working faster
     * fills the light in sooner but concentrates those mesh uploads, which is what can stutter on a
     * slower machine. Pausing between passes spreads them out.
     *
     * <p><b>The pause is proportional to the work just done, not a fixed number of milliseconds.</b>
     * A propagation pass cannot be interrupted mid-chunk, so the smallest unit of work is one whole
     * chunk — which in the Nether costs far more than any sane fixed budget. A fixed 8ms pause after
     * a 15ms chunk barely throttles anything; measurements showed a "gentle" fixed pause moving the
     * duty cycle only from 67% to 60%. Pausing for {@code work x pauseFactor} instead gives a duty
     * cycle of {@code 1 / (1 + pauseFactor)} regardless of how expensive a chunk turns out to be.
     *
     * @param budgetMillis how long a pass keeps propagating before pausing (a pass always finishes
     *                     the chunk it started, so this is a floor, not a ceiling)
     * @param pauseFactor  multiple of the elapsed work time to pause for; 0 yields instead of sleeping
     */
    public enum LightUpdateSpeed {
        FASTEST(8, 0.0),   // 100% duty
        FAST(8, 0.25),     //  80% duty
        BALANCED(8, 1.0),  //  50% duty
        GENTLE(4, 3.0);    //  25% duty

        private final long budgetMillis;
        private final double pauseFactor;

        LightUpdateSpeed(long budgetMillis, double pauseFactor) {
            this.budgetMillis = budgetMillis;
            this.pauseFactor = pauseFactor;
        }

        public long budgetNanos() { return budgetMillis * 1_000_000L; }
        public double pauseFactor() { return pauseFactor; }
    }

    public static final ForgeConfigSpec.BooleanValue ENABLED;
    public static final ForgeConfigSpec.BooleanValue AUTO_PATCH_SHADERPACKS;
    public static final ForgeConfigSpec.EnumValue<LightUpdateSpeed> LIGHT_UPDATE_SPEED;
    public static final ForgeConfigSpec.BooleanValue FLYWHEEL_FORCE_TEXTURE_MODE;
    public static final ForgeConfigSpec.BooleanValue AUTO_EMITTER_COLORS;
    /**
     * Colored lighting on Distant Horizons LODs. {@link #AUTO} (the default) is on whenever Distant Horizons is installed;
     * {@code /cl dh on|off} pins it. Replaces the boolean {@code dhLodColor} (default false) of 2.7.2 and before, which every
     * existing config held as {@code false} whether or not anyone chose it, so it isn't read: an install that wants it off
     * says so again with {@code /cl dh off}.
     */
    public enum DhLodColorMode { AUTO, ON, OFF }

    public static final ForgeConfigSpec.EnumValue<DhLodColorMode> DH_LOD_COLOR_MODE;
    public static final ForgeConfigSpec.BooleanValue DH_LODS_START_AT_VANILLA_FADE;
    public static final ForgeConfigSpec.BooleanValue DH_LODS_HIDDEN_IN_FLUIDS;
    public static final ForgeConfigSpec.BooleanValue DH_TRANSLUCENT_LODS_KEEP_DH_FADE;
    public static final ForgeConfigSpec.BooleanValue SMOOTH_LIGHT_STAYS_BEHIND_BLOCKERS;
    /** How a quad's two triangles are split under smooth lighting (2.14.12; see {@link #aoStyle()}). */
    public enum AoStyle { EVEN, VANILLA }
    public static final ForgeConfigSpec.EnumValue<AoStyle> AO_STYLE;
    public static final ForgeConfigSpec.BooleanValue XAERO_MINIMAP_COLORS;
    public static final ForgeConfigSpec.BooleanValue XAERO_WORLD_MAP_COLORS;
    public static final ForgeConfigSpec.BooleanValue PARTICLE_LIGHT_RAMPS;
    public static final ForgeConfigSpec.BooleanValue BLACKLIGHT;
    public static final ForgeConfigSpec.DoubleValue BLACKLIGHT_STRENGTH;
    public static final ForgeConfigSpec.BooleanValue BLACKLIGHT_ENTITIES;
    public static final ForgeConfigSpec.BooleanValue BLOOM;
    public static final ForgeConfigSpec.DoubleValue BLOOM_STRENGTH;
    public static final ForgeConfigSpec.DoubleValue BLOOM_THRESHOLD;
    public static final ForgeConfigSpec.BooleanValue BLOOM_SMOOTHING;
    public static final ForgeConfigSpec.DoubleValue BLOOM_DAYLIGHT_FADE;
    public static final ForgeConfigSpec.DoubleValue BLOOM_SCREEN_STRENGTH;
    public static final ForgeConfigSpec.ConfigValue<java.util.List<? extends String>> BLOOM_SCREEN_BLOCKS;

    public static final ForgeConfigSpec SPEC;

    static {
        ENABLED = BUILDER.comment("Enable colorful lighting").define("enabled", true);
        FLYWHEEL_FORCE_TEXTURE_MODE = BUILDER
                .comment(
                        "TESTING ONLY. Caps flywheel's GLSL version at 410, forcing the whole flywheel pipeline down",
                        "the same path older GPUs (e.g. GL 4.1 Macs) take: colored light travels as a buffer texture",
                        "instead of an SSBO. Takes effect on the next game launch (the mode is baked into every",
                        "compiled flywheel shader). Use '/flywheel backend instancing' with this - the indirect",
                        "backend needs GLSL 460 and cannot work while capped. Toggle with '/cl debug flywheel texture|auto'.")
                .define("flywheelForceTextureMode", false);
        AUTO_PATCH_SHADERPACKS = BUILDER
                .comment("Automatically create '<Pack> + ColorfulLighting' copies of shaderpacks that decode colored lighting (requires Oculus)")
                .define("autoPatchShaderpacks", false);
        AUTO_EMITTER_COLORS = BUILDER
                .comment(
                        "Automatically derive a light color from a block's texture for light sources that have",
                        "no configured color (typically modded blocks). Bright texture pixels dominate the sample,",
                        "so a lamp glows in the color of its glowing part rather than its casing. Blocks whose",
                        "color depends on position (via a block color provider) are tinted per position.",
                        "Disable to make unconfigured light sources emit plain white light as before.")
                .define("autoEmitterColors", true);
        PARTICLE_LIGHT_RAMPS = BUILDER
                .comment(
                        "Vanilla's own particle light ramps redone in the colored light format. The portal and",
                        "enchantment-table particles brighten with age by raising the sky byte of their light,",
                        "flames and glow particles raise the block byte, lava's ember sets it full; that bit",
                        "arithmetic reads a colored value wrongly (a portal particle by day was black and faded",
                        "to purple). On: the same ramps on the colored value, colour kept. Off: vanilla's math.")
                .define("particleLightRamps", true);
        DH_LOD_COLOR_MODE = BUILDER
                .comment(
                        "Colored lighting on Distant Horizons LODs. Remembers the light colours of chunks you",
                        "visit and replays them on the LODs after those chunks unload, out to about 1500 blocks.",
                        "Needs Distant Horizons 3.x (DhApi 7). Costs ~56MB of VRAM while enabled.",
                        "  AUTO - on whenever Distant Horizons is installed (default)",
                        "  ON   - on (the same as AUTO; kept so a choice made in game reads back as made)",
                        "  OFF  - off",
                        "Set in game with '/cl dh on', '/cl dh off' and '/cl dh auto'.")
                .defineEnum("dhLodColorMode", DhLodColorMode.AUTO);
        DH_LODS_START_AT_VANILLA_FADE = BUILDER
                .comment(
                        "With colored LOD lighting on, where the colored LODs begin. On: where Distant Horizons starts fading",
                        "the vanilla terrain into its LODs, outright. Off: DH's own near clip, dithered out to 1.5 times it,",
                        "about half the render distance; an LOD there sits under the vanilla terrain and shows through every",
                        "non-full block (carpets, slabs, iron bars) as a full cube. Camafy does the same for DH's own LOD",
                        "program (render.distantHorizonsLodsStartAtVanillaFade).")
                .define("dhLodsStartAtVanillaFade", true);
        DH_TRANSLUCENT_LODS_KEEP_DH_FADE = BUILDER
                .comment(
                        "With dhLodsStartAtVanillaFade on, translucent LODs (water, ice, glass) still dither in from Distant",
                        "Horizons' own near clip as DH draws them; the opaque ones (land, the sea floor) start at the vanilla fade.",
                        "Off: every LOD starts outright at the vanilla fade, which over deep water drew a sharp ring there (DH's",
                        "vanilla fade counts the vanilla sea floor as far away and swaps it for the LOD sea as soon as there is one).")
                .define("dhTranslucentLodsKeepDhFade", true);
        DH_LODS_HIDDEN_IN_FLUIDS = BUILDER
                .comment(
                        "With colored LOD lighting on, no LOD is drawn while the camera is in water, lava or powder snow (or",
                        "blind). Distant Horizons paints every LOD in the fog colour then, but the sky behind them isn't that",
                        "colour, so far land showed through the water as pale shapes. Vanilla has no terrain past its fog there",
                        "either. Camafy does the same for DH's own LOD program (render.distantHorizonsLodsHiddenInFluids).")
                .define("dhLodsHiddenInFluids", true);
        SMOOTH_LIGHT_STAYS_BEHIND_BLOCKERS = BUILDER
                .comment(
                        "Smooth lighting takes a block face's light from the cells round its corners. With this on, a",
                        "neighbour's colored light counts only as far as it could reach the face: light loses a level per",
                        "block, so a cell more than a level brighter than the way it would come by got its light round",
                        "something that stops it. Open scenes look exactly as with this off; light just doesn't glow round",
                        "blocks that stop it: no bright patch under and beside a shut door on its dark side, no light round",
                        "a beacon or lamp walled in tinted glass. Off: the old blend, which spread such light a block wide.")
                .define("smoothLightStaysBehindBlockers", true);
        AO_STYLE = BUILDER
                .comment(
                        "Which diagonal a block face's two triangles are split along under smooth lighting. EVEN: Embeddium's",
                        "choice, the diagonal through the face's brighter corners, so the shadow round a block standing on the",
                        "ground follows the block on all four corners. VANILLA: the game's own fixed diagonal, so two of the four",
                        "corners of that shadow spread and two are cut off (the slanted, rhombus-like shadow of the game without",
                        "Embeddium). Takes effect as chunks are rebuilt (F3+A). -Dcolorfullighting.aoStyle=vanilla|even overrides it.")
                .defineEnum("aoStyle", AoStyle.EVEN);
        XAERO_MINIMAP_COLORS = BUILDER
                .comment(
                        "Xaero's Minimap with its Lighting option on, on the chunks the minimap draws itself (without Xaero's",
                        "World Map, or with its 'World Map chunks' option off): the block-lit part of a map pixel takes the",
                        "color of the light there (a red lamp's surroundings show red at night), in cave mode too. A pixel is",
                        "redrawn when its light's color changes. While on, the minimap draws its own chunks in cave mode even",
                        "with the World Map installed (its cave layers carry no colors in singleplayer). Off: Xaero's grey",
                        "lighting and its own choice of chunks.")
                .define("xaeroMinimapColors", true);
        XAERO_WORLD_MAP_COLORS = BUILDER
                .comment(
                        "Xaero's World Map with its Lighting option on (the World Map screen, and the minimap when it shows",
                        "World Map chunks): the same colors, recorded when the World Map itself updates a chunk you are near",
                        "and kept with its map (a .clcolors file beside each region), so a place keeps the colors it had when",
                        "you were last there. Nothing is read for places you haven't been. The World Map's cave layers stay",
                        "grey in singleplayer (it builds them from the world save); the minimap shows caves from its own",
                        "chunks (xaeroMinimapColors). Off: Xaero's grey lighting (what was recorded stays on disk).")
                .define("xaeroWorldMapColors", true);
        LIGHT_UPDATE_SPEED = BUILDER
                .comment(
                        "How quickly colored light fills in after chunks load.",
                        "Faster looks better; slower spreads out chunk mesh rebuilds and can help framerate on lower-end machines.",
                        "Change this with the game closed - the log line 'Colored light engine reset (lightUpdateSpeed=...)'",
                        "reports the value actually in force.",
                        "  FASTEST  - no pause; light fills in as fast as the CPU allows (default)",
                        "  FAST     - pauses for 1/4 of the time it spent working (~80% speed)",
                        "  BALANCED - pauses for as long as it worked (~50% speed)",
                        "  GENTLE   - pauses for 3x as long as it worked (~25% speed)")
                .defineEnum("lightUpdateSpeed", LightUpdateSpeed.FASTEST);
        BLACKLIGHT = BUILDER
                .comment(
                        "Blacklight: a light whose color is 'uv' (a block in a resource pack's light/emitters.json, written",
                        "as 'uv;15' where a color would be, or a dynamic light of another mod) is ultraviolet. Little is seen",
                        "of the light itself but a dim violet; the blocks it falls on glow in their own color by how saturated",
                        "that color is, and whites a pale blue, in the dark too. Drawn by Embeddium's terrain shaders, on",
                        "blocks (not on entities, and not under an Oculus shader pack). No block is a blacklight unless a",
                        "pack says so, and without one this costs nothing. Off: such lights are plain dim violet lights.",
                        "Toggle with '/cl blacklight on|off'.")
                .define("blacklight", true);
        BLACKLIGHT_STRENGTH = BUILDER
                .comment("How strongly blocks glow under blacklight (1 is the default look, 0 nothing).")
                .defineInRange("blacklightStrength", 1.0, 0.0, 4.0);
        BLACKLIGHT_ENTITIES = BUILDER
                .comment("Whether mobs, players, items in frames and block entities glow under blacklight too (their saturated",
                        "colors, as blocks). Drawn by the game's own entity shaders; the hand and what other mods draw with",
                        "shaders of their own stay as they are. Off: only blocks glow.")
                .define("blacklightEntities", true);
        BLOOM = BUILDER
                .comment(
                        "Bloom: light sources (blocks that emit light, by their light's color) and what glows under blacklight",
                        "spread a soft glow over the picture round them. A pass over the finished world picture; nothing is",
                        "drawn and nothing costs while it is off. Not under an Oculus shader pack (packs have their own).",
                        "Toggle with '/cl bloom on|off'.")
                .define("bloom", false);
        BLOOM_STRENGTH = BUILDER
                .comment("How strong the bloom is (1 is the default look).")
                .defineInRange("bloomStrength", 1.0, 0.0, 4.0);
        BLOOM_THRESHOLD = BUILDER
                .comment(
                        "How bright a pixel of a light source must be to glow (0 to 1). Lower and the whole of a lamp glows,",
                        "its dark frame too; higher and only its brightest pixels do.")
                .defineInRange("bloomThreshold", 0.3, 0.0, 0.95);
        BLOOM_SMOOTHING = BUILDER
                .comment("The bloom is evened out over a few frames (about a thirtieth of a second), so the glow does not waver as",
                        "the camera or a light moves. Off: every frame's glow is that frame's alone.")
                .define("bloomSmoothing", true);
        BLOOM_DAYLIGHT_FADE = BUILDER
                .comment("How much the bloom fades in daylight, as an eye used to the day sees a lamp: by the sky light where the",
                        "camera is and the sun's height, followed over about a second. 0: the same glow day and night; 1: none at",
                        "noon under the open sky. Caves, rooms without daylight and the night keep the full glow.")
                .defineInRange("bloomDaylightFade", 0.75, 0.0, 1.0);
        BLOOM_SCREEN_STRENGTH = BUILDER
                .comment("How strongly a screen's picture glows (WaterFrames' frames, TVs and projectors, and the blocks in",
                        "bloomScreenBlocks): the whole picture glows faintly by its own brightness, while the block gives light.",
                        "0: screens don't glow.")
                .defineInRange("bloomScreenStrength", 0.15, 0.0, 1.0);
        BLOOM_SCREEN_BLOCKS = BUILDER
                .comment("Blocks that draw a picture over more than their own block (block ids, or a mod's id for all its blocks):",
                        "the bloom takes the picture they draw for the light source instead of their own block.")
                .defineListAllowEmpty(java.util.List.of("bloomScreenBlocks"), () -> java.util.List.of("waterframes"),
                        o -> o instanceof String);
        SPEC = BUILDER.build();
    }

    /** Safe before the config file is loaded; auto colors stay off until the config is available. */
    public static boolean autoEmitterColors() {
        return SPEC.isLoaded() && AUTO_EMITTER_COLORS.get();
    }

    private static final String BLACKLIGHT_PROPERTY = System.getProperty("colorfullighting.blacklight");
    private static final String BLOOM_PROPERTY = System.getProperty("colorfullighting.bloom");

    /**
     * Whether blacklight is drawn. On (the default) until the config is available; {@code -Dcolorfullighting.blacklight=true|false}
     * overrides the file, for tests.
     */
    public static boolean blacklight() {
        if (BLACKLIGHT_PROPERTY != null) return Boolean.parseBoolean(BLACKLIGHT_PROPERTY);
        return !SPEC.isLoaded() || BLACKLIGHT.get();
    }

    /** Whether entities glow under blacklight (2.11.1). */
    public static boolean blacklightEntities() {
        return !SPEC.isLoaded() || BLACKLIGHT_ENTITIES.get();
    }

    public static float blacklightStrength() {
        return SPEC.isLoaded() ? BLACKLIGHT_STRENGTH.get().floatValue() : 1f;
    }

    /** Whether the bloom pass runs. Off until the config is available; {@code -Dcolorfullighting.bloom=true|false} overrides the file. */
    public static boolean bloom() {
        if (BLOOM_PROPERTY != null) return Boolean.parseBoolean(BLOOM_PROPERTY);
        return SPEC.isLoaded() && BLOOM.get();
    }

    public static float bloomStrength() {
        return SPEC.isLoaded() ? BLOOM_STRENGTH.get().floatValue() : 1f;
    }

    public static boolean bloomSmoothing() {
        return !SPEC.isLoaded() || BLOOM_SMOOTHING.get();
    }

    /** How much daylight takes of the glow (2.14.10). */
    public static float bloomDaylightFade() {
        return SPEC.isLoaded() ? BLOOM_DAYLIGHT_FADE.get().floatValue() : 0.75f;
    }

    /** How strongly a screen's picture glows (2.14.10). */
    public static float bloomScreenStrength() {
        return SPEC.isLoaded() ? BLOOM_SCREEN_STRENGTH.get().floatValue() : 0.15f;
    }

    private static final java.util.List<String> DEFAULT_SCREEN_BLOCKS = java.util.List.of("waterframes");

    /** The blocks the bloom treats as screens (2.14.10); the same list object until the config changes. */
    public static java.util.List<? extends String> bloomScreenBlocks() {
        return SPEC.isLoaded() ? BLOOM_SCREEN_BLOCKS.get() : DEFAULT_SCREEN_BLOCKS;
    }

    public static float bloomThreshold() {
        return SPEC.isLoaded() ? BLOOM_THRESHOLD.get().floatValue() : 0.5f;
    }

    /** Safe before the config file is loaded; the particle ramps stay vanilla's until the config is available. */
    public static boolean particleLightRamps() {
        return SPEC.isLoaded() && PARTICLE_LIGHT_RAMPS.get();
    }

    /**
     * Whether Distant Horizons' LODs get colored light (only asked with Distant Horizons installed): on unless the config
     * says {@code OFF}. Safe before the config file is loaded; off until the config is available.
     */
    public static boolean dhLodColor() {
        return SPEC.isLoaded() && DH_LOD_COLOR_MODE.get() != DhLodColorMode.OFF;
    }

    /** Safe before the config file is loaded; on (the default) until the config is available. */
    public static boolean dhLodsStartAtVanillaFade() {
        return !SPEC.isLoaded() || DH_LODS_START_AT_VANILLA_FADE.get();
    }

    /** Safe before the config file is loaded; on (the default) until the config is available. */
    public static boolean dhTranslucentLodsKeepDhFade() {
        return !SPEC.isLoaded() || DH_TRANSLUCENT_LODS_KEEP_DH_FADE.get();
    }

    /** Safe before the config file is loaded; on (the default) until the config is available. */
    public static boolean dhLodsHiddenInFluids() {
        return !SPEC.isLoaded() || DH_LODS_HIDDEN_IN_FLUIDS.get();
    }

    /** Safe before the config file is loaded; on (the default) until the config is available. */
    public static boolean xaeroMinimapColors() {
        return !SPEC.isLoaded() || XAERO_MINIMAP_COLORS.get();
    }

    /** Safe before the config file is loaded; on (the default) until the config is available. */
    public static boolean xaeroWorldMapColors() {
        return !SPEC.isLoaded() || XAERO_WORLD_MAP_COLORS.get();
    }

    /** Safe before the config file is loaded; on (the default) until the config is available. */
    public static boolean smoothLightStaysBehindBlockers() {
        return !SPEC.isLoaded() || SMOOTH_LIGHT_STAYS_BEHIND_BLOCKERS.get();
    }

    private static final String AO_STYLE_PROPERTY = System.getProperty("colorfullighting.aoStyle");

    /**
     * The split of a quad's triangles under smooth lighting (2.14.12): EVEN leaves Embeddium's choice by brightness, VANILLA
     * keeps every quad's vertices in the model's order, the game's fixed diagonal. Chunk-build threads; safe before the
     * config file is loaded (EVEN).
     */
    public static AoStyle aoStyle() {
        if (AO_STYLE_PROPERTY != null) return "vanilla".equalsIgnoreCase(AO_STYLE_PROPERTY) ? AoStyle.VANILLA : AoStyle.EVEN;
        return !SPEC.isLoaded() ? AoStyle.EVEN : AO_STYLE.get();
    }

    /** Safe before the config file is loaded (e.g. during early startup), where {@code get()} would throw. */
    public static LightUpdateSpeed lightUpdateSpeed() {
        if (!SPEC.isLoaded()) return LightUpdateSpeed.FAST;
        return LIGHT_UPDATE_SPEED.get();
    }

    /** Cached result of the raw-file read below; the value can't change while the game runs. */
    private static Boolean forceTextureModeFromFile;

    /**
     * Safe before the config file is loaded: GlCompatMixin reads this during flywheel's GL probing,
     * which runs before Forge loads client configs — in that window the setting is read straight
     * from the config file on disk (written by the '/cl flywheel' command last session). The JVM
     * property is an additional override that can never lose a timing race.
     */
    public static boolean flywheelForceTextureMode() {
        if (Boolean.getBoolean("colorfullighting.flywheelForceTextureMode")) return true;
        if (SPEC.isLoaded()) return FLYWHEEL_FORCE_TEXTURE_MODE.get();
        return forceTextureModeFromFile();
    }

    private static boolean forceTextureModeFromFile() {
        if (forceTextureModeFromFile != null) return forceTextureModeFromFile;
        boolean result = false;
        try {
            java.nio.file.Path path = net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get()
                    .resolve("colorful_lighting-client.toml");
            if (java.nio.file.Files.exists(path)) {
                for (String line : java.nio.file.Files.readAllLines(path)) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("flywheelForceTextureMode")) {
                        result = trimmed.replace(" ", "").endsWith("=true");
                        break;
                    }
                }
            }
        } catch (Exception e) {
            // unreadable config: fall through to the safe default
        }
        forceTextureModeFromFile = result;
        return result;
    }

    public static void save() {
        SPEC.save();
    }
}
