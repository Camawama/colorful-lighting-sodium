package net.camacraft.colorfullighting.mixin.compat.sodium.embeddium;

import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.Config;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.camacraft.colorfullighting.common.util.ColorRGB8;
import net.camacraft.colorfullighting.compat.sodium.SodiumPackedLightData;
import net.camacraft.colorfullighting.compat.sodium.VertexLightField;
import me.jellysquid.mods.sodium.client.model.light.data.LightDataAccess;
import me.jellysquid.mods.sodium.client.model.light.data.QuadLightData;
import me.jellysquid.mods.sodium.client.model.light.flat.FlatLightPipeline;
import me.jellysquid.mods.sodium.client.model.quad.ModelQuadView;
import me.jellysquid.mods.sodium.client.model.quad.properties.ModelQuadFlags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.Arrays;

@Mixin(value = FlatLightPipeline.class, remap = false, priority = 500)
public abstract class SodiumFlatLightPipelineMixin {

    @Shadow private LightDataAccess lightCache;
    @Shadow private boolean useQuadNormalsForShading;

    @Shadow private void applySidedBrightnessFromNormals(ModelQuadView quad, QuadLightData out, boolean shade) {}

    /**
     * @author Erykczy
     * @reason Inject colored lighting logic
     */
    @Overwrite
    private int getOffsetLightmap(BlockPos pos, Direction face) {
        if (!ColoredLightEngine.activeFor(this.lightCache.getWorld())) {
            // Replicate vanilla/Sodium logic
            int word = this.lightCache.get(pos);
            if (LightDataAccess.unpackEM(word)) {
                return 0xF000F0;
            }
            int adjWord = this.lightCache.get(pos, face);
            return LightDataAccess.getLightmap(adjWord);
        }

        // 1. Always sample the light color for the offset position first.
        // This ensures light propagation is never skipped or blocked.
	    
	    // I'm leaving that comment there incase something breaks
	    // But I do not see any reason why that would be true
	    // so I moved it to only sample the light color IF the light color is going to be used
	    BlockAndTintGetter level = this.lightCache.getWorld();
        BlockPos offsetPos = pos.relative(face);
        
        int adjWord = this.lightCache.get(pos, face);
        int skyLight = LightDataAccess.unpackSL(adjWord);

        int word = this.lightCache.get(pos);

        // 2. Check if the block has the emissive flag
        if (LightDataAccess.unpackEM(word)) {
             BlockState state = level.getBlockState(pos);
             
            // 3. Only override the light if the block ACTUALLY emits configured light
            var emission = Config.getLightColor(level, pos, state);
            if (!emission.equals(Config.defaultColor)) {
                return SodiumPackedLightData.packData(skyLight, ColorRGB8.fromRGB4(emission));
             }
        }

        // 4. Fallback to normal lighting behavior with the properly sampled ambient light color
	    int sampledColor = ((LevelAttachments) level).colorfullighting$getEngine().sampleLightColorInt(offsetPos);
        return SodiumPackedLightData.packDataFromRGB4(skyLight, sampledColor);
    }

    /**
     * @author Erykczy
     * @reason Ensure colored lighting is used even for non-offset faces (plants, etc.)
     */
    @Overwrite
    public void calculate(ModelQuadView quad, BlockPos pos, QuadLightData out, Direction cullFace, Direction lightFace, boolean shade) {
        if (!ColoredLightEngine.activeFor(this.lightCache.getWorld())) {
            // Replicate vanilla/Sodium logic
            int lightmap = 0;
            if (cullFace != null) {
                lightmap = getOffsetLightmap(pos, cullFace);
            } else {
                int flags = quad.getFlags();
                if ((flags & ModelQuadFlags.IS_ALIGNED) != 0 || ((flags & ModelQuadFlags.IS_PARALLEL) != 0 && LightDataAccess.unpackFC(this.lightCache.get(pos)))) {
                    lightmap = getOffsetLightmap(pos, lightFace);
                } else {
                    lightmap = LightDataAccess.getLightmap(this.lightCache.get(pos));
                }
            }
            Arrays.fill(out.lm, lightmap);
            if((quad.getFlags() & ModelQuadFlags.IS_VANILLA_SHADED) != 0 || !this.useQuadNormalsForShading) {
                Arrays.fill(out.br, this.lightCache.getWorld().getShade(lightFace, shade));
            } else {
                this.applySidedBrightnessFromNormals(quad, out, shade);
            }
            return;
        }

        int lightmap = 0;

        if (cullFace != null) {
            lightmap = getOffsetLightmap(pos, cullFace);
        } else {
            int flags = quad.getFlags();
            if ((flags & ModelQuadFlags.IS_ALIGNED) != 0 || ((flags & ModelQuadFlags.IS_PARALLEL) != 0 && LightDataAccess.unpackFC(this.lightCache.get(pos)))) {
                lightmap = getOffsetLightmap(pos, lightFace);
            } else {
                int word = this.lightCache.get(pos);
	            
	            BlockAndTintGetter level = this.lightCache.getWorld();
	            // Always sample light at pos
                int skyLight = LightDataAccess.unpackSL(word);
                
                boolean overridden = false;

                if (LightDataAccess.unpackEM(word)) {
                     BlockState state = level.getBlockState(pos);
                     
                    var emission = Config.getLightColor(level, pos, state);
                    if (!emission.equals(Config.defaultColor)) {
                        lightmap = SodiumPackedLightData.packData(skyLight, ColorRGB8.fromRGB4(emission));
                        overridden = true;
                     }
                }
                
                if (!overridden) {
	                int sampledColor = ((LevelAttachments) level).colorfullighting$getEngine().sampleLightColorInt(pos);
                    lightmap = SodiumPackedLightData.packDataFromRGB4(skyLight, sampledColor);
                }
            }
        }

        int facing = net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat.facingBits(lightFace);
        Arrays.fill(out.lm, SodiumPackedLightData.withFacing(lightmap, facing));
        if (VertexLightField.FLAT) {
            colorfullighting$fieldLight(quad, pos, out, lightFace, facing);
        }
        if((quad.getFlags() & ModelQuadFlags.IS_VANILLA_SHADED) != 0 || !this.useQuadNormalsForShading) {
            Arrays.fill(out.br, this.lightCache.getWorld().getShade(lightFace, shade));
        } else {
            this.applySidedBrightnessFromNormals(quad, out, shade);
        }
    }

    @Unique
    private final VertexLightField colorfullighting$field = new VertexLightField();

    /**
     * 2.14.12: models drawn without ambient occlusion (vanilla's doors, ladders, vines, rails, panes, iron bars, torches, crossed
     * plants, lily pads, glow lichen, redstone, levers; many mods' thin blocks) were lit flat, one light per quad from one cell,
     * so where the coloured light changes from block to block every block edge showed a step: the seam between a door's two
     * halves, between two ladders, along a row of panes. Each vertex is now lit from the light field at its own place (read half
     * a block in front of a face, at the point for a crossed plane; {@link VertexLightField}), so quads that meet take the same
     * light where they meet. No shading is added (these models have none). Light sources keep their own light. Off with
     * {@code -Dcolorfullighting.flatLightField=false}.
     */
    @Unique
    private void colorfullighting$fieldLight(ModelQuadView quad, BlockPos pos, QuadLightData out, Direction lightFace, int facing) {
        int word = this.lightCache.get(pos);
        if (LightDataAccess.unpackEM(word) || LightDataAccess.unpackLU(word) != 0) return;
        int flags = quad.getFlags();
        Direction along = (flags & (ModelQuadFlags.IS_ALIGNED | ModelQuadFlags.IS_PARALLEL)) != 0 ? lightFace : null;
        ColoredLightEngine engine = ((LevelAttachments) this.lightCache.getWorld()).colorfullighting$getEngine();
        ColoredLightEngine.SectionCursor cursor = engine.acquireCursor();
        for (int i = 0; i < 4; i++) {
            int v = this.colorfullighting$field.sample(this.lightCache, engine, cursor, pos, quad.getX(i), quad.getY(i), quad.getZ(i), along);
            if (v != VertexLightField.NONE) out.lm[i] = SodiumPackedLightData.withFacing(v, facing);
        }
    }

    /** The pipeline is reset for each section built (Embeddium's {@code BlockRenderCache.init}): the cells read are forgotten. */
    public void reset() {
        this.colorfullighting$field.reset();
    }
}
