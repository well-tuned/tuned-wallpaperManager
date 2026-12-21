#!/usr/bin/env bash
# Pure Android SDK alternative when the Maven Central/Gradle dependency service is unavailable.
# This project has no external runtime dependencies; fail closed if that stops being true.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Android SDK required}"
: "${TUNED_RELEASE_KEYSTORE_PATH:?Shared keystore required}"
: "${TUNED_RELEASE_STORE_PASSWORD:?Shared signing password required}"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
python3 - "$work" <<'PY'
import pathlib, re, sys, xml.etree.ElementTree as ET
src = pathlib.Path('app/build.gradle.kts').read_text()
block = re.search(r'(?s)dependencies\s*\{(.*?)\}', src)
if not block or re.sub(r'//[^\n]*|\s+', '', block[1]):
    raise SystemExit('SDK-only build requires no external dependencies')
def value(name, pattern):
    m = re.search(r'\b' + name + r'\s*=\s*' + pattern, src)
    if not m:
        raise SystemExit('Missing configuration: ' + name)
    return m[1]
namespace = value('namespace', r'"([^"]+)"')
package = value('applicationId', r'"([^"]+)"')
if namespace != package:
    raise SystemExit('SDK-only build requires namespace equal to applicationId')
out = pathlib.Path(sys.argv[1])
manifest = ET.parse('app/src/main/AndroidManifest.xml')
ET.register_namespace('android', 'http://schemas.android.com/apk/res/android')
manifest.getroot().set('package', package)
manifest.write(out / 'AndroidManifest.xml', encoding='utf-8', xml_declaration=True)
(out / 'config').write_text('\n'.join([
    value('compileSdk',r'(\d+)'), value('minSdk',r'(\d+)'), value('targetSdk',r'(\d+)'),
    value('versionCode',r'(\d+)'), value('versionName',r'"([0-9.]+)"')
])+'\n')
PY
mapfile -t cfg < "$work/config"
sdk_tools="$ANDROID_HOME/build-tools/35.0.0"
platform="$ANDROID_HOME/platforms/android-${cfg[0]}/android.jar"
mkdir -p "$work/generated" "$work/classes" "$work/dex" app/build/outputs/apk/release
"$sdk_tools/aapt2" compile --dir app/src/main/res -o "$work/resources.zip"
"$sdk_tools/aapt2" link -I "$platform" --manifest "$work/AndroidManifest.xml" \
    --java "$work/generated" --min-sdk-version "${cfg[1]}" --target-sdk-version "${cfg[2]}" \
    --version-code "${cfg[3]}" --version-name "${cfg[4]}" \
    -o "$work/unsigned.apk" "$work/resources.zip"
find app/src/main/java "$work/generated" -name '*.java' > "$work/java-sources"
javac -encoding UTF-8 -source 17 -target 17 -classpath "$platform" -d "$work/classes" @"$work/java-sources"
jar --create --file "$work/classes.jar" -C "$work/classes" .
"$sdk_tools/d8" --release --min-api "${cfg[1]}" --lib "$platform" --output "$work/dex" "$work/classes.jar"
(cd "$work/dex"; zip -q -0 "$work/unsigned.apk" classes*.dex)
"$sdk_tools/zipalign" -p -f 4 "$work/unsigned.apk" "$work/aligned.apk"
"$sdk_tools/apksigner" sign --ks "$TUNED_RELEASE_KEYSTORE_PATH" --ks-type PKCS12 \
    --ks-key-alias tuned-release --ks-pass env:TUNED_RELEASE_STORE_PASSWORD \
    --key-pass env:TUNED_RELEASE_STORE_PASSWORD --out app/build/outputs/apk/release/app-release.apk "$work/aligned.apk"
