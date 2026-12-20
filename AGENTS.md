# Repository release instructions

This app and the other Tuned Android app share one production signing certificate.

- **Do not generate a new signing key or fall back to a local debug key.** The Wallpaper Manager's `com.tarek.tunedwallpaper.SYNC` permission is signature-protected; mismatched signatures break the shared Liquid Glass/Swipe integration and Android in-place upgrades.
- The shared key is stored in this repository's encrypted GitHub Actions secrets: `TUNED_RELEASE_KEYSTORE_B64` and `TUNED_RELEASE_STORE_PASSWORD`. Never commit keystores, passwords, or decrypted secret material.
- Expected release signer SHA-256: `58c20b8c0ce80e53a209612fedbb2a676915e41027a9489e0febc54f7e636e5b`. Check this fingerprint on every APK before publishing; the other app must match it.
- For releases, bump versionCode/versionName, review and merge changes, then manually dispatch **Signed Android release** or push the matching version tag. The workflow builds, checks the signature and uploads a signed APK artifact. Tag builds prepare a draft release (without overwriting existing releases); review before publishing. See RELEASE_SIGNING.md.
- If access to signing secrets or Actions fails, report the blocker; do not regenerate the key.
