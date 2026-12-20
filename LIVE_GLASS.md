# Live glass protocol v2
Tuned Widgets 1.22.0 sends page-relative bounds, optical controls, and optional PNG alpha masks for frameless clocks over the signature-protected GLASS broadcast. The photo wallpaper engine on Android 13+ draws refraction from the same centered wallpaper using RuntimeShader. It acknowledges only successfully posted hardware frames with GLASS_READY (matching sequence and accepted styles). Widgets otherwise retain local renderings. Launcher motion updates translate optical shapes and prompt a new bounds scan when settled.

Video mode uses a direct media surface and deliberately does not acknowledge live glass. Static widgets still have their own fallback. This protocol reuses the permanent shared release signing certificate, never a debug key.
