package dev.cbui.mixin;

import dev.cbui.feature.skyclock.SkyClockModule;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.network.play.server.S03PacketTimeUpdate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Clears lobby-switch sky time carryover as soon as the server sends the real world time. */
@Mixin(NetHandlerPlayClient.class)
public abstract class SkyClockNetHandlerMixin {
  @Inject(method = "handleTimeUpdate", at = @At("TAIL"), require = 0)
  private void cbui$onServerTime(S03PacketTimeUpdate packet, CallbackInfo ci) {
    SkyClockModule.onServerTimeUpdate(packet.getWorldTime());
  }
}
