package dev.cbui.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cbui.feature.guiscale.GuiScaleModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.EntityRenderer;
import org.lwjgl.input.Mouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Applies independent HUD and GuiScreen scales during {@link EntityRenderer#updateCameraAndRender(float, long)},
 * updating both the GL orthographic projection and scaled mouse coordinates when a screen uses a different scale than the HUD.
 */
@Mixin(EntityRenderer.class)
public abstract class GuiScaleEntityRendererMixin {
  @Shadow private Minecraft mc;

  @WrapOperation(
      method = "updateCameraAndRender",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiIngame;renderGameOverlay(F)V"),
      require = 0)
  private void cbui$scaleHudOverlay(GuiIngame ingame, float partialTicks, Operation<Void> original) {
    if (!GuiScaleModule.isActive()) {
      original.call(ingame, partialTicks);
      return;
    }
    GuiScaleModule.pushHud(this.mc);
    try {
      original.call(ingame, partialTicks);
    } finally {
      GuiScaleModule.pop();
    }
  }

  @WrapOperation(
      method = "updateCameraAndRender",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiScreen;drawScreen(IIF)V"),
      require = 0)
  private void cbui$scaleScreenDraw(GuiScreen screen, int mouseX, int mouseY, float partialTicks, Operation<Void> original) {
    if (!GuiScaleModule.isActive() || screen == null) {
      original.call(screen, mouseX, mouseY, partialTicks);
      return;
    }
    GuiScaleModule.pushScreen(this.mc, screen);
    try {
      ScaledResolution res = GuiScaleModule.ensureScreenLaidOut(this.mc, screen);
      GuiScaleModule.applyOrtho(res);
      int sw = res.getScaledWidth();
      int sh = res.getScaledHeight();
      int mx = this.mc.displayWidth > 0 ? Mouse.getX() * sw / this.mc.displayWidth : mouseX;
      int my = this.mc.displayHeight > 0 ? sh - Mouse.getY() * sh / this.mc.displayHeight - 1 : mouseY;
      original.call(screen, mx, my, partialTicks);
    } finally {
      GuiScaleModule.pop();
    }
  }
}
