package dev.cbui.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cbui.feature.guiscale.GuiScaleModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.client.gui.ScaledResolution;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Keeps chat link clicking and hover tooltips aligned when Chat uses a custom GUI scale. */
@Mixin(GuiNewChat.class)
public abstract class GuiScaleChatMixin {
  @WrapOperation(
      method = "getChatComponent",
      at = @At(value = "NEW", target = "net/minecraft/client/gui/ScaledResolution"),
      require = 0)
  private ScaledResolution cbui$chatHitboxScale(Minecraft mc, Operation<ScaledResolution> original) {
    if (!GuiScaleModule.isActive()) return original.call(mc);
    GuiScaleModule.pushChat(mc);
    try {
      return original.call(mc);
    } finally {
      GuiScaleModule.pop();
    }
  }
}
