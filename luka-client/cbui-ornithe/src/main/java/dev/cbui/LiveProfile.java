package dev.cbui;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.Minecraft;

/**
 * Lightweight live telemetry profiler activated by {@code config/luka-live-profile} or {@code -Dluka.liveProfile=true}.
 * Zero per-frame heap allocations on the game thread; writes summaries and damage-tick windows to
 * {@code logs/luka-live-profile.log} on a background daemon thread.
 */
public final class LiveProfile {
  private static final int MAX_FRAMES = 16384;
  private static final int MAX_MODULES = 64;
  private static final int DMG_PRE = 32;
  private static final int DMG_POST = 96;
  private static final int DMG_TOTAL = DMG_PRE + DMG_POST;

  private static volatile boolean checked;
  private static volatile boolean active;

  // Game-thread state (zero allocation hot path)
  private static long lastFrameNs;
  private static long windowStartNs;
  private static int frameCount;
  private static final long[] frameDt = new long[MAX_FRAMES];
  private static final long[] frameTick = new long[MAX_FRAMES];
  private static final long[] frameWorld = new long[MAX_FRAMES];
  private static final long[] framePart = new long[MAX_FRAMES];
  private static final long[] frameHud = new long[MAX_FRAMES];
  private static final long[] frameGui = new long[MAX_FRAMES];
  private static final int[] frameFlags = new int[MAX_FRAMES]; // bit0=ptZero, bit1=hurt, bit2=hudPaint

  // Current frame accumulators
  private static long curTickNs, curWorldNs, curPartNs, curHudNs, curGuiNs;
  private static long tickStartNs, worldStartNs, partStartNs, hudStartNs, guiStartNs;
  private static boolean curHudPainted;
  private static float lastPartial = -1f;
  private static int zeroPartialFrames;
  private static float maxPartialJump;
  private static int tickCountInWindow;
  private static int hudPaintCountInWindow;
  private static int maxParticlesInWindow;
  private static int lastParticles;

  // Per-HUD-module timing (indexed by small dense id assigned once)
  private static final String[] modNames = new String[MAX_MODULES];
  private static final long[] modTotalNs = new long[MAX_MODULES];
  private static final long[] modMaxNs = new long[MAX_MODULES];
  private static final int[] modCalls = new int[MAX_MODULES];
  private static int modCount;

  // Damage-tick focus capture (pre-ring + post capture)
  private static int prevHurtTime;
  private static final long[] preDt = new long[DMG_PRE];
  private static final long[] preTick = new long[DMG_PRE];
  private static final long[] preWorld = new long[DMG_PRE];
  private static final long[] prePart = new long[DMG_PRE];
  private static final long[] preHud = new long[DMG_PRE];
  private static final float[] prePt = new float[DMG_PRE];
  private static int preHead;
  private static boolean dmgCapturing;
  private static int dmgPos;
  private static int dmgParticlesAtHit;
  private static long dmgStartWall;
  private static final long[] dmgDt = new long[DMG_TOTAL];
  private static final long[] dmgTick = new long[DMG_TOTAL];
  private static final long[] dmgWorld = new long[DMG_TOTAL];
  private static final long[] dmgPart = new long[DMG_TOTAL];
  private static final long[] dmgHud = new long[DMG_TOTAL];
  private static final float[] dmgPt = new float[DMG_TOTAL];

  private static final ConcurrentLinkedQueue<String> outQueue = new ConcurrentLinkedQueue<>();
  private static volatile boolean writerStarted;

  private LiveProfile() {}

  public static boolean enabled() {
    if (!checked) {
      checked = true;
      boolean on = "true".equalsIgnoreCase(System.getProperty("luka.liveProfile"));
      if (!on) {
        try {
          Minecraft mc = Minecraft.getMinecraft();
          if (mc != null && mc.mcDataDir != null) {
            on = new File(mc.mcDataDir, "config/luka-live-profile").exists();
          }
        } catch (Throwable ignored) {}
      }
      active = on;
      if (on) {
        StallLog.thresholdMs = 2.0;
        startWriter();
        enqueue("---- " + stamp() + " LiveProfile started (StallLog threshold=2.0ms) ----");
      }
    }
    return active;
  }

  private static void startWriter() {
    if (writerStarted) return;
    writerStarted = true;
    Thread t = new Thread(() -> {
      BufferedWriter w = null;
      try {
        File dir = new File(Minecraft.getMinecraft().mcDataDir, "logs");
        dir.mkdirs();
        File f = new File(dir, "luka-live-profile.log");
        w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f, true), StandardCharsets.UTF_8));
        while (true) {
          String line = outQueue.poll();
          if (line != null) {
            w.write(line);
            w.write('\n');
            while ((line = outQueue.poll()) != null) {
              w.write(line);
              w.write('\n');
            }
            w.flush();
          } else {
            Thread.sleep(100);
          }
        }
      } catch (Throwable ignored) {
      } finally {
        if (w != null) try { w.close(); } catch (Throwable ignored) {}
      }
    }, "luka-live-profile-writer");
    t.setDaemon(true);
    t.start();
  }

  private static void enqueue(String line) {
    if (outQueue.size() < 512) outQueue.add(line);
  }

  public static void frame() {
    if (!enabled()) return;
    long now = System.nanoTime();
    long prev = lastFrameNs;
    lastFrameNs = now;
    if (prev == 0L) {
      windowStartNs = now;
      return;
    }
    long dt = now - prev;
    if (dt <= 0L || dt > 1_000_000_000L) {
      resetCur();
      return;
    }

    float pt = dev.cbui.hud.HudManager.partialTicks();
    boolean ptZero = false;
    if (lastPartial >= 0f) {
      float dpt = pt - lastPartial;
      if (dpt < 0f) dpt += 1f; // crossed a tick boundary
      if (dpt == 0f) {
        ptZero = true;
        zeroPartialFrames++;
      } else if (dpt < 0.95f && dpt > maxPartialJump) {
        maxPartialJump = dpt;
      }
    }
    lastPartial = pt;

    int hurtNow = 0;
    boolean hitStarted = false;
    Minecraft mc = Minecraft.getMinecraft();
    if (mc != null && mc.thePlayer != null) {
      hurtNow = mc.thePlayer.hurtTime;
      if (hurtNow > prevHurtTime && hurtNow >= 8) {
        hitStarted = true;
      }
      prevHurtTime = hurtNow;
    } else {
      prevHurtTime = 0;
    }

    if (frameCount < MAX_FRAMES) {
      int i = frameCount++;
      frameDt[i] = dt;
      frameTick[i] = curTickNs;
      frameWorld[i] = curWorldNs;
      framePart[i] = curPartNs;
      frameHud[i] = curHudNs;
      frameGui[i] = curGuiNs;
      frameFlags[i] = (ptZero ? 1 : 0) | (hurtNow > 0 ? 2 : 0) | (curHudPainted ? 4 : 0);
    }

    // Damage-tick focus ring / capture
    if (hitStarted && !dmgCapturing) {
      dmgCapturing = true;
      dmgPos = 0;
      dmgParticlesAtHit = lastParticles;
      dmgStartWall = System.currentTimeMillis();
      for (int k = 0; k < DMG_PRE; k++) {
        int idx = (preHead + k) % DMG_PRE;
        dmgDt[dmgPos] = preDt[idx];
        dmgTick[dmgPos] = preTick[idx];
        dmgWorld[dmgPos] = preWorld[idx];
        dmgPart[dmgPos] = prePart[idx];
        dmgHud[dmgPos] = preHud[idx];
        dmgPt[dmgPos] = prePt[idx];
        dmgPos++;
      }
    }
    if (dmgCapturing) {
      dmgDt[dmgPos] = dt;
      dmgTick[dmgPos] = curTickNs;
      dmgWorld[dmgPos] = curWorldNs;
      dmgPart[dmgPos] = curPartNs;
      dmgHud[dmgPos] = curHudNs;
      dmgPt[dmgPos] = pt;
      dmgPos++;
      if (dmgPos >= DMG_TOTAL) {
        emitDamageWindow();
        dmgCapturing = false;
      }
    } else {
      preDt[preHead] = dt;
      preTick[preHead] = curTickNs;
      preWorld[preHead] = curWorldNs;
      prePart[preHead] = curPartNs;
      preHud[preHead] = curHudNs;
      prePt[preHead] = pt;
      preHead = (preHead + 1) % DMG_PRE;
    }

    resetCur();

    if (now - windowStartNs >= 2_000_000_000L && frameCount > 0) {
      emitWindow(now);
    }
  }

  private static void resetCur() {
    curTickNs = curWorldNs = curPartNs = curHudNs = curGuiNs = 0L;
    curHudPainted = false;
  }

  public static void tickBegin() {
    if (active) tickStartNs = System.nanoTime();
  }

  public static void tickEnd() {
    if (!active || tickStartNs == 0L) return;
    curTickNs += System.nanoTime() - tickStartNs;
    tickStartNs = 0L;
    tickCountInWindow++;
    try {
      Minecraft mc = Minecraft.getMinecraft();
      if (mc != null && mc.effectRenderer != null) {
        String s = mc.effectRenderer.getStatistics();
        if (s != null && !s.isEmpty()) {
          int p = Integer.parseInt(s.trim());
          lastParticles = p;
          if (p > maxParticlesInWindow) maxParticlesInWindow = p;
        }
      }
    } catch (Throwable ignored) {}
  }

  public static void worldBegin() { if (active) worldStartNs = System.nanoTime(); }
  public static void worldEnd() {
    if (!active || worldStartNs == 0L) return;
    curWorldNs += System.nanoTime() - worldStartNs;
    worldStartNs = 0L;
  }

  public static void particlesBegin() { if (active) partStartNs = System.nanoTime(); }
  public static void particlesEnd() {
    if (!active || partStartNs == 0L) return;
    curPartNs += System.nanoTime() - partStartNs;
    partStartNs = 0L;
  }

  public static void guiBegin() { if (active) guiStartNs = System.nanoTime(); }
  public static void guiEnd() {
    if (!active || guiStartNs == 0L) return;
    curGuiNs += System.nanoTime() - guiStartNs;
    guiStartNs = 0L;
  }

  public static void hudBegin() {
    if (!active) return;
    hudStartNs = System.nanoTime();
    curHudPainted = true;
    hudPaintCountInWindow++;
  }

  public static void hudEnd() {
    if (!active || hudStartNs == 0L) return;
    curHudNs += System.nanoTime() - hudStartNs;
    hudStartNs = 0L;
  }

  public static void recordModule(String name, long nanos) {
    if (!active) return;
    int id = -1;
    for (int i = 0; i < modCount; i++) {
      if (modNames[i] == name) { id = i; break; }
    }
    if (id < 0) {
      for (int i = 0; i < modCount; i++) {
        if (modNames[i].equals(name)) { id = i; break; }
      }
    }
    if (id < 0) {
      if (modCount >= MAX_MODULES) return;
      id = modCount++;
      modNames[id] = name;
    }
    modTotalNs[id] += nanos;
    if (nanos > modMaxNs[id]) modMaxNs[id] = nanos;
    modCalls[id]++;
  }

  private static void emitWindow(long now) {
    int n = frameCount;
    double spanSec = (now - windowStartNs) / 1e9;
    double fps = n / Math.max(0.001, spanSec);

    long[] sorted = Arrays.copyOf(frameDt, n);
    Arrays.sort(sorted);
    long p50 = sorted[n / 2];
    long p99 = sorted[Math.min(n - 1, (int) ((n - 1) * 0.99))];
    long p999 = sorted[Math.min(n - 1, (int) ((n - 1) * 0.999))];
    long maxDt = sorted[n - 1];

    long sumTick = 0, sumWorld = 0, sumPart = 0, sumHud = 0, sumGui = 0;
    long maxTick = 0, maxWorld = 0, maxPart = 0, maxHud = 0, maxGui = 0;
    int top0 = -1, top1 = -1, top2 = -1;
    for (int i = 0; i < n; i++) {
      sumTick += frameTick[i]; if (frameTick[i] > maxTick) maxTick = frameTick[i];
      sumWorld += frameWorld[i]; if (frameWorld[i] > maxWorld) maxWorld = frameWorld[i];
      sumPart += framePart[i]; if (framePart[i] > maxPart) maxPart = framePart[i];
      sumHud += frameHud[i]; if (frameHud[i] > maxHud) maxHud = frameHud[i];
      sumGui += frameGui[i]; if (frameGui[i] > maxGui) maxGui = frameGui[i];
      long d = frameDt[i];
      if (top0 < 0 || d > frameDt[top0]) { top2 = top1; top1 = top0; top0 = i; }
      else if (top1 < 0 || d > frameDt[top1]) { top2 = top1; top1 = i; }
      else if (top2 < 0 || d > frameDt[top2]) { top2 = i; }
    }

    // Top 3 HUD modules by total time
    int m0 = -1, m1 = -1, m2 = -1;
    for (int i = 0; i < modCount; i++) {
      if (modCalls[i] == 0) continue;
      long t = modTotalNs[i];
      if (m0 < 0 || t > modTotalNs[m0]) { m2 = m1; m1 = m0; m0 = i; }
      else if (m1 < 0 || t > modTotalNs[m1]) { m2 = m1; m1 = i; }
      else if (m2 < 0 || t > modTotalNs[m2]) { m2 = i; }
    }

    StringBuilder sb = new StringBuilder(384);
    sb.append(stamp()).append(String.format(Locale.ROOT,
        " WIN frames=%d fps=%.0f p50=%.2fms 1%%=%.0f 0.1%%=%.0f max=%.2fms | ptZero=%.1f%% maxPtJump=%.4f | ticks=%d particles=%d(max=%d) hudPaints=%d",
        n, fps, p50 / 1e6, 1e9 / Math.max(1L, p99), 1e9 / Math.max(1L, p999), maxDt / 1e6,
        zeroPartialFrames * 100.0 / n, maxPartialJump, tickCountInWindow, lastParticles, maxParticlesInWindow, hudPaintCountInWindow));
    sb.append(String.format(Locale.ROOT,
        " | us(avg/max): tick=%.0f/%.0f world=%.0f/%.0f part=%.0f/%.0f hud=%.0f/%.0f gui=%.0f/%.0f",
        sumTick / 1e3 / n, maxTick / 1e3, sumWorld / 1e3 / n, maxWorld / 1e3,
        sumPart / 1e3 / n, maxPart / 1e3, sumHud / 1e3 / n, maxHud / 1e3,
        sumGui / 1e3 / n, maxGui / 1e3));

    sb.append(" | topHud:");
    int[] topMods = {m0, m1, m2};
    for (int m : topMods) {
      if (m < 0) continue;
      sb.append(String.format(Locale.ROOT, " %s=%.1fus(max=%.0f,x%d)",
          modNames[m], modTotalNs[m] / 1e3 / Math.max(1, modCalls[m]), modMaxNs[m] / 1e3, modCalls[m]));
    }

    sb.append(" | top3:");
    int[] tops = {top0, top1, top2};
    for (int idx : tops) {
      if (idx < 0) continue;
      sb.append(String.format(Locale.ROOT, " [%.2fms:tk=%.2f,wd=%.2f,pt=%.2f,hd=%.2f,gu=%.2f,fl=%d]",
          frameDt[idx] / 1e6, frameTick[idx] / 1e6, frameWorld[idx] / 1e6,
          framePart[idx] / 1e6, frameHud[idx] / 1e6, frameGui[idx] / 1e6, frameFlags[idx]));
    }
    enqueue(sb.toString());

    // Reset window
    frameCount = 0;
    zeroPartialFrames = 0;
    maxPartialJump = 0f;
    tickCountInWindow = 0;
    hudPaintCountInWindow = 0;
    maxParticlesInWindow = lastParticles;
    for (int i = 0; i < modCount; i++) {
      modTotalNs[i] = 0L;
      modMaxNs[i] = 0L;
      modCalls[i] = 0;
    }
    windowStartNs = now;
  }

  private static void emitDamageWindow() {
    long maxPostDt = 0, maxPreDt = 0, maxPostTick = 0, maxPostWorld = 0, maxPostPart = 0, maxPostHud = 0;
    int zeroPtPost = 0;
    float maxJumpPost = 0f;
    for (int i = 0; i < DMG_PRE; i++) {
      if (dmgDt[i] > maxPreDt) maxPreDt = dmgDt[i];
    }
    for (int i = DMG_PRE; i < DMG_TOTAL; i++) {
      if (dmgDt[i] > maxPostDt) maxPostDt = dmgDt[i];
      if (dmgTick[i] > maxPostTick) maxPostTick = dmgTick[i];
      if (dmgWorld[i] > maxPostWorld) maxPostWorld = dmgWorld[i];
      if (dmgPart[i] > maxPostPart) maxPostPart = dmgPart[i];
      if (dmgHud[i] > maxPostHud) maxPostHud = dmgHud[i];
      float dpt = dmgPt[i] - dmgPt[i - 1];
      if (dpt < 0f) dpt += 1f;
      if (dpt == 0f) zeroPtPost++;
      else if (dpt < 0.95f && dpt > maxJumpPost) maxJumpPost = dpt;
    }
    StringBuilder sb = new StringBuilder(256);
    sb.append(new SimpleDateFormat("HH:mm:ss.SSS").format(new Date(dmgStartWall)));
    sb.append(String.format(Locale.ROOT,
        " DAMAGE_TICK particles=%d preMax=%.2fms postMax=%.2fms (tk=%.2f wd=%.2f pt=%.2f hd=%.2f) postPtZero=%d/%d maxPtJump=%.4f",
        dmgParticlesAtHit, maxPreDt / 1e6, maxPostDt / 1e6, maxPostTick / 1e6,
        maxPostWorld / 1e6, maxPostPart / 1e6, maxPostHud / 1e6, zeroPtPost, DMG_POST, maxJumpPost));
    // Log any post-damage frames > 1.5 ms
    sb.append(" spikes:");
    int shown = 0;
    for (int i = DMG_PRE; i < DMG_TOTAL && shown < 6; i++) {
      if (dmgDt[i] >= 1_500_000L) {
        sb.append(String.format(Locale.ROOT, " +%df:%.2fms(tk=%.2f,wd=%.2f,pt=%.2f,hd=%.2f)",
            i - DMG_PRE, dmgDt[i] / 1e6, dmgTick[i] / 1e6, dmgWorld[i] / 1e6, dmgPart[i] / 1e6, dmgHud[i] / 1e6));
        shown++;
      }
    }
    if (shown == 0) sb.append(" none>=1.5ms");
    enqueue(sb.toString());
  }

  private static String stamp() {
    return new SimpleDateFormat("HH:mm:ss.SSS").format(new Date());
  }
}
