# Resource packs: colouring the light

How a resource pack (or a mod's own assets) tells Colorful Lighting what colour a block, entity or item gives, how a block tints or blocks the light through it, and how bright the moon phases are. The files go in `assets/<namespace>/light/` of the pack. The README has the short version; this is the full reference.

In your resource pack's namespace folder (where folders like `textures` and `models` are located), create a `light` folder. There you can create the JSON files described below.

**Color values:** every file uses the same syntax for colors:

| Syntax | Example | Meaning |
| --- | --- | --- |
| `"vanilla"` | `"vanilla"` | Same color used in vanilla lighting |
| Hex string | `"#00FF00"` | RGB in hex |
| Dye name | `"red"` | Any Minecraft dye name |
| Blacklight | `"uv"` | Ultraviolet (also `"blacklight"`, `"ultraviolet"`): a dim violet light that makes saturated blocks glow. Emitters only. |
| RGB array | `[0, 255, 255]` | RGB as numbers 0-255 |
| `;N` suffix | `"purple;5"` | Optional level after `;` as a hex digit `0`-`F` (15). For **emitters/items** it overrides the emitted light level; for **filters/absorbers** it sets how much light is blocked (0 = full pass, 15 = fully blocked). |

> The JSON snippets below use `//` comments for explanation. Remove them in a real file.

<details>
<summary><b>emitters.json</b>: what light colors blocks emit</summary>

## Simple Format

```
{
    "minecraft:torch": "vanilla",           // same color as vanilla lighting
    "minecraft:glowstone": "#00FF00",       // color in hex
    "minecraft:red_candle": "red",          // Minecraft dye name
    "minecraft:redstone_lamp": [0, 255, 255], // RGB array
    "minecraft:soul_torch": "purple;5",     // ";5" overrides the emitted light level
    "betterendforge:aurora_crystal": "auto" // color sampled from the block's texture
}
```

`"auto"` samples the emission color from the block's own texture (bright pixels dominate, so a
lamp glows in the color of its glowing part) and applies the block's color provider tint at the
block's actual position — made for blocks whose color changes with position or randomness, like
Better End's aurora crystals. Light sources with no entry at all get the same treatment
automatically unless you turn off `autoEmitterColors` in the client config.

Liquids are sampled from their fluid's still texture under the fluid type's tint rather than
from their (empty) block model, per block state: a liquid whose look follows its state (a burning
liquid, Flow Fun!'s Liquid Redstone by its power) glows in the color of that state.
`/cl debug autocolor <namespace>` lists the light color of every light-emitting block state of a
mod in the log.

## Blacklight

```
{
    "mymod:blacklight_lamp": "uv",      // a blacklight of the block's own light level
    "minecraft:purple_stained_glass": "uv;12" // ";12" makes a block that emits nothing a blacklight of level 12
}
```

A block whose color is `"uv"` (or `"blacklight"`, `"ultraviolet"`) is a blacklight. What you see of the light itself
is a dim violet. What it does is make the blocks around it glow in their own color: the more saturated a block's texture,
the stronger. Lime, orange, yellow, cyan and magenta light up; white, gray, stone and wood barely change. The glow falls
off with distance like any light and is stopped by walls like any light, tinted glass included. `"uv"` can be a block's
color or the color of single block states. No block is a blacklight unless a resource pack says so.

Blacklight is drawn on blocks, on Embeddium's terrain shaders, and on entities (mobs, players, armor, items in the
hand, on the ground and in frames, block entities such as banners and beds, particles by their tint) through the game's
own entity shaders: a lime sheep glows as lime concrete does. What Flywheel draws (Create's contraptions) glows too. The
client config's `blacklightEntities` switches the entities' part. Distant Horizons' LODs and what other mods draw with
shaders of their own stay as they are, and it all stands down under an Oculus shader pack (the violet light stays). `/cl blacklight on|off` (the client config's `blacklight`) switches the glow; `blacklightStrength`
scales it. With bloom on, what glows under a blacklight blooms too.

Some things glow under ultraviolet whatever their colours (a scorpion, bone, a jellyfish). Which entities do, and in
what colour, is another mod's to say (`compat.vanilla.EntityFluorescence.setProvider`, since 2.14.0); Lively Lighting
0.10.0 reads the list from `config/livelylighting/uv_definitions`. The glow goes by the texture an entity's body is
drawn with, where the blacklight on entities is drawn.

## Block State Format

You can define different colors for different block states.

```
{
    "minecraft:furnace": {
        "default": "orange",
        "states": {
            "lit=true": "red",
            "lit=false": "#000000"
        }
    }
}
```

When several `states` entries match, the one constraining the most properties wins
(`lit=true,signal=true` beats `lit=true`).

</details>

<details>
<summary><b>NBT rules (variants)</b>: colors from block-entity, entity or item NBT (works in every file)</summary>

Use a `variants` array to pick a color from a block entity's NBT, a block state, or both. The
**first** variant whose conditions all hold wins, so order them most-specific first. `default` is
used when nothing matches.

```
{
    "minecraft:beacon": {
        "default": "white",
        "variants": [
            { "nbt": "{Primary:1}", "color": "#00ffff;15" },
            { "nbt": "{Primary:5}", "color": "#ff4400;15" }
        ]
    },
    "minecraft:furnace": {
        "default": "#ff4400;1",
        "variants": [
            { "state": "lit=true", "nbt": "{Items:[{id:\"minecraft:diamond\"}]}", "color": "cyan;15" },
            { "state": "lit=true", "color": "orange;7" }
        ]
    }
}
```

On 1.20.1 a beacon stores its effect as an int id in `Primary`/`Secondary` (`-1` when unset):
speed `1`, haste `3`, strength `5`, jump boost `8`, regeneration `10`, resistance `11`. So the beacon
above glows cyan on speed and orange on strength.

*   `nbt` is an **SNBT string**, the same syntax as `/data` and `/give`. Types matter:
    `{powered:1b}` (byte) does not match `{powered:1}` (int).
*   Matching is a **subset** test, like vanilla's `/execute if block`: the rule's tags must be
    contained in the target's NBT. For lists, a rule matches if *any* element matches, so
    `{Items:[{id:"minecraft:diamond"}]}` means "contains a diamond anywhere".
*   `variants` works in `emitters.json`, `filters.json`, `absorbers.json`, `entities.json` and
    `items.json`. In `entities.json` and `items.json` there is no block state, so use `nbt` alone.
*   A variant with no `state` and no `nbt` is an error; use `default` for the unconditional value.

> **Only NBT the client actually has can be matched.** This mod is client-side, so a rule can only
> see what the server bothered to send. If a rule never seems to match, that is almost always why.

Minecraft sends a block entity's NBT to the client in two situations: when its chunk is sent, and
when the block entity explicitly broadcasts an update. Only these vanilla block entities do the
latter, so **only these update their light the instant their NBT changes**:

`campfire` · `sign` · `spawner` · `conduit` · `command_block` · `structure_block`

Everything else only picks up NBT changes when its chunk is next sent to the client: on rejoin, or
when you move out of and back into render distance. Most modded block entities *do* broadcast,
because they need to render their own contents.

Two cases worth calling out:

*   **Chests, barrels, hoppers and other containers never send their `Items` to the client at all.**
    A rule on container contents will never fire, not even after a chunk reload.
*   **Beacons never broadcast their effect**: vanilla just marks the chunk unsaved. Colorful Lighting
    works around this for the beacon *you* set: the effect is applied to your client's beacon as the
    change is sent. A beacon changed by another player or by `/data` still updates only when its chunk
    reloads.

Block entities named by an NBT rule are re-read once per tick, and light is re-propagated only when
the resolved color or brightness actually changes. (A lit furnace rewrites `CookTime` every tick, and
that must not cause a relight.) Blocks with no NBT rules are never read at all, so this costs nothing
unless you use it.

</details>

<details>
<summary><b>filters.json</b>: how light is tinted or blocked passing through blocks</summary>

This file defines how light is colored when passing through blocks (like stained glass). The `;N`
suffix here specifies light **absorption** (0 = all light passes, 15 = all light blocked).

## Simple Format

```
{
    "minecraft:red_stained_glass": "#00FF00", // color in hex
    "minecraft:green_stained_glass": "red",   // dye name
    "minecraft:glass": [0, 255, 255],         // RGB array
    "minecraft:oak_door": "white;5"           // absorption after ";" (0=full pass, 15=blocked)
}
```

## Block State Format

Similar to emitters, filters can also depend on block states.

```
{
    "minecraft:stained_glass_pane": {
        "default": "white",
        "states": {
            "waterlogged=true": "blue"
        }
    },
    "minecraft:oak_door": {
        "default": "white;15",
        "states": {
            "open=true": "white;0",
            "open=false": "white;15"
        }
    }
}
```

## Multiply Mode and Biome Water

The full string syntax is `"<color>;<absorption>;<mode>;<strength>"`, where the last two parts are
optional:

```
{
    "minecraft:water": "biome_water;1;depth;0.75",    // the default water filter
    "minecraft:slime_block": "#36ff4d;7;multiply"     // a multiply filter with a fixed color
}
```

*   **mode** — `clamp` (default) caps each color channel at the filter color, so one block of
    stained glass tints light fully and further blocks add nothing. `multiply` tints the light a
    little on **every block crossed** instead: light through one block of water barely shifts,
    light through ten blocks comes out deeply colored. In the engine's four bits a channel each
    block also rounds a level off the tinted channels, so a lamp's light is gone in a few blocks of
    a strong multiply filter. `depth` (2.14.8) tints by how dim the light has become instead: at full
    brightness nothing is taken, and as the light fades each channel's ceiling moves from the light's
    level toward the filter's color, reaching `strength` of the way there when the light is gone;
    the brightness itself is never cut (the absorption dims, the tint only moves the hue). A lit pool
    keeps its lamps' colors and vanilla's brightness, deep water goes blue, and the same level gives the
    same tint however many blocks were crossed. The default for water.
*   **`biome_water`** as the color resolves the filter color from the **biome's water color at
    that block**, so murky swamp water and clear ocean water filter light differently.
*   **strength** — `0`-`1`, softens the color toward white (`0.5` = half strength). Handy to keep
    `multiply` filters subtle. For a `depth` filter, how much of the color the light
    takes by the time it has faded (`0.75` = three quarters of the way to the water's color).

</details>

<details>
<summary><b>absorbers.json</b>: blocks that eat light around them</summary>

This file defines which blocks will completely eat (absorb) light around them. You can define the
color of light it absorbs (or white for all light) as well as how much light it absorbs.

```
{
    "minecraft:end_portal": "#FFFFFF;15",
    "minecraft:end_gateway": "#FFFFFF;15"
}
```

</details>

<details>
<summary><b>entities.json</b>: what light color entities emit (requires Lively Lighting)</summary>

Define what light color entities emit (**requires** [Lively Lighting](https://github.com/Camawama/LivelyLighting)).

```
{
    "minecraft:creeper": "#00FF00", // color in hex
    "minecraft:blaze": "orange"     // dye name
}
```

Entity NBT works here too. A charged creeper, for example:

```
{
    "minecraft:creeper": {
        "default": "#00FF00",
        "variants": [
            { "nbt": "{powered:1b}", "color": "#00FFFF" }
        ]
    }
}
```

</details>

<details>
<summary><b>items.json</b>: what light color held items emit (requires a dynamic light mod)</summary>

Define what light color held items emit (**requires** a dynamic light mod such as
[Lively Lighting](https://github.com/Camawama/LivelyLighting)).

```
{
    "minecraft:torch": "#00FF00",       // color in hex
    "minecraft:lava_bucket": "orange",  // dye name
    "minecraft:glowstone": "yellow;2"   // held glowstone glows at 2 even though the block stays 15
}
```

Without an explicit level, a held block glows at its block's light level (glowstone item = 15) and
other items glow at a mid-range level. The `;level` override takes precedence for both.

Item NBT is matched against the stack's tag, the same one `/give` takes:

```
{
    "minecraft:potion": {
        "default": "#ff00ff",
        "variants": [
            { "nbt": "{Potion:\"minecraft:strong_healing\"}", "color": "#ff0000;10" }
        ]
    }
}
```

> Note: with Lively Lighting the light level is chosen by Lively Lighting itself; the `;level`
> override applies to the client-side dynamic light mods (SodiumDynamicLights, Torcy,
> AtomicStryker's Dynamic Lights).

</details>

<details>
<summary><b>moon_phases.json</b>: light intensity per moon phase</summary>

Define a separate light intensity/vibrancy value for each moon phase.

```
{
  "0": 0.45,
  "1": 0.60,
  "2": 0.75,
  "3": 0.90,
  "4": 1.0,
  "5": 0.90,
  "6": 0.75,
  "7": 0.45
}
```

</details>

## `lightUpdateSpeed` (client config): details and tuning

Colored light is not sent by the server; it is recalculated on your machine, on a background thread,
*after* a chunk has already loaded and rendered. Every chunk the propagator finishes makes the
renderer rebuild and re-upload that chunk's mesh. Finishing chunks faster fills the light in sooner
but concentrates those uploads, which is what can stutter when you walk into an area full of light
sources (a Nether portal is the worst case: changing dimension discards all colored light, and lava
means nearly every chunk is packed with emitters).

| Value | Pauses for | Roughly | Effect |
| --- | --- | --- | --- |
| `FASTEST` | nothing | 100% speed | Default. Fills in as fast as the CPU allows. |
| `FAST` | 1/4 of the time it worked | ~80% speed | Slight throttle. |
| `BALANCED` | as long as it worked | ~50% speed | Spreads mesh rebuilds out. |
| `GENTLE` | 3x as long as it worked | ~25% speed | Lightest touch; noticeably slower fill-in. |

The pause scales with the work actually done. A propagation pass cannot stop in the middle of a
chunk, and one Nether chunk costs far more than any fixed pause would offset, so a constant pause
throttles almost nothing. Pausing for a *multiple of the work* gives a predictable duty cycle.

The log line `Colored light drain: N chunks in M ms (X chunks/s, lightUpdateSpeed=...)` reports the
measured throughput each time the light finishes filling in, so you can see what a setting actually
does on your machine.

> **Change this with the game closed.** Forge validates the config on load and silently rewrites
> invalid values back to the default (the value needs quotes: `lightUpdateSpeed = "GENTLE"`), and
> editing the file while the game is running can race its config watcher. The log line
> `Colored light engine reset (lightUpdateSpeed=...)` reports the value actually in force; trust
> that over the file.
