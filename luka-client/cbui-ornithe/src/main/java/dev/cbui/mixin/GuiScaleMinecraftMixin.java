package dev.cbui.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cbui.feature.guiscale.GuiScaleModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Ensures opening, resizing, and handling input on any {@link GuiScreen} uses that screen's configured GUI scale. */
@Mixin(Minecraft.class)
public abstract class GuiScaleMinecraftMixin {
  @Shadow public GuiScreen currentScreen;

  @WrapOperation(
      method = "displayGuiScreen",
      at = @At(value = "NEW", target = "net/minecraft/client/gui/ScaledResolution"),
      require = 0)
  private ScaledResolution cbui$displayScaleRes(Minecraft mc, Operation<ScaledResolution> original) {
    if (!GuiScaleModule.isActive() || this.currentScreen == null) return original.call(mc);
    GuiScaleModule.pushScreen(mc, this.currentScreen);
    try {
      ScaledResolution res = original.call(mc);
      GuiScaleModule.markScreenLaidOut(mc, this.currentScreen, res);
      return res;
    } finally {
      GuiScaleModule.pop();
    }
  }

  @WrapOperation(
      method = "displayGuiScreen",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiScreen;setWorldAndResolution(Lnet/minecraft/client/Minecraft;II)V"),
      require = 0)
  private void cbui$displayInitScreen(GuiScreen screen, Minecraft mc, int width, int height, Operation<Void> original) {
    if (!GuiScaleModule.isActive() || screen == null) {
      original.call(screen, mc, width, height);
      return;
    }
    GuiScaleModule.pushScreen(mc, screen);
    try {
      original.call(screen, mc, width, height);
    } finally {
      GuiScaleModule.pop();
    }
  }

  @WrapOperation(
      method = "resize",
      at = @At(value = "NEW", target = "net/minecraft/client/gui/ScaledResolution"),
      require = 0)
  private ScaledResolution cbui$resizeScaleRes(Minecraft mc, Operation<ScaledResolution> original) {
    if (!GuiScaleModule.isActive() || this.currentScreen == null) return original.call(mc);
    GuiScaleModule.pushScreen(mc, this.currentScreen);
    try {
      ScaledResolution res = original.call(mc);
      GuiScaleModule.markScreenLaidOut(mc, this.currentScreen, res);
      return res;
    } finally {
      GuiScaleModule.pop();
    }
  }

  @WrapOperation(
      method = "resize",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiScreen;onResize(Lnet/minecraft/client/Minecraft;II)V"),
      require = 0)
  private void cbui$resizeScreen(GuiScreen screen, Minecraft mc, int width, int height, Operation<Void> original) {
    if (!GuiScaleModule.isActive() || screen == null) {
      original.call(screen, mc, width, height);
      return;
    }
    GuiScaleModule.pushScreen(mc, screen);
    try {
      original.call(screen, mc, width, height);
    } finally {
      GuiScaleModule.pop();
    }
  }

  @WrapOperation(
      method = "runTick",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiScreen;handleInput()V"),
      require = 0)
  private void cbui$handleInputScale(GuiScreen screen, Operation<Void> original) {
    if (!GuiScaleModule.isActive() || screen == null) {
      original.call(screen);
      return;
    }
    Minecraft mc = (Minecraft) (Object) this;
    GuiScaleModule.pushScreen(mc, screen);
    try {
      original.call(screen);
    } finally {
      GuiScaleModule.pop();
    }
  }
}
