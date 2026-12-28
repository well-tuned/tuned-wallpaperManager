# Tuned Wallpaper Manager

A lightweight companion live wallpaper app for Android that powers **true real-time Liquid Glass** behind **[Tuned Widgets](https://github.com/well-tuned/tuned-widgets)**.

Instead of baking static blur into every widget, Tuned Wallpaper Manager keeps the widgets transparent and draws blurred, refracted, rim-lit glass panels directly on the live wallpaper surface — sliding smoothly in lockstep as you swipe across home screen pages (including the Google Discover `-1` feed).

## Screenshots

| App Controls | Live Liquid Glass on Home Screen |
| :---: | :---: |
| <img src="docs/screenshots/app-main.png" width="280" alt="Tuned Wallpaper Manager app controls" /> | <img src="docs/screenshots/home-liquid-glass.png" width="280" alt="Live Liquid Glass panels rendered behind Tuned Widgets" /> |

## Features

- **Flexible Wallpaper Sources:**
  - **Folder Rotation:** Pick any folder of images and automatically rotate on a schedule with optional random order and a live countdown timer.
  - **Single Image:** Pin one centered photo wallpaper.
  - **Video Wallpaper:** Support for muted looping video backgrounds.
- **Live Liquid Glass Surface (`GlassSurface`):**
  - Renders rounded-card, pill, and frameless clock digit mask panels using an AGSL `RuntimeShader` (Android 13+).
  - Applies live blur, refraction, chromatic dispersion, saturation, contrast, tint, rim light, soft glow, and per-clock opacity synced from Tuned Widgets.
  - Moves floating glass panels smoothly with launcher swipes — including slow drags, cancellations, and rightward swipes into Google Discover.
- **One-Tap Static Mode:** Easily switch back with **Disable Live Wallpaper (Back to Static)** whenever you want.
- **Wallpaper Provider & In-App Updater:** Shares the current wallpaper snapshot securely with Tuned Widgets for fallback rendering and previews, and includes a built-in GitHub Releases updater.
- **Pure Android SDK:** Zero external runtime dependencies and a tiny APK footprint.

## Setup

1. Install **both** `tuned-wallpaperManager` and [`tuned-widgets`](https://github.com/well-tuned/tuned-widgets) from GitHub Releases. Both are signed with the same shared release key to allow the signature-protected `com.tarek.tunedwallpaper.SYNC` broadcast permission.
2. Pick a wallpaper folder, single image, or video and apply it as your live wallpaper.
3. Open **Tuned Widgets** to customize your widgets and Liquid Glass optics — changes sync instantly.

> **Tip for Xiaomi / HyperOS users:** Enable **Autostart** and set **Battery saver → No restrictions** for both apps to keep live wallpaper sync and rotation reliable.

## Documentation

- [Liquid Glass Companion Handover Guide](WIDGET_LIQUID_GLASS_GUIDE.md)
- [Release Signing & CI Workflow](RELEASE_SIGNING.md)
