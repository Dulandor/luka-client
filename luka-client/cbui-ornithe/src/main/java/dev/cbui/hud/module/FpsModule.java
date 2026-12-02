package dev.cbui.hud.module;

import dev.cbui.hud.Anchor;
import dev.cbui.hud.Setting;
import java.util.Arrays;
import java.util.Locale;
import net.minecraft.client.Minecraft;

public final class FpsModule extends ValueModule {
  private static final String TWO_LINES = "Two lines", ONE_LINE = "One line";
  private static final int RING_SIZE = 1024;
  private static final long MAX_VALID_FRAME_NS = 500_000_000L; // ignore >500ms stalls (loading/pause/resize)

  // Zero-allocation circular buffer of recent frame durations (nanoseconds), written once per frame from MinecraftMixin.
  private static final long[] frameDurations = new long[RING_SIZE];
  private static long lastFrameNs;
  private static int ringHead;
  private static int ringCount;
  private static final long[] scratch = new long[RING_SIZE];

  private final Setting.Toggle showFrameStats = grouped("Frame stats", add(new Setting.Toggle(
      "Show frame stats", false,
      "Show 1% low FPS, 0.1% low FPS, and worst frametime (ms) alongside your FPS")));
  private final Setting.Choice statsLayout = Setting.showWhen(
      grouped("Frame stats", add(Setting.tip(new Setting.Choice("Stats layout", TWO_LINES, TWO_LINES, ONE_LINE),
          "Two lines puts 1% / 0.1% lows and max frametime neatly below FPS; One line keeps everything on a single row"))),
      () -> showFrameStats.get());
  private final Setting.Toggle showMaxMs = Setting.showWhen(
      grouped("Frame stats", add(new Setting.Toggle("Show max frametime", true,
          "Include the worst recent frame spike in milliseconds (helps spot micro-stutters)"))),
      () -> showFrameStats.get());

  private String statsLine = "1% -- | 0.1% -- | --ms";
  private String mainLine = "144 FPS";
  private int statsTicks;
  private boolean lastStatsMode;

  public FpsModule() {
    super("FPS", true, Anchor.TOP_LEFT, 5, 5, "FPS", "144", new Range(1000, 1, 60, RED, 144, GREEN));
  }

  /** Called once per rendered frame from MinecraftMixin.runGameLoop (zero allocations). */
  public static void recordFrame() {
    long now = System.nanoTime();
    long prev = lastFrameNs;
    lastFrameNs = now;
    if (prev == 0L) return;
    long dt = now - prev;
    if (dt <= 0L || dt > MAX_VALID_FRAME_NS) return;
    frameDurations[ringHead] = dt;
    ringHead = (ringHead + 1) & (RING_SIZE - 1);
    if (ringCount < RING_SIZE) ringCount++;
  }

  private boolean isTwoLines() {
    return showFrameStats.get() && TWO_LINES.equals(statsLayout.get());
  }

  private String sampleSubLine() {
    return showMaxMs.get() ? "1% 128 | 0.1% 110 | 8.2ms" : "1% 128 | 0.1% 110";
  }

  @Override public void tick() {
    // in a SubFrame replay or render: the frame rate the player had when it was recorded, not the replay's drawing speed
    int recorded = replayFps();
    int fps = recorded >= 0 ? recorded : Minecraft.getDebugFPS();
    boolean statsOn = showFrameStats.get() && recorded < 0;
    if (statsOn && (++statsTicks >= 8 || !lastStatsMode)) {
      statsTicks = 0;
      computeStats();
    }
    lastStatsMode = statsOn;
    mainLine = fps + " FPS";
    if (statsOn && ONE_LINE.equals(statsLayout.get())) {
      sampleValue(showMaxMs.get() ? "144 FPS  1% 128  0.1% 110  8.2ms" : "144 FPS  1% 128  0.1% 110");
      value(fps, mainLine + "  " + statsLine.replace(" | ", "  "));
    } else {
      sampleValue("144");
      value(fps);
      if (isTwoLines()) {
        float w = Math.max(Math.max(textWidth(mainLine), textWidth("144 FPS")),
            Math.max(textWidth(statsLine), textWidth(sampleSubLine())));
        size(w, linesHeight(2));
      }
    }
  }

  private void computeStats() {
    int n = ringCount;
    if (n < 10) {
      statsLine = showMaxMs.get() ? "1% -- | 0.1% -- | --ms" : "1% -- | 0.1% --";
      return;
    }
    // Collect trailing samples covering up to ~2 seconds (max RING_SIZE frames)
    long windowNs = 0L;
    int take = 0;
    int idx = (ringHead - 1) & (RING_SIZE - 1);
    while (take < n && windowNs < 2_000_000_000L) {
      long dt = frameDurations[idx];
      scratch[take++] = dt;
      windowNs += dt;
      idx = (idx - 1) & (RING_SIZE - 1);
    }
    if (take < 5) return;
    Arrays.sort(scratch, 0, take);
    // 1% low = 99th percentile slowest frame time; 0.1% low = 99.9th percentile slowest frame time
    long p99Ns = scratch[Math.min(take - 1, (int) Math.floor((take - 1) * 0.99))];
    long p999Ns = scratch[Math.min(take - 1, (int) Math.floor((take - 1) * 0.999))];
    long maxNs = scratch[take - 1];
    int low1 = (int) Math.round(1_000_000_000.0 / Math.max(1L, p99Ns));
    int low01 = (int) Math.round(1_000_000_000.0 / Math.max(1L, p999Ns));
    if (showMaxMs.get()) {
      double maxMs = maxNs / 1_000_000.0;
      statsLine = String.format(Locale.ROOT, "1%% %d | 0.1%% %d | %.1fms", low1, low01, maxMs);
    } else {
      statsLine = "1% " + low1 + " | 0.1% " + low01;
    }
  }

  @Override protected void draw(float partialTicks, boolean editor) {
    if (!isTwoLines()) {
      super.draw(partialTicks, editor);
      return;
    }
    String top = editor ? "144 FPS" : mainLine;
    String sub = editor ? sampleSubLine() : statsLine;
    float topW = textWidth(top);
    float subW = textWidth(sub);
    float sampleW = Math.max(textWidth("144 FPS"), textWidth(sampleSubLine()));
    float boxW = Math.max(Math.max(topW, subW), sampleW);
    size(boxW, linesHeight(2));
    int mainColor = labelColor();
    int subColor = ((mainColor >>> 24) << 24) | 0xE6D5DF;
    text(top, (contentWidth() - topW) / 2f, 0, mainColor);
    text(sub, (contentWidth() - subW) / 2f, lineStep(), subColor);
  }

  private static java.lang.reflect.Method replayFps;
  private static boolean looked;

  private static int replayFps() {
    if (!looked) {
      looked = true;
      try { replayFps = Class.forName("dev.subframe.SubFrameMod").getMethod("replayFps"); } catch (Throwable noSubFrame) { }
    }
    if (replayFps == null) return -1;
    try { return (Integer) replayFps.invoke(null); } catch (Throwable e) { return -1; }
  }
}
