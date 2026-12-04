package dev.cbui.feature.guiscale;

import dev.cbui.feature.FeatureModule;
import dev.cbui.feature.Features;
import dev.cbui.gui.LukaMainMenu;
import dev.cbui.gui.LukaPauseMenu;
import dev.cbui.gui.ModuleMenu;
import dev.cbui.hud.HudCache;
import dev.cbui.hud.Setting;
import dev.cbui.hud.TabCache;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.gui.inventory.GuiContainerCreative;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.renderer.GlStateManager;

/**
 * Custom GUI scale with per-screen and per-HUD-element overrides (e.g. resize only your Inventory, Containers, Chat,
 * Tab list, HUD/hotbar, or menus independently, including 4x–6x scales for high-resolution displays).
 */
public final class GuiScaleModule extends FeatureModule implements Features.Synced {
  /** Sentinel meaning "no override; fall back to the next level (global or vanilla)". */
  public static final int UNSET = -1;

  private static final String[] GLOBAL_CHOICES = {
    "Vanilla", "Auto", "1x (Small)", "2x (Normal)", "3x (Large)", "4x", "5x", "6x"
  };
  private static final String[] OVERRIDE_CHOICES = {
    "Default", "Auto", "1x (Small)", "2x (Normal)", "3x (Large)", "4x", "5x", "6x"
  };
  private static final String[] CONTAINER_CHOICES = {
    "Same as Inventory", "Default", "Auto", "1x (Small)", "2x (Normal)", "3x (Large)", "4x", "5x", "6x"
  };

  private static volatile GuiScaleModule instance;

  public final Setting.Choice globalScale = grouped("General", add(Setting.tip(
      new Setting.Choice("Global scale", "Vanilla", GLOBAL_CHOICES),
      "Overrides Minecraft's GUI scale everywhere unless a specific screen or HUD element below sets its own")));

  public final Setting.Choice inventoryScale = grouped("Screens", add(Setting.tip(
      new Setting.Choice("Inventory", "Default", OVERRIDE_CHOICES),
      "Scale for your player inventory and creative inventory")));
  public final Setting.Choice containerScale = grouped("Screens", add(Setting.tip(
      new Setting.Choice("Containers", "Same as Inventory", CONTAINER_CHOICES),
      "Scale for chests, crafting tables, furnaces, anvils, enchanting tables and other containers")));
  public final Setting.Choice menusScale = grouped("Screens", add(Setting.tip(
      new Setting.Choice("Pause & menus", "Default", OVERRIDE_CHOICES),
      "Scale for the pause menu, options, controls, video settings, multiplayer and other screens")));
  public final Setting.Choice mainMenuScale = grouped("Screens", add(Setting.tip(
      new Setting.Choice("Main menu", "Default", OVERRIDE_CHOICES),
      "Scale for the title screen")));
  public final Setting.Choice lukaMenuScale = grouped("Screens", add(Setting.tip(
      new Setting.Choice("Luka menu", "Default", OVERRIDE_CHOICES),
      "Scale for the Luka modules and settings menu (the HUD editor stays synced with your HUD scale)")));

  public final Setting.Choice hudScale = grouped("In-game HUD", add(Setting.tip(
      new Setting.Choice("HUD & hotbar", "Default", OVERRIDE_CHOICES),
      "Scale for the hotbar, crosshair, health/hunger bars, scoreboard, bossbar and Luka HUD boxes")));
  public final Setting.Choice chatScale = grouped("In-game HUD", add(Setting.tip(
      new Setting.Choice("Chat", "Default", OVERRIDE_CHOICES),
      "Scale for the chat messages box and the chat typing bar")));
  public final Setting.Choice tabListScale = grouped("In-game HUD", add(Setting.tip(
      new Setting.Choice("Tab list", "Default", OVERRIDE_CHOICES),
      "Scale for the player list overlay when holding Tab")));

  /** Zero-allocation stack of active scale overrides on the client thread. */
  private static final int[] SCALE_STACK = new int[16];
  private static int stackDepth;

  /** Tracks the last scale configuration applied so live changes resize open screens and invalidate HUD caches immediately. */
  private int lastConfigHash;
  private boolean hadConfigHash;

  /** Tracks the last scale/display size a GuiScreen was laid out at, preventing redundant initGui() calls. */
  private static GuiScreen lastLaidOutScreen;
  private static int lastLaidOutScale = UNSET;
  private static int lastLaidOutW;
  private static int lastLaidOutH;

  public GuiScaleModule() {
    super("GUI Scale", false);
    instance = this;
  }

  @Override public String category() { return "VISUALS"; }

  @Override public String searchWords() {
    return "gui scale size ui inventory container chest hotbar hud chat tablist tab menu screen small normal large auto";
  }

  public static GuiScaleModule active() {
    GuiScaleModule m = instance;
    if (m == null) m = Features.get(GuiScaleModule.class);
    return m != null && m.enabled() ? m : null;
  }

  public static boolean isActive() {
    return active() != null;
  }

  /** Converts a choice label to a Minecraft guiScale integer (0 = Auto, 1..6 = 1x..6x), or {@link #UNSET}. */
  public static int parseScale(String choice) {
    if (choice == null || choice.isEmpty()) return UNSET;
    if ("Auto".equals(choice)) return 0;
    if (choice.startsWith("1x")) return 1;
    if (choice.startsWith("2x")) return 2;
    if (choice.startsWith("3x")) return 3;
    if (choice.startsWith("4x")) return 4;
    if (choice.startsWith("5x")) return 5;
    if (choice.startsWith("6x")) return 6;
    return UNSET;
  }

  /** Returns the guiScale value {@link ScaledResolution} should use right now. */
  public static int activeGuiScale(int vanilla) {
    if (stackDepth > 0) {
      int top = SCALE_STACK[stackDepth - 1];
      return top >= 0 ? top : vanilla;
    }
    GuiScaleModule m = active();
    if (m == null) return vanilla;
    int g = parseScale(m.globalScale.get());
    return g >= 0 ? g : vanilla;
  }

  /** Resolves an override against the global scale and vanilla fallback. */
  static int resolve(int specific, int global, int vanilla) {
    if (specific >= 0) return specific;
    return global >= 0 ? global : vanilla;
  }

  public static int resolvedGlobalScale(int vanilla) {
    GuiScaleModule m = active();
    if (m == null) return vanilla;
    int g = parseScale(m.globalScale.get());
    return g >= 0 ? g : vanilla;
  }

  public static int resolvedHudScale(int vanilla) {
    GuiScaleModule m = active();
    if (m == null) return vanilla;
    return resolve(parseScale(m.hudScale.get()), parseScale(m.globalScale.get()), vanilla);
  }

  public static int resolvedChatScale(int vanilla) {
    GuiScaleModule m = active();
    if (m == null) return vanilla;
    return resolve(parseScale(m.chatScale.get()), parseScale(m.globalScale.get()), vanilla);
  }

  public static int resolvedTabListScale(int vanilla) {
    GuiScaleModule m = active();
    if (m == null) return vanilla;
    return resolve(parseScale(m.tabListScale.get()), parseScale(m.globalScale.get()), vanilla);
  }

  public static int resolvedScreenScale(GuiScreen screen, int vanilla) {
    GuiScaleModule m = active();
    if (m == null || screen == null) return vanilla;
    int global = parseScale(m.globalScale.get());
    if (screen instanceof GuiInventory || screen instanceof GuiContainerCreative) {
      return resolve(parseScale(m.inventoryScale.get()), global, vanilla);
    }
    if (screen instanceof GuiContainer) {
      String c = m.containerScale.get();
      int specific = "Same as Inventory".equals(c) ? parseScale(m.inventoryScale.get()) : parseScale(c);
      return resolve(specific, global, vanilla);
    }
    if (screen instanceof GuiChat) {
      return resolve(parseScale(m.chatScale.get()), global, vanilla);
    }
    if (screen instanceof GuiMainMenu || screen instanceof LukaMainMenu) {
      return resolve(parseScale(m.mainMenuScale.get()), global, vanilla);
    }
    if (isLukaMenu(screen)) {
      // Keep the HUD editor aligned 1:1 with the in-game HUD scale so dragging HUD boxes matches gameplay.
      if (screen instanceof ModuleMenu && ModuleMenu.hudEditorOpen()) {
        return resolve(parseScale(m.hudScale.get()), global, vanilla);
      }
      return resolve(parseScale(m.lukaMenuScale.get()), global, vanilla);
    }
    return resolve(parseScale(m.menusScale.get()), global, vanilla);
  }

  private static boolean isLukaMenu(GuiScreen screen) {
    if (screen instanceof LukaMainMenu || screen instanceof LukaPauseMenu) return false;
    Package pkg = screen.getClass().getPackage();
    return pkg != null && pkg.getName().startsWith("dev.cbui.gui");
  }

  public static void push(int scale) {
    if (stackDepth < SCALE_STACK.length) {
      SCALE_STACK[stackDepth++] = scale;
    }
  }

  public static void pop() {
    if (stackDepth > 0) {
      stackDepth--;
    }
  }

  public static void pushHud(Minecraft mc) {
    int vanilla = mc != null && mc.gameSettings != null ? mc.gameSettings.guiScale : 0;
    push(resolvedHudScale(vanilla));
  }

  public static void pushChat(Minecraft mc) {
    int vanilla = mc != null && mc.gameSettings != null ? mc.gameSettings.guiScale : 0;
    push(resolvedChatScale(vanilla));
  }

  public static void pushTabList(Minecraft mc) {
    int vanilla = mc != null && mc.gameSettings != null ? mc.gameSettings.guiScale : 0;
    push(resolvedTabListScale(vanilla));
  }

  public static void pushScreen(Minecraft mc, GuiScreen screen) {
    int vanilla = mc != null && mc.gameSettings != null ? mc.gameSettings.guiScale : 0;
    push(resolvedScreenScale(screen, vanilla));
  }

  /**
   * Records that {@code screen} was just laid out at the active scale, or re-runs {@code setWorldAndResolution} if its
   * effective scale changed since it was last laid out. Must be called while the screen's scale is pushed.
   */
  public static ScaledResolution ensureScreenLaidOut(Minecraft mc, GuiScreen screen) {
    ScaledResolution res = new ScaledResolution(mc);
    int sf = res.getScaleFactor();
    if (screen != lastLaidOutScreen || sf != lastLaidOutScale
        || mc.displayWidth != lastLaidOutW || mc.displayHeight != lastLaidOutH) {
      boolean sameScreenRescaled = (screen == lastLaidOutScreen)
          && (sf != lastLaidOutScale || mc.displayWidth != lastLaidOutW || mc.displayHeight != lastLaidOutH);
      lastLaidOutScreen = screen;
      lastLaidOutScale = sf;
      lastLaidOutW = mc.displayWidth;
      lastLaidOutH = mc.displayHeight;
      if (sameScreenRescaled) {
        screen.setWorldAndResolution(mc, res.getScaledWidth(), res.getScaledHeight());
      }
    }
    return res;
  }

  /** Notes that Minecraft itself just laid out {@code screen} at the currently pushed scale. */
  public static void markScreenLaidOut(Minecraft mc, GuiScreen screen, ScaledResolution res) {
    lastLaidOutScreen = screen;
    lastLaidOutScale = res != null ? res.getScaleFactor() : UNSET;
    lastLaidOutW = mc != null ? mc.displayWidth : 0;
    lastLaidOutH = mc != null ? mc.displayHeight : 0;
  }

  /** Sets the 2D GUI orthographic projection for {@code res} without clearing depth (matches EntityRenderer.setupOverlayRendering). */
  public static void applyOrtho(ScaledResolution res) {
    GlStateManager.matrixMode(5889);
    GlStateManager.loadIdentity();
    GlStateManager.ortho(0.0D, res.getScaledWidth_double(), res.getScaledHeight_double(), 0.0D, 1000.0D, 3000.0D);
    GlStateManager.matrixMode(5888);
    GlStateManager.loadIdentity();
    GlStateManager.translate(0.0F, 0.0F, -2000.0F);
  }

  @Override
  public void sync() {
    Minecraft mc = Minecraft.getMinecraft();
    if (mc == null || mc.gameSettings == null) return;
    int hash = configHash(mc);
    if (!hadConfigHash) {
      lastConfigHash = hash;
      hadConfigHash = true;
      return;
    }
    if (hash == lastConfigHash) return;
    lastConfigHash = hash;
    HudCache.dirty = true;
    TabCache.invalidate();
    if (mc.currentScreen != null) {
      pushScreen(mc, mc.currentScreen);
      try {
        ScaledResolution res = new ScaledResolution(mc);
        markScreenLaidOut(mc, mc.currentScreen, res);
        mc.currentScreen.setWorldAndResolution(mc, res.getScaledWidth(), res.getScaledHeight());
      } finally {
        pop();
      }
    }
  }

  private int configHash(Minecraft mc) {
    int h = enabled() ? 1 : 0;
    h = 31 * h + mc.gameSettings.guiScale;
    h = 31 * h + parseScale(globalScale.get());
    h = 31 * h + parseScale(inventoryScale.get());
    h = 31 * h + ("Same as Inventory".equals(containerScale.get()) ? 99 : parseScale(containerScale.get()));
    h = 31 * h + parseScale(menusScale.get());
    h = 31 * h + parseScale(mainMenuScale.get());
    h = 31 * h + parseScale(lukaMenuScale.get());
    h = 31 * h + parseScale(hudScale.get());
    h = 31 * h + parseScale(chatScale.get());
    h = 31 * h + parseScale(tabListScale.get());
    h = 31 * h + (ModuleMenu.hudEditorOpen() ? 1 : 0);
    return h;
  }

  /** Test helper: resets the scale stack between unit tests. */
  public static void resetStackForTest() {
    stackDepth = 0;
  }
}
