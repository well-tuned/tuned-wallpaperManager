# Tuned Wallpaper Manager — Liquid Glass Handover Guide

This companion guide documents how `well-tuned/tuned-wallpaperManager` pairs with `well-tuned/tuned-widgets` so all widgets share one unified Liquid Glass rendering pipeline.

Full widget-side guide: `WIDGET_LIQUID_GLASS_GUIDE.md` in `well-tuned/tuned-widgets`.

---

## 1. Core Architecture

- **Widgets (`tuned-widgets`) stay transparent** — they draw only foreground content (text, icons, vinyl disc, progress bar, clock digits, calendar grid) and leave `@id/tuned_blurred_bg` as a `1×1` transparent bitmap whenever live wallpaper glass is active.
- **Wallpaper app (`tuned-wallpaperManager`) draws the actual Liquid Glass panels** directly behind the transparent widgets using the exact screen bounds, corner radius, page index, and global glass parameters sent by `tuned-widgets`.

## 2. Current Implementation Status

- `well-tuned/tuned-widgets` (`v1.24.0`+) already sends the `com.tarek.tunedwallpaper.GLASS` broadcast via `SwipeGlass.java`.
- This repo (`v1.11.0`, restored from local `v1.7.0`) currently uses the legacy Canvas `TunedLiveWallpaperService.java` + `ACTION_WALLPAPER_OFFSET` and does **not** yet consume `com.tarek.tunedwallpaper.GLASS`.
- Both apps are built with the **same shared Tuned release signing key** via GitHub Actions (`release.yml`), which is required for the signature-protected `com.tarek.tunedwallpaper.SYNC` permission. See `RELEASE_SIGNING.md`.

## 3. Broadcast Contract to Implement (`com.tarek.tunedwallpaper.GLASS`)

When adding wallpaper-drawn Liquid Glass rendering to `TunedLiveWallpaperService`, register a receiver for:

- **Action:** `com.tarek.tunedwallpaper.GLASS`
- **Permission:** `com.tarek.tunedwallpaper.SYNC` (`signature` protectionLevel)

### Extras Sent by `tuned-widgets`

| Extra | Type | Meaning |
|---|---|---|
| `page` | `int` | Current launcher page index |
| `count` | `int` | Total launcher page count |
| `panels` | `int[]` | Stride-6 panel list: `[page, left, top, right, bottom, cornerRadius]` in screen px. Empty array clears all panels. |
| `blur` | `int` | Global blur radius |
| `bend` | `int` | Global refraction / bend |
| `dispersion` | `int` | Global chromatic dispersion |
| `tint` | `int` | Global tint amount |
| `frost` | `boolean` | `true` = frosted (`MATERIAL_REGULAR`), `false` = clear (`MATERIAL_CLEAR`) |
| `shade`, `lens`, `saturation`, `contrast`, `rim`, `angle`, `glow`, `width` | `int` (optional) | Extra optical controls when present |

### Fallback ContentProvider
Keep `content://com.tarek.tunedwallpaper.provider/current_wallpaper` available so `tuned-widgets` can render its fallback `ArtworkProcessor.createLiquidGlassCardBitmap(...)` whenever the live wallpaper isn't active or `SwipeGlass.draws(style)` returns `false`.
