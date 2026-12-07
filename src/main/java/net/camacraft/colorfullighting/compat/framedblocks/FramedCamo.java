package net.camacraft.colorfullighting.compat.framedblocks;

import net.camacraft.colorfullighting.accessors.BlockStateWrapper;
import net.camacraft.colorfullighting.common.accessors.BlockStateAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.fml.ModList;
import org.jetbrains.annotations.Nullable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Framed Blocks (xfacthd, LGPL-3.0; read through its public API by reflection, nothing of it copied): a framed block looks like the
 * block in it, its "camo", which only its block entity knows. The light engine judged a framed block by its own block: a framed
 * trapdoor or door is a {@code TrapDoorBlock} / {@code DoorBlock}, whose panel stops light unless a filter is configured for the block
 * id, so a trapdoor framed with glass was as dark as a wooden one; and filters (stained glass's tint, tinted glass's absorption) are
 * looked up by block id, so a framed block with stained glass in it never tinted. With this the engine asks the camo instead: its
 * filter, and for a framed panel whether the camo itself stops light.
 *
 * <p>A framed double block (a double slab, a double panel, a double corner, ...) holds two camos (2.14.8). Light crossing a face of it
 * is filtered by the camo that face shows ({@code FramedBlockEntity.getCamo(Direction)}: a double slab's top face shows the upper camo,
 * its bottom face the lower one), so light coming down through a red glass over a blue glass is clamped by the red half entering and
 * by the blue half leaving, and nothing of it gets through, as with two blocks of glass. Where a face shows both halves (the side faces
 * of a double slab, the top of a double panel) each camo filters half the light, so both filters apply at half strength
 * ({@link DoubleCamo}: the average of the two filters' colours, the stronger absorption). A half without a camo counts as the other
 * half alone.
 *
 * <p>Cost: whether a block is a framed block is answered once per block and kept ({@link #FRAMED}); only for a framed block is its
 * block entity read, one map lookup in its chunk. Nothing happens without Framed Blocks. A camo changes through a block entity data
 * packet, which {@code ClientPacketListenerMixin} already hands to the engine for this block ({@link #isFramed}); a framed block
 * placed or broken relights through {@code LevelChunkMixin}, since a glass camo and air have the same light properties for vanilla
 * (2.14.8: a broken frame of red glass left the light beyond it red until the next light check).
 */
public final class FramedCamo {
    private FramedCamo() {}

    private static final boolean LOADED = ModList.get() != null && ModList.get().isLoaded("framedblocks");
    @Nullable private static final Class<?> FRAMED_BLOCK = LOADED ? load("xfacthd.framedblocks.api.block.IFramedBlock") : null;
    @Nullable private static final Class<?> FRAMED_BE = LOADED ? load("xfacthd.framedblocks.api.block.FramedBlockEntity") : null;
    @Nullable private static final Class<?> DOUBLE_BE = LOADED ? load("xfacthd.framedblocks.api.block.IFramedDoubleBlockEntity") : null;
    @Nullable private static final MethodHandle GET_CAMO;
    /** {@code getCamo(Direction)}: the camo shown on a side (a double block's per side; a single block's is its one camo). */
    @Nullable private static final MethodHandle GET_CAMO_SIDE;
    /** {@code IFramedDoubleBlockEntity.getCamoTwo()}. */
    @Nullable private static final MethodHandle GET_CAMO_TWO;
    @Nullable private static final MethodHandle IS_EMPTY;
    @Nullable private static final MethodHandle GET_STATE;
    /** Per block: is it a framed block. Blocks are few and fixed after registration, so the map stays small. */
    private static final Map<Block, Boolean> FRAMED = new ConcurrentHashMap<>();

    static {
        MethodHandle getCamo = null, getCamoSide = null, getCamoTwo = null, isEmpty = null, getState = null;
        if (FRAMED_BE != null) {
            try {
                Class<?> container = Class.forName("xfacthd.framedblocks.api.camo.CamoContainer");
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                getCamo = lookup.findVirtual(FRAMED_BE, "getCamo", MethodType.methodType(container));
                isEmpty = lookup.findVirtual(container, "isEmpty", MethodType.methodType(boolean.class));
                getState = lookup.findVirtual(container, "getState", MethodType.methodType(BlockState.class));
                try {
                    getCamoSide = lookup.findVirtual(FRAMED_BE, "getCamo", MethodType.methodType(container, Direction.class));
                    if (DOUBLE_BE != null) getCamoTwo = lookup.findVirtual(DOUBLE_BE, "getCamoTwo", MethodType.methodType(container));
                } catch (ReflectiveOperationException | RuntimeException e) {
                    // an older or newer Framed Blocks without the per-side camo: double blocks filter by their first camo
                    net.camacraft.colorfullighting.ColorfulLighting.LOGGER.info("Framed Blocks' double blocks can't be read per side; they filter light by their first camo ({})", e.toString());
                    getCamoSide = getCamoTwo = null;
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                net.camacraft.colorfullighting.ColorfulLighting.LOGGER.warn("Framed Blocks is loaded but its camo can't be read; framed blocks light as their frame", e);
                getCamo = getCamoSide = getCamoTwo = isEmpty = getState = null;
            }
        }
        GET_CAMO = getCamo;
        GET_CAMO_SIDE = getCamoSide;
        GET_CAMO_TWO = getCamoTwo;
        IS_EMPTY = isEmpty;
        GET_STATE = getState;
    }

    @Nullable
    private static Class<?> load(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }

    /**
     * The two camos of a framed double block where a face shows both halves (2.14.8). Everything that asks the wrapper for one state
     * gets the first camo; {@code Config}'s filter lookups take the average of the two filters' colours and the stronger absorption.
     */
    public static final class DoubleCamo extends BlockStateWrapper {
        public final BlockStateAccessor first, second;

        DoubleCamo(BlockState first, BlockState second) {
            super(first);
            this.first = new BlockStateWrapper(first);
            this.second = new BlockStateWrapper(second);
        }
    }

    /** Whether the block is one of Framed Blocks' (answered once per block). */
    public static boolean isFramed(BlockState state) {
        if (GET_CAMO == null) return false;
        Block block = state.getBlock();
        Boolean known = FRAMED.get(block);
        if (known == null) {
            known = FRAMED_BLOCK != null && FRAMED_BLOCK.isInstance(block);
            FRAMED.put(block, known);
        }
        return known;
    }

    /** The state a camo container holds, or null for an empty or unreadable one. */
    @Nullable
    private static BlockState stateOf(@Nullable Object camo) throws Throwable {
        if (camo == null || (boolean) IS_EMPTY.invoke(camo)) return null;
        BlockState state = (BlockState) GET_STATE.invoke(camo);
        return state == null || state.isAir() ? null : state;
    }

    /** The framed block entity at {@code pos}, or null: not a framed block, no block entity (yet). */
    @Nullable
    private static BlockEntity framedEntity(@Nullable BlockGetter level, BlockPos pos, BlockState state) {
        if (level == null || !isFramed(state)) return null;
        BlockEntity be = level.getBlockEntity(pos);
        return be == null || !FRAMED_BE.isInstance(be) ? null : be;
    }

    /** The camo of the framed block at {@code pos} (a double block's first), or null: not a framed block, an empty frame, no block entity (yet), or unreadable. */
    @Nullable
    public static BlockState camo(@Nullable BlockGetter level, BlockPos pos, BlockState state) {
        BlockEntity be = framedEntity(level, pos, state);
        if (be == null) return null;
        try {
            return stateOf(GET_CAMO.invoke(be));
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * The state whose filter (tint, absorption) applies at {@code pos}: the camo's for a framed block that holds one, else the block's
     * own; for a double block with two camos, both ({@link DoubleCamo}). Allocates a wrapper only for a framed block with a camo.
     */
    public static BlockStateAccessor filterState(@Nullable BlockGetter level, BlockPos pos, BlockStateAccessor state) {
        return filterState(level, pos, state, null);
    }

    /**
     * The state whose filter applies to light crossing {@code face} of the block at {@code pos} (2.14.8): a single framed block's camo
     * whatever the face; a double block's camo on that side, or both camos where the side shows both halves (or no face is given).
     * The block's own state where it is not a framed block with a camo.
     */
    public static BlockStateAccessor filterState(@Nullable BlockGetter level, BlockPos pos, BlockStateAccessor state, @Nullable Direction face) {
        if (state == null || GET_CAMO == null) return state;
        BlockEntity be = framedEntity(level, pos, state.getBlockState());
        if (be == null) return state;
        try {
            if (GET_CAMO_TWO != null && DOUBLE_BE.isInstance(be)) {
                if (face != null) {
                    BlockState side = stateOf(GET_CAMO_SIDE.invoke(be, face));
                    if (side != null) return new BlockStateWrapper(side);
                }
                BlockState one = stateOf(GET_CAMO.invoke(be));
                BlockState two = stateOf(GET_CAMO_TWO.invoke(be));
                if (one == null) return two == null ? state : new BlockStateWrapper(two);
                if (two == null) return new BlockStateWrapper(one);
                return new DoubleCamo(one, two);
            }
            BlockState camo = stateOf(GET_CAMO.invoke(be));
            return camo == null ? state : new BlockStateWrapper(camo);
        } catch (Throwable t) {
            return state;
        }
    }

    /**
     * For a framed door or trapdoor holding a camo with no filter of its own: how much its panel stops light, from the camo's own light
     * blocking (glass 0, passing as any open cell does; stone 15). -1 when the panel isn't a framed one with a camo, so the caller keeps
     * its own rule.
     */
    public static int panelLightBlock(@Nullable BlockGetter level, BlockPos pos, BlockState state) {
        BlockState camo = camo(level, pos, state);
        if (camo == null) return -1;
        int camoBlock = camo.getLightBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        return camo.canOcclude() && camoBlock >= 15 ? 15 : Math.max(1, camoBlock);
    }
}
