package dev.cbui.hud.module;

import dev.cbui.hud.AbstractHudModule;
import dev.cbui.hud.Anchor;
import dev.cbui.hud.Setting;
import net.minecraft.util.MathHelper;

/**
 * Position readout. Horizontal is the one-line "(x, y, z)"; vertical stacks X / Y / Z, shows the compass facing, and marks
 * each axis with + or - for the way that coordinate changes when you walk (or look up/down for Y) the way you are facing.
 */
public final class CoordinatesModule extends AbstractHudModule {
  private static final String[] COMPASS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
  private static final int UP = 0xFF55FF55, DOWN = 0xFFFF6666;

  private final Setting.Choice layout = grouped("Display", add(Setting.tip(new Setting.Choice("Layout", "Horizontal", "Horizontal", "Vertical"), "One line (x, y, z) or stacked lines with a compass")));
  private final Setting.Toggle showX = grouped("Display", add(new Setting.Toggle("Show X", true, "Display the X coordinate")));
  private final Setting.Toggle showY = grouped("Display", add(new Setting.Toggle("Show Y", true, "Display the Y coordinate")));
  private final Setting.Toggle showZ = grouped("Display", add(new Setting.Toggle("Show Z", true, "Display the Z coordinate")));
  private final Setting.Toggle facing = grouped("Display", add(new Setting.Toggle("Show facing", true, "Compass letter under the coordinates (vertical layout)")));
  private final Setting.Toggle trend = grouped("Display", add(new Setting.Toggle("Show +/- trend", true, "A + or - after each axis: does that number go up or down if you walk the way you are facing")));

  private int x, y, z;
  private int dirX, dirY, dirZ; // -1, 0, +1
  private int compass;
  private String line = "";

  public CoordinatesModule() { super("Coordinates", false, Anchor.TOP_LEFT, 5, 27, 90, 11); }

  private boolean vertical() { return "Vertical".equals(layout.get()); }

  private String formatHorizontal(int px, int py, int pz, boolean editor) {
    boolean sx = showX.get(), sy = showY.get(), sz = showZ.get();
    if (sx && sy && sz) return "(" + px + ", " + py + ", " + pz + ")";
    if (!sx && !sy && !sz) return editor ? "Coords" : "";
    StringBuilder sb = new StringBuilder(24);
    if (sx) sb.append("X: ").append(px);
    if (sy) {
      if (sb.length() > 0) sb.append(", ");
      sb.append("Y: ").append(py);
    }
    if (sz) {
      if (sb.length() > 0) sb.append(", ");
      sb.append("Z: ").append(pz);
    }
    return sb.toString();
  }

  private int verticalRows() {
    int rows = (showX.get() ? 1 : 0) + (showY.get() ? 1 : 0) + (showZ.get() ? 1 : 0) + (facing.get() ? 1 : 0);
    return rows;
  }

  @Override public void tick() {
    if (mc.thePlayer != null) {
      x = MathHelper.floor_double(mc.thePlayer.posX);
      y = MathHelper.floor_double(mc.thePlayer.getEntityBoundingBox().minY);
      z = MathHelper.floor_double(mc.thePlayer.posZ);
      double yaw = Math.toRadians(mc.thePlayer.rotationYaw), pitch = Math.toRadians(mc.thePlayer.rotationPitch);
      double fx = -Math.sin(yaw) * Math.cos(pitch), fz = Math.cos(yaw) * Math.cos(pitch), fy = -Math.sin(pitch);
      dirX = sign(fx);
      dirZ = sign(fz);
      dirY = sign(fy);
      double deg = (MathHelper.wrapAngleTo180_double(mc.thePlayer.rotationYaw) + 180 + 22.5) % 360;
      compass = (int) (deg / 45) % 8;
    }
    if (!vertical()) {
      String s = formatHorizontal(x, y, z, false);
      if (!s.equals(line)) line = s;
      String sample = s.isEmpty() ? formatHorizontal(-1200, 64, 1200, true) : s;
      size(Math.max(16, textWidth(sample)), lineHeight());
      return;
    }
    int rows = verticalRows();
    int w = 0;
    boolean hasAxis = showX.get() || showY.get() || showZ.get();
    if (hasAxis) w = Math.max(w, textWidth(trend.get() ? "X: -1200 +" : "X: -1200"));
    if (facing.get()) w = Math.max(w, textWidth("SW"));
    if (rows == 0) w = textWidth("Coords");
    size(Math.max(16, w), linesHeight(Math.max(1, rows)));
  }

  private static int sign(double v) { return v > 0.35 ? 1 : v < -0.35 ? -1 : 0; }

  @Override protected void draw(float partialTicks, boolean editor) {
    if (!vertical()) {
      String text = editor ? formatHorizontal(-1200, 64, 1200, true) : line;
      if (!text.isEmpty()) text(text, 0, 0, textColor.get());
      return;
    }
    int step = lineStep();
    int row = 0;
    if (showX.get()) axis("X", editor ? -1200 : x, editor ? 1 : dirX, step * row++);
    if (showY.get()) axis("Y", editor ? 64 : y, editor ? 0 : dirY, step * row++);
    if (showZ.get()) axis("Z", editor ? 1200 : z, editor ? -1 : dirZ, step * row++);
    if (facing.get()) text(editor ? "N" : COMPASS[compass], 0, step * row++, textColor.get());
    if (row == 0 && editor) text("Coords", 0, 0, textColor.get());
  }

  private void axis(String name, int value, int dir, int yPos) {
    String s = name + ": " + value;
    text(s, 0, yPos, textColor.get());
    if (trend.get() && dir != 0) text(dir > 0 ? "+" : "-", textWidth(s) + textWidth(" "), yPos, dir > 0 ? UP : DOWN);
  }
}
