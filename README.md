# Colorful Lighting: Sodium/Embeddium Edition

A client-side mod for Forge 1.20.1 that gives block light a colour: torches glow warm, soul fire blue, a beacon in its effect's colour, and stained glass tints the light that passes through it. The colours come from JSON files in resource packs (or a mod's own assets); a light source nobody configured glows in a colour sampled from its own texture. Nothing is needed on the server, so it works on any server.

It is a fork of erykczy's [Colorful Lighting](https://github.com/erykczy/colorful-lighting), kept for large modpacks: vanilla and Embeddium rendering, Oculus shader packs, Flywheel and Create, Valkyrien Skies ships, Distant Horizons, Xaero's maps and a dynamic light API other mods draw their lights through. Report a mod that breaks with it on [GitHub Issues](https://github.com/Camawama/colorful-lighting-sodium/issues).

## Install

Put the jar in `mods`. Needs Minecraft 1.20.1 and Forge 47+. Optional: [Embeddium](https://github.com/FiniteReality/embeddium) (recommended: the terrain shaders draw dynamic lights with no mesh rebuilt), Oculus (shader packs), [Lively Lighting](https://github.com/Camawama/LivelyLighting) (dynamic lights in colour, `entities.json` and `items.json`). The client config is `config/colorful_lighting-client.toml`.

## How it works

The mod stores a colour beside vanilla's light levels. A placed light source is looked up in the configured emitters and its colour spreads block by block, dimming with distance, as vanilla's light does; a semi-transparent block in the way is looked up in the filters, which tint the light or block part of it. The propagation runs on a background thread, so chunks render first and their colours fill in after (`lightUpdateSpeed`). Colours are interpolated between blocks for a smooth look.

## Features

### Coloured block light
- Blocks emit their configured colour (`emitters.json`), per block state and per NBT (a beacon by its effect, a furnace by its contents). A light source with no entry glows in a colour sampled from its texture (`autoEmitterColors`); liquids are sampled from their fluid's texture per state.
- Filters (`filters.json`) tint or block the light through glass, doors and water; `multiply` filters deepen with every block crossed, `depth` filters (2.14.8, the default for water) let the light keep its colour and take the medium's as it fades, and `biome_water` takes the biome's water colour, so swamp water filters light differently from ocean water. Absorbers (`absorbers.json`) eat light round them (an end portal).
- Smooth lighting keeps a colour, and since 2.14.8 the sky light, behind the block that stops it (`smoothLightStaysBehindBlockers`): no bright patch beside a shut door's dark side, no daylight on the inside corners of a room walled with vertical slabs.
- Models drawn without ambient occlusion (doors, ladders, vines, rails, panes, iron bars, torches, crossed plants such as tall grass and sunflowers) are lit at each vertex from the light round that point, half a block in front of the face, colour and sky alike, so a door's halves, two ladders or a row of panes show no seam of light where they meet (2.14.12; `-Dcolorfullighting.flatLightField=false` gives back one light per quad). Crossed planes on models with ambient occlusion get the same (2.14.11; `-Dcolorfullighting.plantLightField=false`).
- The shadow ambient occlusion draws on the ground round a block is split as Embeddium splits it (even on all four corners); client option `aoStyle = VANILLA` gives the game's own fixed diagonal and its slanted shadow (2.14.12; `-Dcolorfullighting.aoStyle`).
- Explosions, `/fill` and anything that changes many blocks relight in place; `/cl purge` (all, or `chunk` for the 3x3 chunks round you) is the manual reset.
- Framed Blocks: a framed block lights and filters as the block in it (its camo); a frame with stained glass tints, one with glass passes light, and a broken or placed frame relights at once. A double block (double slab, panel, corner) filters each face by the camo that face shows: red glass over blue glass passes nothing, as two blocks of glass; where a face shows both halves each camo filters half the light. Nothing changes without Framed Blocks.

### Blacklight
A light whose colour is `"uv"` is a blacklight: a dim violet light that makes saturated blocks, mobs, players, items and particles round it glow in their own colour. Switch: `blacklight` (`/cl blacklight on|off`), `blacklightEntities` for the entities' part, `blacklightStrength`. Entities that glow whatever their colour (a scorpion) are another mod's list (`compat.vanilla.EntityFluorescence.setProvider`; Lively Lighting reads `config/livelylighting/uv_definitions`). Not under an Oculus shader pack.

### Bloom
Light sources glow softly past their edges in the colour of their light: blocks, lamps on ships, lamps behind glass, light items in the hand, in frames and on the ground, and what glows under blacklight. Off by default: `bloom` (`/cl bloom on|off`; `/cl bloom` alone shows the pass's cost), `bloomStrength`, `bloomThreshold`, `bloomSmoothing`. An item glows in the hand only if its block gives light when placed (a redstone lamp stays dark). A screen (WaterFrames' frames, TVs and projectors; `bloomScreenBlocks`) glows faintly over its whole picture while it gives light (`bloomScreenStrength`). The glow fades in daylight as an eye used to the day sees it (`bloomDaylightFade`: by the sky light at the camera and the sun's height; caves and the night keep all of it). Not under a shader pack.

### Dynamic lights (API)
A mod registers a `DynamicLightProvider` and its lights (points and spot cones with colour, reach and falloff) are drawn in colour everywhere Colorful Lighting lights, mirrored onto ships, and, with Embeddium and no shader pack, in the terrain shaders with no mesh rebuilt. Where a light may go is propagated through the blocks round the camera as a placed lamp's light is: round corners, through open doors, never through a wall, tinted by stained glass. A spot light's beam goes round blocks as a lamp's light does and casts no hard shadows (2.14.14), a light never reaches past a solid floor whatever its reach, and slabs and stairs stop dynamic light as a full block does (2.14.12; `-Dcolorfullighting.slabFloors=false`). Lights can absorb instead of giving (`DynamicLightSink.ABSORB`), light ships' blocks alone (`SHIPS_ONLY`: a world lamp lighting a ship beside it), or sit on a moving structure (`DynamicLightSink.structure`, off by default: `-Dcolorfullighting.shipGrid=true`); a light whose colour changes every frame asks for it at eight bits a channel instead of four (`FINE_COLOR`, 2.14.13: Lively Lighting's rainbow lights; `-Dcolorfullighting.fineColors=false`). Blocks that absorb light take it from dynamic lights too. Lively Lighting's client module uses all of this; LambDynamicLights, Sodium Dynamic Lights, Torcy and AtomicStryker's lights work as plain white or configured lights.

### Mod compatibility
| Mod | What works |
| --- | --- |
| Embeddium, Emberbium (2.14.1) | Full support; recommended, no longer required. Emberbium's chunk fade-in keeps the colours. |
| Oculus shader packs | The Complementary family (Euphoria Patches included) and BSL v8 to v10 (and forks such as Insanity) are patched as the pack loads: pick the pack and it works. Other packs: `/cl patchshader` makes a `<Pack> + ColorfulLighting` copy of every recognised pack (`autoPatchShaderpacks` does it at every start). An unpatched pack gets correct light levels without the colours. |
| Flywheel 1.0.0-beta-214 to 1.0.8, Create 6.0.x | Contraptions and Ponder scenes in colour; older GPUs (GL 4.3 and below, GL 4.1 Macs) take a buffer-texture path instead of crashing. Vanillin's double chests lit as vanilla lights them. |
| Expanded Storage | Its double chests (two wide, high or deep) are lit as the single ones (2.14.8; they were drawn black). |
| Valkyrien Skies | A ship's lamps light it as it moves and turns, world lamps light a ship beside them, stained glass on a ship tints, a scaled ship's lamps scale with it, dynamic lights move between ships and the world. |
| Distant Horizons 3.x | LODs take the colour of the chunks you have visited (`dhLodColorMode`, `/cl dh on|off|auto`; about 56 MB of VRAM); none drawn while the camera is in a fluid (`dhLodsHiddenInFluids`); they start where DH fades the terrain (`dhLodsStartAtVanillaFade`, `dhTranslucentLodsKeepDhFade`). |
| Xaero's Minimap and World Map | Lit areas show their light's colour at night (`xaeroMinimapColors`, `xaeroWorldMapColors`); the World Map keeps the colours beside its region files (`.clcolors`). |
| Starlight, True Darkness, Wakes: Reforged, Immersive Portals | Work as they are; a portal shows a dimension's colours before you have been there. |
| Epic Fight, HBM's Nuclear Tech Modernized, Flerovium, AsyncParticles, Flopper, Amendments | Their models, particles, items and fluids take the coloured light instead of drawing dark. |
| Cracker's Wither Storm Mod | Not compatible: the game crashes when the Wither Storm spawns; its source is closed, so no fix is planned. |

## Resource packs

Every colour is JSON under `assets/<namespace>/light/`: `emitters.json` (what blocks emit, per state and NBT, `"auto"` to sample the texture, `"uv"` for a blacklight), `filters.json` (tint and absorption through blocks, `multiply` and `depth` modes, `biome_water`), `absorbers.json`, `entities.json` and `items.json` (with a dynamic light mod), `moon_phases.json` (light vibrancy per phase). A colour is `"vanilla"`, `"#RRGGBB"`, a dye name, `"uv"` or `[r, g, b]`, with `;N` for the level (emitters) or the absorption (filters). The full syntax, the NBT `variants` rules and what NBT a client can see are in **[docs/RESOURCE_PACKS.md](docs/RESOURCE_PACKS.md)**.

## Configuration

`config/colorful_lighting-client.toml`:

| Option | Default | What it does |
| --- | --- | --- |
| `enabled` | `true` | Master switch (`/cl on|off`). |
| `autoEmitterColors` | `true` | Sample a colour from the texture of a light source with no configured colour; off gives them white light. |
| `autoPatchShaderpacks` | `false` | Patch the `shaderpacks` folder at every start (as `/cl patchshader`; needs Oculus). |
| `blacklight` · `blacklightEntities` · `blacklightStrength` | `true` · `true` · `1.0` | The glow under blacklight, whether entities glow too, how strongly (0 to 4). |
| `bloom` · `bloomStrength` · `bloomThreshold` · `bloomSmoothing` | `false` · `1.0` · `0.3` · `true` | Bloom, its strength (0 to 4), how bright a pixel must be to bloom (0 to 0.95), evening it out over a few frames. |
| `bloomDaylightFade` · `bloomScreenStrength` · `bloomScreenBlocks` | `0.75` · `0.15` · `["waterframes"]` | How much the bloom fades in daylight (0 never, 1 gone at noon in the open); how strongly a screen's picture glows; which blocks are screens (block ids or mod ids). |
| `dhLodColorMode` | `AUTO` | Coloured LODs with Distant Horizons (`AUTO`: on whenever it is installed). |
| `dhLodsHiddenInFluids` · `dhLodsStartAtVanillaFade` · `dhTranslucentLodsKeepDhFade` | `true` | No LOD while the camera is in a fluid; LODs start where DH fades the terrain; translucent LODs keep DH's dithered start. |
| `flywheelForceTextureMode` | `false` | Testing only: Flywheel takes the older GPUs' path (restart and `/flywheel backend instancing`). |
| `lightUpdateSpeed` | `FASTEST` | How fast colours fill in after chunks load: `FASTEST`, `FAST` (~80%), `BALANCED` (~50%), `GENTLE` (~25%). Slower spreads the mesh rebuilds out (a Nether portal is the worst case). Change it with the game closed, in quotes (`"GENTLE"`); the log line `Colored light engine reset (lightUpdateSpeed=...)` says what is in force. |
| `particleLightRamps` | `true` | Particles that brighten with age (portal, enchanting, flames) do so on the coloured light. |
| `smoothLightStaysBehindBlockers` | `true` | Smooth lighting counts a neighbour's colour only as far as it could reach the face. |
| `xaeroMinimapColors` · `xaeroWorldMapColors` | `true` | Light colours on Xaero's Minimap and World Map. |

JVM switches for tests and A/B runs (`-Dcolorfullighting.<name>`): `entityFluorescence=false`, `shipGrid=true`, `shipGridWorld=true`, `dhBindEachBuffer=true`, `dhAttribBinding=false` (the last two as `-Dcolorful_lighting.`); the rest are named in the changelog entry that added them.

## Commands

All client-side, under `/cl`:

| Command | What it does |
| --- | --- |
| `/cl on` · `/cl off` | Coloured lighting on or off. |
| `/cl purge` · `/cl purge chunk` | Recalculate all coloured light, or the 3x3 chunks round you. |
| `/cl blacklight on\|off` | The glow under blacklight (alone: whether it is on). |
| `/cl bloom on\|off` · `/cl bloom` | Bloom on or off; alone, what the pass costs. |
| `/cl dh on\|off\|auto` · `/cl dh debug` | Coloured LODs with Distant Horizons; a debug view of them. |
| `/cl patchshader` | Patched copies of the shader packs in `shaderpacks` (Oculus). |
| `/cl debug autocolor <namespace>` | The light colour of every light-emitting block state of a mod, in the log. |
| `/cl debug queue` | The light engine's queue and thread state (run it while the light is wrong, before a purge). |
| `/cl debug flywheel report\|texture\|ssbo\|auto` | Flywheel's light path: a report, or a forced mode. |

## API

`net.camacraft.colorfullighting.api`, optional and client-side; most mods need none of it (packed light passed through untouched just works, and colours are JSON). `CLPackedLight` (safe int math on packed light values; dependency-free, copy it if you like), `ColorfulLightingApi.getLightView` (sample coloured light at a position, from any thread), colour providers (colours JSON can't express), `registerBlockLightColorOverride(block, provider)` (recolour chosen places of a configured block, `-1` keeps the configured colour), custom `Level` and renderer hooks (portal mirrors, ship worlds), `DynamicLightProvider` (see Dynamic lights). The packed light format, setup and stability guarantees: **[docs/API.md](docs/API.md)**.

## Building

`./gradlew build` (Java 17, Forge 1.20.1); the jar lands in `build/libs`. Flywheel, Create, Registrate and Ponder come from their Maven repositories for the compat code (versions in `gradle.properties`); nothing of them is bundled. The changelog is `docs/CHANGELOG.md`; the performance notes `docs/PERFORMANCE_CHANGES.md`; the plan for other loaders and versions `docs/PORTING_PLAN.md`.

## Roadmap

Sodium itself beside Embeddium; Fabric, Forge and NeoForge from 1.20.1 up (no backport below 1.20.1); dedicated shader patches for more packs (Sildur's Vibrant). No dates are promised.

## Licence

MIT, as the original: Copyright (c) 2025 erykczy (original Colorful Lighting), Copyright (c) 2025 Camawama and the Colorful Lighting: Sodium/Embeddium Edition contributors (`LICENSE.txt`).
