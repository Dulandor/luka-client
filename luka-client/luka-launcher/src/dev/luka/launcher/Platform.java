package dev.luka.launcher;

import java.io.File;
import java.util.Locale;

/**
 * The operating system the launcher runs on, and the file names that differ between Windows and Linux.
 * Everything else in the launcher asks here instead of assuming Windows. On Windows every answer is what the
 * launcher always used, so Windows installs are unchanged.
 */
final class Platform {
  private Platform() {}

  /** The system's name; -Dluka.os=linux|windows overrides it (tests only). */
  private static String os() {
    return System.getProperty("luka.os", System.getProperty("os.name", "")).toLowerCase(Locale.ROOT);
  }

  static boolean windows() { return os().contains("win"); }

  static boolean linux() { return os().contains("linux"); }

  static boolean macos() { return os().contains("mac") || os().contains("darwin"); }

  static boolean arm64() {
    String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
    return arch.equals("aarch64") || arch.equals("arm64");
  }

  /** The key of this system in the update list's per-system Java map. */
  static String id() {
    if (windows()) return "windows-x64";
    if (linux()) return arm64() ? "linux-arm64" : "linux-x64";
    if (macos()) return arm64() ? "macos-arm64" : "macos-x64";
    return "other";
  }

  /** Mojang's name for this system in library rules. */
  static String ruleName() { return windows() ? "windows" : linux() ? "linux" : "osx"; }

  /** The name Adoptium uses for this system. */
  static String vendorOs() { return windows() ? "windows" : macos() ? "mac" : "linux"; }

  /** The name Corretto uses for this system. */
  static String correttoOs() { return windows() ? "windows" : macos() ? "macos" : "linux"; }

  /** The CPU architecture Adoptium and Corretto use for this system. */
  static String vendorArch() { return arm64() ? "aarch64" : "x64"; }

  /** The archive Java runtimes come in on this system. */
  static String runtimeArchive() { return windows() ? "zip" : "tar.gz"; }

  /** The Java that starts without a console window (Windows) or the only one there is (Linux/macOS). */
  static String javaw() { return windows() ? "javaw.exe" : "java"; }

  /** The Java used for version checks. */
  static String javaCli() { return windows() ? "java.exe" : "java"; }

  static File javaw(File runtime) { return javaBin(runtime, javaw()); }

  static File javaCli(File runtime) { return javaBin(runtime, javaCli()); }

  private static File javaBin(File runtime, String binary) {
    File direct = new File(runtime, "bin/" + binary);
    if (direct.isFile() || !macos()) return direct;
    File bundle = new File(runtime, "Contents/Home/bin/" + binary);
    return bundle.isFile() ? bundle : direct;
  }

  /** The classifier of LWJGL 2's and jinput's native jars. */
  static String nativesClassifier() { return "natives-" + (windows() ? "windows" : macos() ? "osx" : "linux"); }

  /** Directory containing bundled macOS Vulkan loader + MoltenVK ICD inside Luka.app, or null. */
  static File bundledVulkanDir() {
    if (!macos()) return null;
    String prop = System.getProperty("luka.vulkan.dir");
    if (prop != null && !prop.isEmpty()) {
      File f = new File(prop);
      if (f.isDirectory()) return f;
    }
    String app = System.getProperty("luka.app");
    if (app != null && !app.isEmpty()) {
      File f = new File(app, "vulkan");
      if (f.isDirectory()) return f;
    }
    return null;
  }

  /** Directory containing macOS ARM64 local mod/renderer overrides, or null. */
  static File macosOverridesDir() {
    if (!macos()) return null;
    String prop = System.getProperty("luka.overrides");
    if (prop != null && !prop.isEmpty()) {
      File f = new File(prop);
      if (f.isDirectory()) return f;
    }
    String app = System.getProperty("luka.app");
    if (app != null && !app.isEmpty()) {
      File f = new File(app, "macos-overrides");
      if (f.isDirectory()) return f;
    }
    return null;
  }
}
