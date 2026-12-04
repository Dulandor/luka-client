package dev.cbui.mixin;

import dev.cbui.feature.weather.WeatherModule;
import dev.cbui.feature.weather.WeatherRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Replaces vanilla weather rendering and rain-splash ticking with the cached, zero-allocation WeatherRenderer when Weather is enabled. */
@Mixin(value = EntityRenderer.class, priority = 900)
public abstract class WeatherEntityRendererMixin {
  @Shadow private Minecraft mc;
  @Shadow private int rendererUpdateCount;

  @Inject(method = "renderRainSnow", at = @At("HEAD"), cancellable = true, require = 0)
  private void cbui$renderCustomWeather(float partialTicks, CallbackInfo ci) {
    WeatherModule m = WeatherModule.active();
    if (m == null) return;
    WeatherRenderer.render((EntityRenderer) (Object) this, this.mc, this.rendererUpdateCount, partialTicks, m);
    ci.cancel();
  }

  @Inject(method = "addRainParticles", at = @At("HEAD"), cancellable = true, require = 0)
  private void cbui$tickCustomWeatherParticles(CallbackInfo ci) {
    WeatherModule m = WeatherModule.active();
    if (m == null) return;
    WeatherRenderer.tickParticles(this.mc, this.rendererUpdateCount, m);
    ci.cancel();
  }
}
