package net.camacraft.colorfullighting.mixin;

import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.accessors.mixin.LevelAttachments;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;


@Mixin(ClientPacketListener.class)
public class ClientPacketListenerMixin {
	
	@Shadow
	private ClientLevel level;
	
    /**
     * A block entity's NBT just changed (a beacon's effect was set, a sign was edited, ...). Nothing
     * about the block state changed, so no vanilla light update fires and colored light would stay
     * stale until the next tick scan; re-resolve it here so the change is visible immediately.
     */
    @Inject(
            method = "handleBlockEntityData(Lnet/minecraft/network/protocol/game/ClientboundBlockEntityDataPacket;)V",
            at = @At("TAIL")
    )
    private void colorfullighting$handleBlockEntityData(ClientboundBlockEntityDataPacket packet, CallbackInfo ci) {
        if (!ColoredLightEngine.isEnabled()) return;
	    ((LevelAttachments) level).colorfullighting$getNbtCache().onBlockEntityDataChanged(packet.getPos());
        // A framed block's camo (Framed Blocks) arrives as block entity data and changes how it passes and tints light without a
        // block change or a vanilla light check: relight it (FramedCamo).
        if (net.camacraft.colorfullighting.compat.framedblocks.FramedCamo.isFramed(level.getBlockState(packet.getPos()))) {
            ColoredLightEngine engine = ((LevelAttachments) level).colorfullighting$getEngine();
            if (engine != null) engine.onBlockLightPropertiesChanged(packet.getPos());
            net.camacraft.colorfullighting.compat.dynamiclights.VoxelOcclusion.blockChanged(packet.getPos().getX(), packet.getPos().getY(), packet.getPos().getZ());
        }
    }
}
