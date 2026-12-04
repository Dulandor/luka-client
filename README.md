# Luka Client (macOS Apple Silicon Port)

Native Apple Silicon (`arm64`, `-mcpu=apple-m1`) port of [luka-client](https://github.com/lukalul/luka-client) + [luka-vulkan](https://github.com/lukalul/luka-vulkan) (Minecraft 1.8.9) with MoltenVK rendering optimizations, UI/HUD refinements, and self-contained macOS `.app` / `.pkg` packaging.

## Repository Layout

- `luka-client/` — Launcher, macOS bundle/launch scripts (`luka-launcher/macos/`), `cbui-ornithe` (HUD/GUI modules), `subframe-ornithe` (Replay/clip recording & rendering), and client mods.
- `luka-vulkan/` — Astatine native Vulkan/MoltenVK renderer (`mc1.8.9/native/`) and Minecraft 1.8.9 integration.

## Key Apple Silicon Improvements

- **Dual-Queue Hardware-VSync `MailboxPresenter` (`presentQ=1`):** Renders uncapped on `device.queue` (`MTLCommandQueue #0`) into a 7-image concurrent ring while a dedicated `astatine-present` thread drives `CAMetalLayer` in hardware `FIFO` (`displaySyncEnabled = YES`) on `device.presentQueue` (`MTLCommandQueue #1`) synced via a Vulkan 1.2 timeline semaphore.
- **Single-Pass MoltenVK Rendering:** In-pass clears (`inPassClears=on`, `clearClobbersBindings=on`), bindless textures, and `multiDrawIndirect` enabled by default.
- **Replay & Clip Rendering Fixes:** Fixed `mipLevels` clamping crash during SubFrame clip rendering, fixed replay seeking glitches and audio loop spam, and added a Render Output Folder picker in the Replay overview screen.
- **UI & HUD Refinements:** Dark Frosted Glass + Pastel Pink styling across modules and main menu, FPS module `1%` / `0.1%` low stats toggle, Keystrokes mouse-only mode, per-axis `Show X` / `Show Y` / `Show Z` toggles in Coordinates, draggable launcher window, and high-resolution macOS squircle app icon.

## Building on macOS (Apple Silicon)

Requires Xcode Command Line Tools, CMake, Vulkan SDK / MoltenVK (`brew install molten-vk vulkan-loader`), and ARM64 JDK 21+.

```sh
# 1. Build native MoltenVK renderer (libastatine.dylib) and remap Astatine jar
cd luka-vulkan/mc1.8.9
./gradlew remapJar

# 2. Build patched client mods
cd ../../luka-client/cbui-ornithe && ./gradlew remapJar
cd ../subframe-ornithe && ./gradlew remapJar

# 3. Assemble self-contained, ad-hoc signed Luka.app (add --pkg for .pkg installer, --install for /Applications)
cd ../..
bash luka-client/luka-launcher/macos/build-macos.sh --pkg
# Output: luka-macos-dist/Luka.app and luka-macos-dist/Luka-1.9.1-macos-arm64.pkg
```
