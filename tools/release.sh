#!/usr/bin/env bash
# Publish a new version of the Safe Keeping app so phones update themselves.
#   1. Raise android:versionCode (by 1) and android:versionName in android/AndroidManifest.xml.
#   2. KEYSTORE=... KS_PASS=... tools/release.sh "What changed, in one or two plain sentences"
#   3. git add -A && git commit && git push   (phones check updates/latest.json about twice a day)
# Screen-only changes don't need this: republish web/app.html to the artifact and the app shows them next time it opens.
set -euo pipefail
cd "$(dirname "$0")/.."
NOTES=${1:?say what changed}
CODE=$(sed -n 's/.*android:versionCode="\([0-9]*\)".*/\1/p' android/AndroidManifest.xml)
NAME=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' android/AndroidManifest.xml)
OLD=$(python3 -c "import json;print(json.load(open('updates/latest.json'))['versionCode'])" 2>/dev/null || echo 0)
[ "$CODE" -gt "$OLD" ] || { echo "versionCode $CODE must be higher than the published $OLD"; exit 1; }
android/build-apk.sh
cp "android/build/safe-keeping-$NAME.apk" "updates/safe-keeping-$NAME.apk"
python3 - "$CODE" "$NAME" "$NOTES" <<'PY'
import hashlib, json, os, sys
code, name, notes = int(sys.argv[1]), sys.argv[2], sys.argv[3]
apk = f"updates/safe-keeping-{name}.apk"
data = open(apk, "rb").read()
json.dump({"versionCode": code, "versionName": name,
           "apk": f"https://raw.githubusercontent.com/oogiemudia/safe_keeping/main/{apk}",
           "sha256": hashlib.sha256(data).hexdigest(), "size": len(data), "minSdk": 24, "notes": notes},
          open("updates/latest.json", "w"), indent=2)
print(open("updates/latest.json").read())
PY
# keep the last 3 APKs in the repo
ls -1t updates/safe-keeping-*.apk | tail -n +4 | xargs -r git rm -q --cached --ignore-unmatch 2>/dev/null || true
ls -1t updates/safe-keeping-*.apk | tail -n +4 | xargs -r rm -f
echo "Ready: commit and push updates/ to publish $NAME"
