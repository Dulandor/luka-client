package dev.cbui.gui;

import dev.cbui.font.Fonts;
import dev.cbui.render.Draw;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;

/** Small shared widget primitives used by both module screens. */
public final class UiWidgets {
  public static final int RED = 0xFFE68BB2,
      GREEN = 0xFFF4A8C7,
      ACCENT = 0xFFF4A8C7,
      BLUSH = 0xFFFAD4E5,
      PANEL = 0xEB100C15,
      FIELD = 0xFF1A1421,
      MUTED = 0xFFA99DAA,
      BORDER = 0x26FFFFFF,
      BORDER_PINK = 0x6AF4A8C7;

  public static void button(
      String label, float x, float y, float w, float h, boolean hover, boolean active) {
    float r = Math.min(4f, h / 2f);
    Draw.rounded(x, y, x + w, y + h, r, active ? RED : hover ? 0xFF2B2235 : FIELD);
    Draw.roundedOutline(x, y, x + w, y + h, r, 1f, active ? 0x99FAD4E5 : hover ? BORDER_PINK : BORDER);
    Fonts.regular().drawCentered(label, x + w / 2, y + (h - 9) / 2, 0xFFFFFFFF);
  }

  public static void toggle(float x, float y, boolean on, boolean hover) {
    Draw.rounded(x, y, x + 28, y + 14, 7, on ? (hover ? GREEN : RED) : hover ? 0xFF362C40 : 0xFF251E2D);
    Draw.roundedOutline(x, y, x + 28, y + 14, 7, 1f, on ? 0x66FFFFFF : hover ? 0x52F4A8C7 : 0x26FFFFFF);
    Draw.rounded(on ? x + 15 : x + 2, y + 2, on ? x + 26 : x + 13, y + 12, 5, 0xFFFFFFFF);
  }

  // ---- dark frosted glass + pastel pink theme: smooth rounded borders, subtle top glass sheen ----

  /** A 1 px rectangular outline around (x,y)-(x2,y2). */
  public static void outline(float x, float y, float x2, float y2, int color) {
    Draw.rect(x, y, x2, y + 1, color);
    Draw.rect(x, y2 - 1, x2, y2, color);
    Draw.rect(x, y + 1, x + 1, y2 - 1, color);
    Draw.rect(x2 - 1, y + 1, x2, y2 - 1, color);
  }

  /** Frosted glass: dark translucent fill, smooth rounded hairline border, and a soft top-edge sheen. */
  public static void glass(float x, float y, float x2, float y2, float radius, int fill) {
    glass(x, y, x2, y2, radius, fill, BORDER);
  }

  /** Frosted glass with a custom rounded border colour. */
  public static void glass(float x, float y, float x2, float y2, float radius, int fill, int border) {
    Draw.rounded(x, y, x2, y2, radius, fill);
    Draw.roundedOutline(x, y, x2, y2, radius, 1f, border);
    float inset = Math.max(2f, radius);
    if (x2 - x > inset * 2 + 2)
      Draw.rect(x + inset, y, x2 - inset, y + 1, 0x2EFFF2F8);
  }

  /** A rounded frosted glass button: calm translucent surface that warms to pastel pink on hover or active state. */
  public static void glassButton(String label, float x, float y, float w, float h, boolean hover, boolean active, boolean bold) {
    float r = Math.min(4f, h / 2f);
    int fill = active
        ? (hover ? 0x9EE88FB5 : 0x7CD67CA3)
        : (hover ? 0x2EFAD4E5 : 0x16FFFFFF);
    int border = active
        ? (hover ? 0xD0FAD4E5 : 0x8CF4A8C7)
        : (hover ? 0x72F4A8C7 : 0x2CFFFFFF);
    Draw.rounded(x, y, x + w, y + h, r, fill);
    Draw.roundedOutline(x, y, x + w, y + h, r, 1f, border);
    if (label == null || label.isEmpty()) return;
    int text = hover || active ? 0xFFFFFFFF : 0xEBFAF2F6;
    if (bold) Fonts.bold().drawCentered(label, x + w / 2, y + (h - 9) / 2, text);
    else if (Fonts.regular().getStringWidth(label) > w - 6)
      // a label that would touch the edges ("ADD TO HUD" in half a card) uses the 8 pt face
      Fonts.regular(8f).drawCentered(label, x + w / 2, y + (h - 8) / 2, text);
    else Fonts.regular().drawCentered(label, x + w / 2, y + (h - 9) / 2, text);
  }

  public static void cbButton(
      String label, float x, float y, float w, float h, boolean hover, boolean active) {
    glassButton(label, x, y, w, h, hover, active, true);
  }

  public static void stateButton(
      String label, float x, float y, float w, float h, boolean on, boolean hover) {
    glassButton(label, x, y, w, h, hover, on, false);
  }

  public static void pill(
      String label, float x, float y, float w, float h, boolean active, boolean hover) {
    float r = h / 2f;
    Draw.rounded(x, y, x + w, y + h, r, active ? 0xBDD97FA6 : hover ? 0x2EFAD4E5 : 0x14FFFFFF);
    Draw.roundedOutline(x, y, x + w, y + h, r, 1f, active ? 0xA6FAD4E5 : hover ? 0x5CF4A8C7 : 0x22FFFFFF);
    Fonts.regular().drawCentered(label, x + w / 2, y + (h - 9) / 2f, active || hover ? 0xFFFFFFFF : MUTED);
  }

  public static void toggleSwitch(float x, float y, float w, float h, boolean on, boolean hover) {
    float r = h / 2f;
    Draw.rounded(x, y, x + w, y + h, r, on ? (hover ? GREEN : RED) : hover ? 0xFF342A3D : 0xFF231D2B);
    Draw.roundedOutline(x, y, x + w, y + h, r, 1f, on ? 0x78FFF0F6 : hover ? 0x52F4A8C7 : 0x28FFFFFF);
    float d = Math.max(6, h - 6);
    float kx = on ? x + w - d - 3 : x + 3;
    Draw.rounded(kx, y + 3, kx + d, y + 3 + d, d / 2f, 0xFFFFFFFF);
    String label = on ? "ON" : "OFF";
    float lw = Fonts.bold().getStringWidth(label);
    float zone = w - d - 6;
    float lx = on ? x + 3 + (zone - lw) / 2 : x + d + 3 + (zone - lw) / 2;
    Fonts.bold().drawString(label, lx, y + (h - 9) / 2, on ? 0xFFFFFFFF : 0xFFD8CED9);
  }

  public static void slider(float x, float y, float w, float progress, boolean hover) {
    progress = Math.max(0, Math.min(1, progress));
    Draw.rounded(x, y - .5f, x + w, y + 2.5f, 1.5f, hover ? 0xFF3F3349 : 0xFF2A2233);
    float fillW = Math.max(progress > 0 ? 3f : 0f, w * progress);
    if (fillW > 0) Draw.rounded(x, y - .5f, x + fillW, y + 2.5f, 1.5f, ACCENT);
    float cx = x + w * progress, cy = y + 1f;
    float outer = hover ? 4f : 3.4f;
    Draw.rounded(cx - outer, cy - outer, cx + outer, cy + outer, outer, hover ? BLUSH : ACCENT);
    Draw.rounded(cx - 1.8f, cy - 1.8f, cx + 1.8f, cy + 1.8f, 1.8f, 0xFFFFFFFF);
  }

  public static void choice(String value, float x, float y, float w, float h, boolean hover) {
    Draw.rounded(x, y, x + w, y + h, 4, hover ? 0xFF281F31 : FIELD);
    Draw.roundedOutline(x, y, x + w, y + h, 4, 1f, hover ? 0x6AF4A8C7 : 0x26FFFFFF);
    Fonts.bold().drawString("<", x + 5, y + 5, hover ? BLUSH : MUTED);
    Fonts.regular().drawCentered(value, x + w / 2, y + 5, 0xFFFFFFFF);
    Fonts.bold().drawString(">", x + w - 10, y + 5, hover ? BLUSH : MUTED);
  }

  public static void field(String value, float x, float y, float w, float h, boolean focused) {
    Draw.rounded(x, y, x + w, y + h, 4, focused ? 0xFF281F31 : FIELD);
    Draw.roundedOutline(x, y, x + w, y + h, 4, 1f, focused ? 0xB8F4A8C7 : 0x26FFFFFF);
    Fonts.regular().drawString(value, x + 5, y + 5, 0xFFFFFFFF);
  }

  /** Menu zoom (framebuffer pixels per menu pixel); set by the open menu screen. */
  public static float zoom = 1f;

  public static void beginClip(int x, int y, int w, int h) {
    int scale =
        new net.minecraft.client.gui.ScaledResolution(Minecraft.getMinecraft()).getScaleFactor();
    GL11.glEnable(GL11.GL_SCISSOR_TEST);
    GL11.glScissor(
        x * scale,
        Minecraft.getMinecraft().displayHeight - (y + h) * scale,
        Math.max(0, w * scale),
        Math.max(0, h * scale));
  }

  /** Clip in raw framebuffer pixels (the screen is laid out in pixels, like the original, not in GUI units). */
  public static void beginClipPx(int x, int y, int w, int h) {
    GL11.glEnable(GL11.GL_SCISSOR_TEST);
    // menu coordinates are zoomed pixels: convert to framebuffer pixels
    int zx = Math.round(x * zoom), zy = Math.round(y * zoom), zw = Math.round(w * zoom), zh = Math.round(h * zoom);
    GL11.glScissor(zx, Minecraft.getMinecraft().displayHeight - (zy + zh), Math.max(0, zw), Math.max(0, zh));
  }

  public static void endClip() {
    GL11.glDisable(GL11.GL_SCISSOR_TEST);
  }

  private UiWidgets() {}
}
