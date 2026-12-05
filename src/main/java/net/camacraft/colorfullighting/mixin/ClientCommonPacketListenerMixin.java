package net.camacraft.colorfullighting.mixin;

import net.camacraft.colorfullighting.common.BeaconEffectSync;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundSetBeaconPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * In 1.20.2+, {@code send(Packet)} moved from {@code ClientPacketListener} to {@code ClientCommonPacketListenerImpl}.
 * Mirrors the outgoing beacon effect packet onto the client's local beacon block entity (see {@link BeaconEffectSync}).
 */
@Mixin(ClientCommonPacketListenerImpl.class)
public class ClientCommonPacketListenerMixin {
    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"))
    private void colorfullighting$send(Packet<?> packet, CallbackInfo ci) {
        if (!(packet instanceof ServerboundSetBeaconPacket beaconPacket)) return;
        if (!ColoredLightEngine.isEnabled()) return;
        Minecraft mc = Minecraft.getInstance();
        BeaconEffectSync.onSetBeaconEffects(mc.level, mc.player, beaconPacket.primary(), beaconPacket.secondary());
    }
}
