package net.camacraft.colorfullighting.api.dynamic;

/**
 * Where a {@link DynamicLightProvider} puts its lights. Positions are world coordinates (a light on a Valkyrien Skies
 * ship at its place in the world; Colorful Lighting mirrors it into the shipyard itself). {@code ownerKey} names the same
 * light across ticks, so Colorful Lighting can tell a light that moved from a new one and rebuild only what changed.
 * {@code level} is 0 to 15 (fractional while fading; a point light's may go to 31 since 2.10.1: the light itself stays at
 * 15 for the blocks above and reaches that much farther), {@code rgb} is {@code 0xRRGGBB} or -1 for white, {@code range} the
 * reach in blocks, {@code falloff} 0 for a level lost per block of Manhattan distance (vanilla's diamond) or 1 per block
 * of straight distance (a round light).
 *
 * @since 2.8.0
 */
public interface DynamicLightSink {
    /**
     * Passed as {@code rgb}: a blacklight. Ultraviolet: little to see of it but a dim violet, and what it falls on glows by
     * how saturated its own colour is (whites a pale blue), where the terrain's fragments draw the dynamic lights. A build
     * before 2.11.0 has no such field: look it up by reflection and pass a violet instead when it is missing.
     *
     * @since 2.11.0
     */
    int BLACKLIGHT = 0x1000000;

    /**
     * Or'd into {@code rgb}: a light that absorbs light. Where it reaches, the block light and the sky light are taken down
     * by what an ordinary light of its level, shape and reach would have added; its red, green and blue say how much of each
     * channel ({@code ABSORB | 0xFFFFFF} takes everything, {@code ABSORB | 0x00FFFF} leaves red light alone). Drawn where
     * the dynamic lights are drawn by the shaders (terrain, entities, Flywheel); elsewhere it is no light at all. A build
     * before 2.12.0 has no such field: look it up by reflection and send no light when it is missing.
     *
     * @since 2.12.0
     */
    int ABSORB = 0x2000000;

    /**
     * Or'd into a point light's {@code rgb}: a light drawn only on the blocks of Valkyrien Skies ships. For a lamp that
     * stands in the world beside a ship: the world holds that lamp's light already, the ship's blocks, kept and lit far
     * away, hold none of it. Drawn by the terrain's shaders on ships' blocks, with the ship's own blocks in its way; baked
     * into the ship's meshes where the shaders don't draw the dynamic lights. A build before 2.13.0 has no such field:
     * look it up by reflection and send no such light when it is missing (it would light the world a second time).
     *
     * @since 2.13.0
     */
    int SHIPS_ONLY = 0x4000000;

    /**
     * Or'd into a point light's {@code rgb}: a light not drawn on ships' blocks. For what a block of a ship does in the
     * world when the ship's own light holds it already (an absorbing block of a ship: its ship is darkened by the light
     * stored there).
     *
     * @since 2.13.0
     */
    int NOT_ON_SHIPS = 0x8000000;

    /**
     * Or'd into the {@code rgb} of a point light that absorbs: the sky's light is left as it is, as the blocks of
     * {@code light/absorbers.json} leave it.
     *
     * @since 2.13.0
     */
    int KEEPS_SKY = 0x10000000;

    /**
     * Or'd into {@code rgb}: the colour is drawn at its full eight bits a channel where the terrain's shaders draw the dynamic
     * lights and in the light an entity is drawn with, instead of the four bits Colorful Lighting keeps its colours in. For a
     * light whose colour changes smoothly from frame to frame (a colour running round the rainbow), which stepped from one of
     * the sixteen shades of a channel to the next. Baked into meshes and light storage it is four bits as any colour. A build
     * before 2.14.13 has no such field: look it up by reflection and send the colour without it.
     *
     * @since 2.14.13
     */
    int FINE_COLOR = 0x20000000;

    /** The bits of {@code rgb} that are no colour. */
    int FLAGS = BLACKLIGHT | ABSORB | SHIPS_ONLY | NOT_ON_SHIPS | KEEPS_SKY | FINE_COLOR;

    void point(long ownerKey, double x, double y, double z, float level, int rgb, int falloff, float range);

    /**
     * A point light that loses a level every {@code blocksPerLevel} blocks instead of every block: as bright at its source
     * as {@code level} says and reaching {@code level * blocksPerLevel} blocks (a lamp on a ship drawn at twice its size
     * passes 2, at half its size 0.5). {@code range} is then that reach, or less to cut the light short. 1 is the plain
     * {@link #point(long, double, double, double, float, int, int, float)}, which a sink that doesn't know better falls
     * back to.
     *
     * @since 2.10.6
     */
    default void point(long ownerKey, double x, double y, double z, float level, int rgb, int falloff, float range, float blocksPerLevel) {
        point(ownerKey, x, y, z, level, rgb, falloff, range);
    }

    /**
     * A cone: {@code dir} its axis (unit), {@code outerDegrees} the full angle where it ends, {@code innerDegrees} the
     * full angle that is fully lit; the light dims along the beam over {@code range}.
     */
    void spot(long ownerKey, double x, double y, double z, double dirX, double dirY, double dirZ, float outerDegrees, float innerDegrees,
              float level, int rgb, float range);

    /**
     * Says that the light just given (by its key) sits on a moving structure whose blocks are kept in the level at other
     * coordinates, as a Valkyrien Skies ship's are in the shipyard. Where the light may go is then searched twice:
     * in the structure's own grid of blocks along its own axes, so its walls stop the light exactly however the structure is
     * turned, and in the world's grid over the world's own blocks; the shaders multiply the two (off by default in 2.14.5,
     * {@code -Dcolorfullighting.shipGrid=true}).
     * {@code structureId} tells structures apart (lights of one structure share its axes); {@code sx, sy, sz} is the light's
     * place in the structure's coordinates; {@code worldToStructure} the rotation from the world's axes to the structure's,
     * nine numbers row by row, of unit scale (a structure drawn at another size is left to the world's grid). Call it right
     * after the light's {@code point} or {@code spot}, with the same key; a build before 2.14.5 has no such method, look it
     * up by reflection.
     *
     * @since 2.14.5
     */
    default void structure(long ownerKey, long structureId, double sx, double sy, double sz, float[] worldToStructure) {
    }
}
