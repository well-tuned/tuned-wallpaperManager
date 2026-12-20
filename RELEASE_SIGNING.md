# Shared Tuned Android release key

The release key is stored only in encrypted GitHub Actions repository secrets (not in source control). Both `well-tuned/tuned-widgets` and `well-tuned/tuned-wallpaperManager` have the same two secrets:

- `TUNED_RELEASE_KEYSTORE_B64`
- `TUNED_RELEASE_STORE_PASSWORD`

PKCS12 key alias: `tuned-release`
Expected certificate SHA-256: `58c20b8c0ce80e53a209612fedbb2a676915e41027a9489e0febc54f7e636e5b`

## Normal release workflow
1. Update the version in `app/build.gradle.kts` and merge the reviewed changes to main.
2. Run `gh workflow run release.yml --repo well-tuned/tuned-wallpaperManager --ref main` (or use the Actions UI). The workflow builds and verifies the APK; download the signed artifact from the completed run.
3. Verify with `apksigner verify --print-certs path/to/app.apk`. The certificate must match the fingerprint above, and package must be `com.tarek.tunedwallpaper`.
4. Publish the signed APK to the version's GitHub Release. Alternatively push the matching version tag to run the workflow and prepare a draft for review.

Do not replace or regenerate the shared key. GitHub does not expose the plaintext of its stored secrets; future agents can use the workflow to build signed releases without retrieving the private key. Release builds without secrets are unsigned and must not be distributed.

## Migration from the legacy debug-signed apps
Android rejects an in-place update signed by a different certificate. Users of the legacy builds must back up settings if available, uninstall **both** old apps, then install **both** new shared-key APKs and re-enable the live wallpaper, notification access, accessibility alignment and widgets as needed. A mixed old/new pair cannot share the signature-protected SYNC permission. Do not relax that protection to work around signing.
