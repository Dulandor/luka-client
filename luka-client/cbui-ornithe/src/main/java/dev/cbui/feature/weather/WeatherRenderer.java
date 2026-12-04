package dev.cbui.feature.weather;

import java.util.Random;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.MathHelper;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.chunk.Chunk;
import org.lwjgl.opengl.GL11;

/**
 * High-performance, zero-allocation weather renderer and rain-splash controller.
 *
 * <p>Vanilla's {@code renderRainSnow} performs up to 441 biome lookups, Perlin temperature evaluations,
 * {@code BlockPos} allocations, and lightmap lookups on every single rendered frame. This renderer caches the
 * height/light/type grid around the camera and refreshes it only when the player crosses a block boundary or every 4
 * ticks (5 Hz), then emits all columns in a single batched draw call per texture.
 */
public final class WeatherRenderer {
  private static final ResourceLocation RAIN_TEX = new ResourceLocation("textures/environment/rain.png");
  private static final ResourceLocation SNOW_TEX = new ResourceLocation("textures/environment/snow.png");

  private static final int MAX_R = 12;
  private static final int GRID_STRIDE = MAX_R * 2 + 1; // 25
  private static final int GRID_SIZE = GRID_STRIDE * GRID_STRIDE; // 625

  private static final float[] RAIN_X = new float[1024];
  private static final float[] RAIN_Z = new float[1024];

  static {
    for (int z = 0; z < 32; z++) {
      for (int x = 0; x < 32; x++) {
        float dx = x - 16;
        float dz = z - 16;
        float len = MathHelper.sqrt_float(dx * dx + dz * dz);
        if (len > 0f) {
          RAIN_X[z << 5 | x] = -dz / len;
          RAIN_Z[z << 5 | x] = dx / len;
        }
      }
    }
  }

  // Cached column grid (zero per-frame heap allocations)
  private static final int[] COL_HEIGHT = new int[GRID_SIZE];
  private static final int[] COL_LIGHT = new int[GRID_SIZE];
  /** 0 = skip, 1 = rain, 2 = snow. */
  private static final byte[] COL_TYPE = new byte[GRID_SIZE];

  private static WorldClient cacheWorld;
  private static int cacheCamX = Integer.MIN_VALUE;
  private static int cacheCamY = Integer.MIN_VALUE;
  private static int cacheCamZ = Integer.MIN_VALUE;
  private static int cacheRadius = -1;
  private static int cacheMode = -1;
  private static int cacheDensity = -1;
  private static int cacheTick = Integer.MIN_VALUE;

  private static final BlockPos.MutableBlockPos MUT_POS = new BlockPos.MutableBlockPos();
  private static final Random SPLASH_RNG = new Random();
  private static int rainSoundCounter;

  private WeatherRenderer() {}

  /** Renders rain and/or snow using the cached grid in at most one draw call per texture. */
  public static void render(EntityRenderer er, Minecraft mc, int updateCount, float partialTicks, WeatherModule m) {
    WorldClient world = mc.theWorld;
    Entity view = mc.getRenderViewEntity();
    if (world == null || view == null || world.provider.getHasNoSky()) return;

    int mode = m.modeCode();
    if (mode == 1) return; // Clear -> zero work

    float serverRain = mode == 0 ? WeatherModule.rawServerRain(world, partialTicks) : 1.0f;
    float strength = m.visualStrength(serverRain);
    if (strength <= 0.001f) return;

    int camX = MathHelper.floor_double(view.posX);
    int camY = MathHelper.floor_double(view.posY);
    int camZ = MathHelper.floor_double(view.posZ);
    int radius = m.effectiveRadius();
    int density = m.effectiveDensity();

    if (world != cacheWorld || camX != cacheCamX || Math.abs(camY - cacheCamY) >= 4 || camZ != cacheCamZ
        || radius != cacheRadius || mode != cacheMode || density != cacheDensity
        || Math.abs(updateCount - cacheTick) >= 4) {
      rebuildCache(world, camX, camY, camZ, radius, mode, density);
      cacheWorld = world;
      cacheCamX = camX;
      cacheCamY = camY;
      cacheCamZ = camZ;
      cacheRadius = radius;
      cacheMode = mode;
      cacheDensity = density;
      cacheTick = updateCount;
    }

    double vx = view.lastTickPosX + (view.posX - view.lastTickPosX) * partialTicks;
    double vy = view.lastTickPosY + (view.posY - view.lastTickPosY) * partialTicks;
    double vz = view.lastTickPosZ + (view.posZ - view.lastTickPosZ) * partialTicks;
    int viewFloorY = MathHelper.floor_double(vy);

    float fallSpeed = m.effectiveFallSpeed();
    float time = (updateCount + partialTicks) * fallSpeed;

    int argb = m.tint.get();
    float tr = ((argb >>> 16) & 0xFF) / 255.0f;
    float tg = ((argb >>> 8) & 0xFF) / 255.0f;
    float tb = (argb & 0xFF) / 255.0f;
    float ta = ((argb >>> 24) & 0xFF) / 255.0f;

    er.enableLightmap();
    GlStateManager.disableCull();
    GL11.glNormal3f(0.0f, 1.0f, 0.0f);
    GlStateManager.enableBlend();
    GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
    GlStateManager.alphaFunc(516, 0.1f);
    GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);

    Tessellator tess = Tessellator.getInstance();
    WorldRenderer wr = tess.getWorldRenderer();
    wr.setTranslation(-vx, -vy, -vz);

    if (mode == 2 || mode == 4) {
      drawPass(mc, tess, wr, 1, RAIN_TEX, camX, camY, camZ, viewFloorY, vx, vz, radius, strength, time, tr, tg, tb, ta);
    } else if (mode == 3) {
      drawPass(mc, tess, wr, 2, SNOW_TEX, camX, camY, camZ, viewFloorY, vx, vz, radius, strength, time, tr, tg, tb, ta);
    } else {
      // Server mode: at most two clean batches (rain then snow), never flushing per column
      drawPass(mc, tess, wr, 1, RAIN_TEX, camX, camY, camZ, viewFloorY, vx, vz, radius, strength, time, tr, tg, tb, ta);
      drawPass(mc, tess, wr, 2, SNOW_TEX, camX, camY, camZ, viewFloorY, vx, vz, radius, strength, time, tr, tg, tb, ta);
    }

    wr.setTranslation(0.0, 0.0, 0.0);
    GlStateManager.enableCull();
    GlStateManager.disableBlend();
    GlStateManager.alphaFunc(516, 0.1f);
    er.disableLightmap();
  }

  private static void rebuildCache(WorldClient world, int camX, int camY, int camZ, int radius, int mode, int density) {
    Chunk cachedChunk = null;
    int cachedChunkX = Integer.MIN_VALUE;
    int cachedChunkZ = Integer.MIN_VALUE;
    int idx = 0;

    for (int dz = -radius; dz <= radius; dz++) {
      int z = camZ + dz;
      int cz = z >> 4;
      for (int dx = -radius; dx <= radius; dx++, idx++) {
        int x = camX + dx;
        if (!WeatherModule.keepColumn(x, z, density)) {
          COL_TYPE[idx] = 0;
          continue;
        }
        int cx = x >> 4;
        if (cachedChunk == null || cx != cachedChunkX || cz != cachedChunkZ) {
          cachedChunk = world.getChunkFromChunkCoords(cx, cz);
          cachedChunkX = cx;
          cachedChunkZ = cz;
        }
        if (cachedChunk == null || cachedChunk.isEmpty()) {
          COL_TYPE[idx] = 0;
          continue;
        }

        byte type;
        if (mode == 3) {
          type = 2; // Forced Snow
        } else if (mode == 2 || mode == 4) {
          type = 1; // Forced Rain / Storm
        } else {
          // Server mode: respect biome precipitation type (cached at 5 Hz instead of every frame)
          MUT_POS.set(x, camY, z);
          BiomeGenBase biome = world.getBiomeGenForCoords(MUT_POS);
          if (!biome.canRain() && !biome.getEnableSnow()) {
            COL_TYPE[idx] = 0;
            continue;
          }
          type = biome.getFloatTemperature(MUT_POS) >= 0.15f ? (byte) 1 : (byte) 2;
        }

        int topY = cachedChunk.getHeightValue(x & 15, z & 15);
        int sampleY = Math.max(topY, camY);
        MUT_POS.set(x, sampleY, z);
        COL_TYPE[idx] = type;
        COL_HEIGHT[idx] = topY;
        COL_LIGHT[idx] = world.getCombinedLight(MUT_POS, 0);
      }
    }
  }

  private static void drawPass(Minecraft mc, Tessellator tess, WorldRenderer wr, int wantType, ResourceLocation texture,
      int camX, int camY, int camZ, int viewFloorY, double vx, double vz, int radius,
      float strength, float time, float tr, float tg, float tb, float ta) {
    boolean started = false;
    double invR = 1.0 / radius;
    boolean snow = wantType == 2;
    double snowDriftY = (time / 512.0) % 1.0;
    int idx = 0;

    for (int dz = -radius; dz <= radius; dz++) {
      int z = camZ + dz;
      int rz = (dz + 16) << 5;
      for (int dx = -radius; dx <= radius; dx++, idx++) {
        if (COL_TYPE[idx] != wantType) continue;

        int topY = COL_HEIGHT[idx];
        int minY = camY - radius;
        int maxY = camY + radius;
        if (minY < topY) minY = topY;
        if (maxY < topY) maxY = topY;
        if (minY == maxY) continue;

        if (!started) {
          mc.getTextureManager().bindTexture(texture);
          wr.begin(7, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);
          started = true;
        }

        int x = camX + dx;
        int lut = rz | (dx + 16);
        double ox = RAIN_X[lut] * 0.5;
        double oz = RAIN_Z[lut] * 0.5;

        double distX = (x + 0.5) - vx;
        double distZ = (z + 0.5) - vz;
        float distNorm = MathHelper.sqrt_double(distX * distX + distZ * distZ) * (float) invR;
        float alpha = ((1.0f - distNorm * distNorm) * (snow ? 0.3f : 0.5f) + 0.5f) * strength * ta;
        if (alpha <= 0.005f) continue;

        int light = COL_LIGHT[idx];
        int skyLight;
        int blockLight;
        double uOff;
        double vOff;

        if (!snow) {
          skyLight = (light >> 16) & 65535;
          blockLight = light & 65535;
          int seed = (x * x * 3121 + x * 45238971 + z * z * 418711 + z * 13761) & 31;
          double jitter = ((seed * 1103515245 + 12345) & 0xFFFF) / 65536.0;
          uOff = 0.0;
          vOff = ((time + seed) % 32.0) / 32.0 * (3.0 + jitter);
        } else {
          int light3 = (light * 3 + 15728880) / 4;
          skyLight = (light3 >> 16) & 65535;
          blockLight = light3 & 65535;
          int h = (x * 3121 ^ z * 418711);
          double phase = (h & 0xFF) / 256.0;
          double swayX = MathHelper.sin((float) (time * 0.04 + phase * 6.2831853)) * 0.04;
          double swayY = MathHelper.cos((float) (time * 0.03 + phase * 6.2831853)) * 0.02;
          uOff = phase + swayX;
          vOff = snowDriftY + phase + swayY;
        }

        double x0 = x - ox + 0.5;
        double x1 = x + ox + 0.5;
        double z0 = z - oz + 0.5;
        double z1 = z + oz + 0.5;
        double vMin = minY * 0.25 + vOff;
        double vMax = maxY * 0.25 + vOff;

        wr.pos(x0, maxY, z0).tex(0.0 + uOff, vMax).color(tr, tg, tb, alpha).lightmap(skyLight, blockLight).endVertex();
        wr.pos(x1, maxY, z1).tex(1.0 + uOff, vMax).color(tr, tg, tb, alpha).lightmap(skyLight, blockLight).endVertex();
        wr.pos(x1, minY, z1).tex(1.0 + uOff, vMin).color(tr, tg, tb, alpha).lightmap(skyLight, blockLight).endVertex();
        wr.pos(x0, minY, z0).tex(0.0 + uOff, vMin).color(tr, tg, tb, alpha).lightmap(skyLight, blockLight).endVertex();
      }
    }

    if (started) {
      tess.draw();
    }
  }

  /** Lightweight rain ground-splash and ambient-sound tick replacement. */
  public static void tickParticles(Minecraft mc, int updateCount, WeatherModule m) {
    WorldClient world = mc.theWorld;
    Entity view = mc.getRenderViewEntity();
    if (world == null || view == null || world.provider.getHasNoSky()) return;

    int mode = m.modeCode();
    // Clear and Snow never spawn rain splashes or play rain sound
    if (mode == 1 || mode == 3) return;

    boolean doSplashes = m.splashes.get() && m.splashAmount.get() > 0f;
    boolean doSound = m.rainSound.get();
    if (!doSplashes && !doSound) return;

    float serverRain = mode == 0 ? WeatherModule.rawServerRain(world, 1.0f) : 1.0f;
    float strength = m.visualStrength(serverRain);
    if (strength <= 0.01f) return;

    int baseX = MathHelper.floor_double(view.posX);
    int baseY = MathHelper.floor_double(view.posY);
    int baseZ = MathHelper.floor_double(view.posZ);
    int radius = Math.min(10, m.effectiveRadius());
    int count = doSplashes ? Math.round(80.0f * strength * strength * (m.splashAmount.get() / 100.0f)) : (doSound ? 12 : 0);
    if (count <= 0) return;

    SPLASH_RNG.setSeed(updateCount * 312987231L);
    int soundSpots = 0;
    double soundX = 0.0, soundY = 0.0, soundZ = 0.0;

    for (int i = 0; i < count; i++) {
      int x = baseX + SPLASH_RNG.nextInt(radius * 2 + 1) - radius;
      int z = baseZ + SPLASH_RNG.nextInt(radius * 2 + 1) - radius;
      Chunk chunk = world.getChunkFromChunkCoords(x >> 4, z >> 4);
      if (chunk == null || chunk.isEmpty()) continue;

      if (mode == 0) {
        MUT_POS.set(x, baseY, z);
        BiomeGenBase biome = world.getBiomeGenForCoords(MUT_POS);
        if (!biome.canRain() || biome.getFloatTemperature(MUT_POS) < 0.15f) continue;
      }

      int topY = chunk.getHeightValue(x & 15, z & 15);
      if (topY <= 0 || topY > baseY + 10 || topY < baseY - 10) continue;

      MUT_POS.set(x, topY - 1, z);
      Block block = world.getBlockState(MUT_POS).getBlock();
      if (block.getMaterial() == Material.air) continue;

      double px = x + SPLASH_RNG.nextFloat();
      double py = (topY - 1) + block.getBlockBoundsMaxY() + 0.1;
      double pz = z + SPLASH_RNG.nextFloat();

      if (doSound && SPLASH_RNG.nextInt(++soundSpots) == 0) {
        soundX = px;
        soundY = py;
        soundZ = pz;
      }
      if (doSplashes) {
        EnumParticleTypes type = block.getMaterial() == Material.lava ? EnumParticleTypes.SMOKE_NORMAL : EnumParticleTypes.WATER_DROP;
        world.spawnParticle(type, px, py, pz, 0.0, 0.0, 0.0);
      }
    }

    if (doSound && soundSpots > 0 && SPLASH_RNG.nextInt(3) < rainSoundCounter++) {
      rainSoundCounter = 0;
      if (soundY > baseY + 1 && world.getChunkFromChunkCoords(baseX >> 4, baseZ >> 4).getHeightValue(baseX & 15, baseZ & 15) > baseY) {
        world.playSound(soundX, soundY, soundZ, "ambient.weather.rain", 0.1f, 0.5f, false);
      } else {
        world.playSound(soundX, soundY, soundZ, "ambient.weather.rain", 0.2f, 1.0f, false);
      }
    }
  }
}
