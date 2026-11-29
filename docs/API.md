# Colorful Lighting API

For mod developers who want their mod to work with (or integrate into) Colorful Lighting.
Everything lives in `net.camacraft.colorfullighting.api`; nothing outside that package is API.
Current `ColorfulLightingApi.API_VERSION`: 1.

## Do you even need the API?

Usually not. Work through this list top to bottom and stop at the first tier that covers you:

1. **You do nothing.** If your rendering passes packed light values ("combined light", the int
   that goes into `uv2`) through untouched, you are already compatible. Colorful Lighting's
   shaders detect and decode its own values and fall back to vanilla behavior for everything
   else.
2. **Your blocks/entities should emit colored light.** Ship JSON in your assets; no code and no
   dependency: `assets/colorful_lighting/light/emitters.json`, `entities.json`, `items.json`,
   `filters.json`. Unconfigured light sources also get an automatic color sampled from their
   texture, so even this is often unnecessary.
3. **Your code does math on packed light values.** Use `CLPackedLight` (see the three rules
   below). This is the tier most rendering mods land in.
4. **You render things yourself and want colored light.** Use `ColorfulLightingApi.getLightView`.
5. **Your light colors are dynamic** (position/state/time dependent). Register a
   `CLBlockLightColorProvider` / `CLEntityLightColorProvider`.
6. **You have a custom Level or renderer** (portal mirrors, ship worlds). Implement
   `CLSupportingLevel`, plus `CLClientLevel` for a custom renderer, plus `CLWrapperAttachments`
   for wrapper levels.

## Depending on the mod

Colorful Lighting is a client mod; make your dependency optional and client-side.

Colorful Lighting is not published to any public Maven repository, and it has no CurseMaven or
Modrinth Maven coordinates. You compile against a jar built from its source
(https://github.com/Camawama/colorful-lighting-sodium). `./gradlew build` there writes three jars
to `build/libs/`:

| Jar | What it is |
|---|---|
| `colorful_lighting-1.20.1-<version>.jar` | the mod, reobfuscated like any Forge release jar (MixinExtras not inside) |
| `colorful_lighting-1.20.1-<version>-all.jar` | the same plus the bundled MixinExtras: the jar players install |
| `colorful_lighting-1.20.1-<version>-api.jar` | only the `api` package, classes and sources, compiled in Mojang's official names |

**Option 1: a jar in your project.** Copy the jar into your project's `libs/` folder:

```gradle
repositories {
    flatDir { dirs 'libs' }
}
dependencies {
    // the full mod: libs/colorful_lighting-1.20.1-2.14.0.jar (the group part is ignored by flatDir)
    compileOnly fg.deobf("local:colorful_lighting-1.20.1:2.14.0")

    // or only the API, for compiling: libs/colorful_lighting-1.20.1-2.14.0-api.jar
    // (already in official names, so no fg.deobf)
    // compileOnly files('libs/colorful_lighting-1.20.1-2.14.0-api.jar')
}
```

- **The `-api` jar is for compiling only.** Its classes call into the rest of the mod, so the
  full mod must be installed at runtime.
- **Implementing `CLWrapperAttachments` needs the full jar.** Its default methods return internal
  types that the `-api` jar does not contain, so compile against the full jar if you implement it.
- **Running Colorful Lighting in your dev client.** Add the full jar with
  `runtimeOnly fg.deobf(...)`. Also add MixinExtras, which the plain jar does not bundle (Colorful
  Lighting uses `io.github.llamalad7:mixinextras-forge:0.4.1`).

**Option 2: your local Maven repository.** In Colorful Lighting's folder:

- `./gradlew publishToMavenLocal` publishes the mod jar and the `-api` jar to `~/.m2`.
- `./gradlew publish` publishes them to `mcmodsrepo/` in that folder.

The coordinates are `net.camacraft.colorful_lighting:<project folder name>:<version>`, with the
`-api` jar under the classifier `api`. The artifact id is the name of the folder the project was
cloned into (`settings.gradle` sets no project name), e.g. `colorful-lighting-sodium-mc1.20.1`.

```gradle
repositories { mavenLocal() }
dependencies {
    compileOnly fg.deobf("net.camacraft.colorful_lighting:colorful-lighting-sodium-mc1.20.1:2.14.0")
}
```

At runtime, guard your integration behind `ModList.get().isLoaded("colorful_lighting")` and keep
all `net.camacraft.colorfullighting.*` imports inside classes that are only loaded when the mod is
present (the standard optional-dependency pattern).

In `mods.toml`:

```toml
[[dependencies.yourmod]]
modId = "colorful_lighting"
mandatory = false
ordering = "NONE"
side = "CLIENT"
```

## The packed light format (the contract)

Wherever vanilla passes `LightTexture.pack(block, sky)` values, Colorful Lighting may pass:

```
bits  0..7   red   (0..255)
bits  8..15  green (0..255)
bits 16..19  sky   (0..15, vanilla sky light)
bits 20..27  blue  (0..255)
bits 28..31  marker, always 0xF  ->  every colored value is a NEGATIVE int
```

Vanilla-format values still occur at any time (toggled off, unsupported level, full-bright
constants), so always handle both. `CLPackedLight.isColored(packed)` tells them apart.

### The three rules

Mods only ever break on this format in three ways:

1. **No signed comparisons.** `Math.max(light, x)` silently discards colored values (negative).
   Use `CLPackedLight.maxWithLightLevel(packed, rawLevel)` or `CLPackedLight.max(a, b)`.
2. **No decompose/rebuild round trips.** `pack(block(l), sky(l))` turns a colored value into
   garbage. Keep the original value; if a vanilla path rebuilt it, restore with
   `CLPackedLight.preferColored(original, rebuilt)`.
3. **No half-int arithmetic.** Averaging/interpolating `light & 0xFFFF` and `light >>> 16` as
   scalars produces striping. If your pipeline needs scalar math, feed it
   `CLPackedLight.toVanilla(packed)` (correct brightness, hue dropped).

`CLPackedLight` is pure int math with zero dependencies; copying the logic into your own mod
instead of depending on the API is explicitly fine.

## Sampling colored light (`CLLightView`)

```java
// cache per level, e.g. in your renderer; valid for the level's lifetime
CLLightView view = ColorfulLightingApi.getLightView(level); // null if the level can't carry CL

int packed = view.samplePackedLight(pos);   // ready for uv2/renderToBuffer, either format
int rgb    = view.sampleBlockLightColor(pos); // 0xRRGGBB hue only, -1 when inactive
```

`samplePackedLight` returns exactly what Colorful Lighting feeds terrain/entity rendering
(including emissive-block handling), and degrades to plain vanilla values when colored lighting
is off, so it is always safe to use unconditionally. Both are safe from render and worker
threads.

## Dynamic light colors (providers)

For hues that JSON cannot express. Explicit user/pack JSON always wins over providers; providers
win over the automatic texture-sampled color. Return `-1` to defer. Providers run on worker
threads and hot paths: be fast, thread-safe, allocation-light.

```java
ColorfulLightingApi.registerBlockLightColorProvider((level, pos, state) -> {
    if (state.getBlock() != MyBlocks.AURORA_CRYSTAL.get()) return -1;
    return auroraColorAt(pos); // 0xRRGGBB
});
```

Brightness is not part of the provider; it still comes from the state's vanilla
`getLightEmission`. If your color changes without a block update, call
`view.notifyBlockChanged(pos)` to schedule a relight.

Entity variant: `registerEntityLightColorProvider(entity -> ...)`, consulted when entities act
as dynamic light sources.

### Overriding a configured colour (since 2.14.4)

A provider is asked only for blocks without an `emitters.json` entry. To recolour some places of a
block that has one, register an override for that block: it is asked first, only for that block,
and its non-negative answer wins over the JSON; `-1` keeps the configured colour for that place.

```java
ColorfulLightingApi.registerBlockLightColorOverride(Blocks.NETHER_PORTAL, (level, pos, state) -> {
    int dye = myDyesAt(pos);          // thread-safe read: worker and meshing threads call this
    return dye < 0 ? -1 : LIGHT[dye]; // 0xRRGGBB, or -1 for the configured purple
});
```

The brightness stays the block's (its entry's, or the vanilla emission). The light propagation,
the emissive-block colour of the terrain and the bloom read the override at the block's place;
position-less lookups (a block item in the hand, blocks on ships and contraptions) keep the
configured colour. When an answer changes, call `view.notifyBlockChanged(pos)` on the client
thread for each position: the light is spread again and the bloom looks again. Blocks without an
override pay an empty-map check (an identity lookup once any override exists).

## Dynamic lights (since 2.8.0)

For lights that move or come and go: held torches, burning mobs, lamps on moving ships, flashlights. A mod gives its
lights to Colorful Lighting every client tick and, for the shader renderer, every frame; Colorful Lighting mixes them
into every light sample in colour (terrain, entities, block entities, particles, Flywheel), mirrors them onto Valkyrien
Skies ships and propagates them through the blocks the way a placed lamp's light goes, so they never shine through a
solid wall. Lively Lighting's client module is one such provider.

```java
// net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat (client side, once)
DynamicLightsCompat.registerExternalProvider((level, partialTick, sink) -> {
    // a torch held by the local player: an id that stays the same across ticks, a position, level 0-15, 0xRRGGBB (-1 white),
    // falloff 0 (vanilla's diamond) or 1 (round), reach in blocks
    sink.point(myLightKey, x, y, z, 14f, 0xFFB060, 1, 14f);
    // a cone: axis, outer and inner full angles in degrees, then the same colour and reach
    sink.spot(myBeamKey, x, y, z, dirX, dirY, dirZ, 40f, 20f, 14f, 0xFFFFFF, 48f);
});
```

Flags or'd into the colour (`DynamicLightSink`): `BLACKLIGHT` (2.11.0, an ultraviolet light: saturated colours round it
glow), `ABSORB` (2.12.0, a light that takes light away; its RGB says which channels), `SHIPS_ONLY` and `NOT_ON_SHIPS`
(2.13.0, drawn only on, or never on, Valkyrien Skies ships' blocks), `KEEPS_SKY` (2.13.0, an absorbing light that leaves
sky light alone). `point(..., blocksPerLevel)` (2.10.6) makes a light lose a level every so many blocks (a lamp on a
ship drawn at twice its size). Look the flags up by reflection when supporting older builds, as each field's javadoc
says.

A light on a moving structure whose blocks the level keeps elsewhere (a lamp on a Valkyrien Skies ship, whose blocks live
in the shipyard) can say so right after its `point` or `spot` (2.14.5):
`sink.structure(myLightKey, shipId, shipyardX, shipyardY, shipyardZ, worldToShipRows)`, with the light's place in the
structure's coordinates and the rotation from the world's axes to the structure's (nine floats, row by row, unit scale).
The light then has two slabs, the structure's blocks in the structure's own grid along its axes and the world's own blocks
in the world's grid, their shares multiplied, so the structure's walls stop it exactly however it is turned. Up to eight
structures a frame are drawn so. Off by default in 2.14.5 (`-Dcolorfullighting.shipGrid=true` turns it on): a call is
taken and ignored while it is off.

## Fluorescence (since 2.14.0)

Entities that glow under a blacklight whatever their own colours (a scorpion, bones, a jellyfish):
`net.camacraft.colorfullighting.compat.vanilla.EntityFluorescence.setProvider(entity -> float[] or null)`, eight numbers
per glowing entity: the glow's red, green, blue and strength, the part of the texture that glows by brightness (from,
to), and a hue with how far from it. `setTextures(Map<ResourceLocation, float[]>)` names textures that glow whoever
draws them. The glow goes by the texture an entity's body is drawn with, costs one lookup per listed entity while a
blacklight is about and nothing otherwise, and stands down under an Oculus shader pack. Lively Lighting 0.10.0 feeds it
from `config/livelylighting/uv_definitions`.

## Custom levels and renderers

- `CLSupportingLevel` (marker): opt a custom client-side `Level` into colored lighting; a light
  engine and per-level state are created for it. Levels without it are untouched.
- `CLClientLevel`: implement when your level is rendered by something other than the vanilla
  `LevelRenderer`; you receive section-dirty callbacks so your renderer can re-mesh.
- `CLWrapperAttachments`: for wrapper levels that delegate to a real level; forwards all
  per-level state to the wrapped level so that, for example, render code can read the correct data
  instead of crashing the game.

## Stability

- Stable: the packed format, `CLPackedLight`, `ColorfulLightingApi`, `CLLightView`, both
  provider interfaces, `CLSupportingLevel`, `CLClientLevel`. Additive growth only;
  `API_VERSION` bumps on anything incompatible.
- Stable: `CLWrapperAttachments` may change, but you don't have to do anything with the code of
  this, so it doesn't matter. All methods that may be added or removed come with delegate defaults,
  an implementation will never be necessary.
- Everything outside `net.camacraft.colorfullighting.api` is internal and changes without notice.
