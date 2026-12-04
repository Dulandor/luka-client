package dev.cbui.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cbui.feature.guiscale.GuiScaleModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.client.gui.GuiPlayerTabOverlay;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.Scoreboard;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Applies independent Chat and Tab List scales inside {@link GuiIngame#renderGameOverlay(float)}. */
@Mixin(GuiIngame.class)
public abstract class GuiScaleIngameMixin {
  @Shadow @Final protected Minecraft mc;

  @WrapOperation(
      method = "renderGameOverlay",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiNewChat;drawChat(I)V"),
      require = 0)
  private void cbui$scaleChat(GuiNewChat chat, int updateCounter, Operation<Void> original) {
    if (!GuiScaleModule.isActive()) {
      original.call(chat, updateCounter);
      return;
    }
    int vanilla = this.mc.gameSettings.guiScale;
    int hudScale = GuiScaleModule.resolvedHudScale(vanilla);
    int chatScale = GuiScaleModule.resolvedChatScale(vanilla);
    if (chatScale == hudScale) {
      original.call(chat, updateCounter);
      return;
    }
    GlStateManager.matrixMode(5889);
    GlStateManager.pushMatrix();
    GlStateManager.matrixMode(5888);
    GlStateManager.pushMatrix();
    GuiScaleModule.push(chatScale);
    try {
      ScaledResolution res = new ScaledResolution(this.mc);
      GuiScaleModule.applyOrtho(res);
      GlStateManager.translate(0.0F, (float) (res.getScaledHeight() - 48), 0.0F);
      original.call(chat, updateCounter);
    } finally {
      GuiScaleModule.pop();
      GlStateManager.matrixMode(5889);
      GlStateManager.popMatrix();
      GlStateManager.matrixMode(5888);
      GlStateManager.popMatrix();
    }
  }

  @WrapOperation(
      method = "renderGameOverlay",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiPlayerTabOverlay;renderPlayerlist(ILnet/minecraft/scoreboard/Scoreboard;Lnet/minecraft/scoreboard/ScoreObjective;)V"),
      require = 0)
  private void cbui$scaleTabList(GuiPlayerTabOverlay overlay, int width, Scoreboard scoreboard, ScoreObjective objective, Operation<Void> original) {
    if (!GuiScaleModule.isActive()) {
      original.call(overlay, width, scoreboard, objective);
      return;
    }
    int vanilla = this.mc.gameSettings.guiScale;
    int hudScale = GuiScaleModule.resolvedHudScale(vanilla);
    int tabScale = GuiScaleModule.resolvedTabListScale(vanilla);
    if (tabScale == hudScale) {
      original.call(overlay, width, scoreboard, objective);
      return;
    }
    GlStateManager.matrixMode(5889);
    GlStateManager.pushMatrix();
    GlStateManager.matrixMode(5888);
    GlStateManager.pushMatrix();
    GuiScaleModule.push(tabScale);
    try {
      ScaledResolution res = new ScaledResolution(this.mc);
      GuiScaleModule.applyOrtho(res);
      original.call(overlay, res.getScaledWidth(), scoreboard, objective);
    } finally {
      GuiScaleModule.pop();
      GlStateManager.matrixMode(5889);
      GlStateManager.popMatrix();
      GlStateManager.matrixMode(5888);
      GlStateManager.popMatrix();
    }
  }
}
