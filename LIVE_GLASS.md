# Live glass protocol v2
Tuned Widgets 1.22.0 sends page-relative bounds, optical controls, and optional PNG alpha masks for frameless clocks over the signature-protected GLASS broadcast. The photo wallpaper engine on Android 13+ draws refraction from the same centered wallpaper using RuntimeShader. It acknowledges only successfully posted hardware frames with GLASS_READY (matching sequence and accepted styles). Widgets otherwise retain local renderings. Launcher motion updates translate optical shapes and prompt a new bounds scan when settled.

Video mode uses a direct media surface and deliberately does not acknowledge live glass. Static widgets still have their own fallback. This protocol reuses the permanent shared release signing certificate, never a debug key.

## 1.10.1 swipe hotfix
Use the launcher's actual wallpaper offset when it changes; retain touch displacement as a fallback for centered-wallpaper launchers. Duplicate offsets do not restart a swipe; the final travel survives until the widget-side page synchronization. Rescan on engine visibility/surface recovery. Prefer a consistent hardware Canvas from the initial photo frame, and use a Canvas optical lens fallback (including glyph alpha masks) when the RuntimeShader/hardware path fails. The fallback is an approximation, not the full AGSL dispersion effect. The coordinate math is covered by a JVM regression test.
