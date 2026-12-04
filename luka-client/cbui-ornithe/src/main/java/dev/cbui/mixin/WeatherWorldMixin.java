package dev.cbui.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.cbui.feature.weather.WeatherModule;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Overrides client world rain/thunder strength for the Weather module (respecting Darken sky). */
@Mixin(World.class)
public abstract class WeatherWorldMixin {
  @ModifyReturnValue(method = "getRainStrength", at = @At("RETURN"), require = 0)
  private float cbui$weatherRainStrength(float strength) {
    return WeatherModule.overrideRainStrength((World) (Object) this, strength);
  }

  @ModifyReturnValue(method = "getThunderStrength", at = @At("RETURN"), require = 0)
  private float cbui$weatherThunderStrength(float strength) {
    return WeatherModule.overrideThunderStrength((World) (Object) this, strength);
  }
}
