package net.camacraft.colorfullighting.compat.framedblocks;

import net.camacraft.colorfullighting.accessors.BlockStateWrapper;
import net.camacraft.colorfullighting.common.accessors.BlockStateAccessor;
import net.minecraft.core.BlockPos;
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
 * <p>Cost: whether a block is a framed block is answered once per block and kept ({@link #FRAMED}); only for a framed block is its
 * block entity read, one map lookup in its chunk. Nothing happens without Framed Blocks. A camo changes through a block entity data
 * packet, which {@code ClientPacketListenerMixin} already hands to the engine for this block ({@link #isFramed}).
 */
public final class FramedCamo {
    private FramedCamo() {}

    private static final boolean LOADED = ModList.get() != null && ModList.get().isLoaded("framedblocks");
    @Nullable private static final Class<?> FRAMED_BLOCK = LOADED ? load("xfacthd.framedblocks.api.block.IFramedBlock") : null;
    @Nullable private static final Class<?> FRAMED_BE = LOADED ? load("xfacthd.framedblocks.api.block.FramedBlockEntity") : null;
    @Nullable private static final MethodHandle GET_CAMO;
    @Nullable private static final MethodHandle IS_EMPTY;
    @Nullable private static final MethodHandle GET_STATE;
    /** Per block: is it a framed block. Blocks are few and fixed after registration, so the map stays small. */
    private static final Map<Block, Boolean> FRAMED = new ConcurrentHashMap<>();

    static {
        MethodHandle getCamo = null, isEmpty = null, getState = null;
        if (FRAMED_BE != null) {
            try {
                Class<?> container = Class.forName("xfacthd.framedblocks.api.camo.CamoContainer");
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                getCamo = lookup.findVirtual(FRAMED_BE, "getCamo", MethodType.methodType(container));
                isEmpty = lookup.findVirtual(container, "isEmpty", MethodType.methodType(boolean.class));
                getState = lookup.findVirtual(container, "getState", MethodType.methodType(BlockState.class));
            } catch (ReflectiveOperationException | RuntimeException e) {
                net.camacraft.colorfullighting.ColorfulLighting.LOGGER.warn("Framed Blocks is loaded but its camo can't be read; framed blocks light as their frame", e);
                getCamo = isEmpty = getState = null;
            }
        }
        GET_CAMO = getCamo;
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

    /** The camo of the framed block at {@code pos}, or null: not a framed block, an empty frame, no block entity (yet), or unreadable. */
    @Nullable
    public static BlockState camo(@Nullable BlockGetter level, BlockPos pos, BlockState state) {
        if (level == null || !isFramed(state)) return null;
        try {
            BlockEntity be = level.getBlockEntity(pos);
            if (be == null || !FRAMED_BE.isInstance(be)) return null;
            Object camo = GET_CAMO.invoke(be);
            if (camo == null || (boolean) IS_EMPTY.invoke(camo)) return null;
            BlockState camoState = (BlockState) GET_STATE.invoke(camo);
            return camoState == null || camoState.isAir() ? null : camoState;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * The state whose filter (tint, absorption) applies at {@code pos}: the camo's for a framed block that holds one, else the block's
     * own. Allocates a wrapper only for a framed block with a camo.
     */
    public static BlockStateAccessor filterState(@Nullable BlockGetter level, BlockPos pos, BlockStateAccessor state) {
        if (state == null || GET_CAMO == null) return state;
        BlockState camo = camo(level, pos, state.getBlockState());
        return camo == null ? state : new BlockStateWrapper(camo);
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
