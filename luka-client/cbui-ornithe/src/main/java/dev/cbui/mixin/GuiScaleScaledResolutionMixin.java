package dev.cbui.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.cbui.feature.guiscale.GuiScaleModule;
import net.minecraft.client.gui.ScaledResolution;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Adjusts {@code GameSettings.guiScale} inside {@link ScaledResolution} so per-screen and global scale overrides apply everywhere cleanly. */
@Mixin(ScaledResolution.class)
public abstract class GuiScaleScaledResolutionMixin {
  @ModifyExpressionValue(
      method = "<init>(Lnet/minecraft/client/Minecraft;)V",
      at = @At(value = "FIELD", target = "Lnet/minecraft/client/settings/GameSettings;guiScale:I", opcode = Opcodes.GETFIELD),
      require = 0)
  private int cbui$guiScale(int vanilla) {
    return GuiScaleModule.activeGuiScale(vanilla);
  }
}
