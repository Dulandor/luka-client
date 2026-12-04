package dev.cbui.feature.weather;

import dev.cbui.feature.FeatureModule;
import dev.cbui.feature.Features;
import dev.cbui.hud.Setting;
import net.minecraft.world.World;

/**
 * Client-side weather and weather-particle controller (Clear, Rain, Snow, Storm, or Server) with a cached,
 * zero-allocation renderer and configurable density, radius, fall speed, splashes, and sound.
 */
public final class WeatherModule extends FeatureModule {
  public static final String MODE_SERVER = "Server";
  public static final String MODE_CLEAR = "Clear";
  public static final String MODE_RAIN = "Rain";
  public static final String MODE_SNOW = "Snow";
  public static final String MODE_STORM = "Storm";

  private static final String[] MODES = {MODE_SERVER, MODE_CLEAR, MODE_RAIN, MODE_SNOW, MODE_STORM};

  private static volatile WeatherModule instance;
  /** While > 0, World.getRainStrength/getThunderStrength return the server's true values. */
  private static int rawReads;

  public final Setting.Choice mode = grouped("Weather", add(Setting.tip(
      new Setting.Choice("Mode", MODE_SNOW, MODES),
      "Override weather locally (Clear, Rain, Snow, Storm) or follow the server while still controlling density and particles")));
  public final Setting.Slider intensity = grouped("Weather", add(new Setting.Slider(
      "Intensity", 1.0f, 0.1f, 1.0f, 0.05f,
      "Opacity and strength of rain or snow")));
  public final Setting.Slider fallSpeed = grouped("Weather", add(new Setting.Slider(
      "Fall speed", 1.0f, 0.2f, 3.0f, 0.1f,
      "How fast rain or snow falls (lower for slow gentle snowfall)")));
  public final Setting.Toggle darkenSky = grouped("Weather", add(new Setting.Toggle(
      "Darken sky", false,
      "Darken the sky and fog during weather; off keeps custom resource-pack skies at full brightness")));
  public final Setting.Toggle rainSound = grouped("Weather", add(new Setting.Toggle(
      "Rain sound", false,
      "Play ambient rain sound during rain or storms (never plays in Clear or Snow)")));

  public final Setting.Slider density = grouped("Particles", add(new Setting.Slider(
      "Particle density", 75f, 10f, 100f, 5f,
      "Percentage of weather columns drawn around you; lower values improve FPS")));
  public final Setting.Slider radius = grouped("Particles", add(new Setting.Slider(
      "Render radius", 7f, 3f, 12f, 1f,
      "Block radius of rain/snow around you (vanilla Fancy is 10)")));
  public final Setting.Toggle splashes = grouped("Particles", add(new Setting.Toggle(
      "Ground splashes", true,
      "Spawn water splash particles where rain hits the ground")));
  public final Setting.Slider splashAmount = grouped("Particles", add(new Setting.Slider(
      "Splash density", 50f, 0f, 100f, 5f,
      "Percentage of rain ground splash particles spawned; lower values improve FPS")));
  public final Setting.Color tint = grouped("Particles", add(new Setting.Color(
      "Weather tint", 0xFFFFFFFF,
      "Optional colour tint for rain and snow (white keeps the resource pack's original look)")));

  public WeatherModule() {
    super("Weather", false);
    tint.markAdvanced();
    instance = this;
  }

  @Override public String category() { return "VISUALS"; }

  @Override public String searchWords() {
    return "weather rain snow storm thunder clear sky precipitation particles splashes density speed fps";
  }

  public static WeatherModule active() {
    WeatherModule m = instance;
    if (m == null) m = Features.get(WeatherModule.class);
    return m != null && m.enabled() ? m : null;
  }

  public int modeCode() {
    String v = mode.get();
    if (MODE_CLEAR.equals(v)) return 1;
    if (MODE_RAIN.equals(v)) return 2;
    if (MODE_SNOW.equals(v)) return 3;
    if (MODE_STORM.equals(v)) return 4;
    return 0; // Server
  }

  /** Reads the server's unmodified rain strength, bypassing our World.getRainStrength hook. */
  public static float rawServerRain(World world, float partialTicks) {
    rawReads++;
    try {
      return world.getRainStrength(partialTicks);
    } finally {
      rawReads--;
    }
  }

  /** Hook for World.getRainStrength(float). */
  public static float overrideRainStrength(World world, float vanilla) {
    if (rawReads > 0) return vanilla;
    WeatherModule m = active();
    if (m == null || m.mc == null || world != m.mc.theWorld) return vanilla;
    return m.rainStrengthForSky(vanilla);
  }

  /** Hook for World.getThunderStrength(float). */
  public static float overrideThunderStrength(World world, float vanilla) {
    if (rawReads > 0) return vanilla;
    WeatherModule m = active();
    if (m == null || m.mc == null || world != m.mc.theWorld) return vanilla;
    return m.thunderStrengthForSky(vanilla);
  }

  /** Sky/fog rain strength reported to World (keeps custom skies bright when darkenSky is off). */
  public float rainStrengthForSky(float vanilla) {
    int code = modeCode();
    if (code == 1) return 0f; // Clear
    if (code == 0) return darkenSky.get() ? vanilla : 0f; // Server
    return darkenSky.get() ? intensity.get() : 0f;
  }

  /** Sky/fog thunder strength reported to World. */
  public float thunderStrengthForSky(float vanilla) {
    int code = modeCode();
    if (code == 1) return 0f;
    if (code == 0) return darkenSky.get() ? vanilla : 0f;
    return (code == 4 && darkenSky.get()) ? intensity.get() : 0f;
  }

  /** Visual rain/snow strength used by WeatherRenderer (always active in Rain/Snow/Storm even with darkenSky off). */
  public float visualStrength(float serverRain) {
    int code = modeCode();
    if (code == 1) return 0f;
    if (code == 0) return serverRain * intensity.get();
    return intensity.get();
  }

  public float effectiveFallSpeed() {
    float s = fallSpeed.get();
    return modeCode() == 4 ? s * 1.35f : s;
  }

  public int effectiveRadius() {
    return Math.max(3, Math.min(12, Math.round(radius.get())));
  }

  public int effectiveDensity() {
    return Math.max(10, Math.min(100, Math.round(density.get())));
  }

  /** World-locked deterministic density filter so columns never flicker while walking. */
  public static boolean keepColumn(int x, int z, int densityPercent) {
    if (densityPercent >= 100) return true;
    int h = (x * 73856093) ^ (z * 19349663);
    h ^= (h >>> 13);
    return (h & 0x7FFFFFFF) % 100 < densityPercent;
  }
}
