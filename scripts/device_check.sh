#!/usr/bin/env bash
# Wesal — device check
#
# Run this on the computer the phone is connected to (USB debugging on).
# It installs the app, opens it, looks for crashes, and saves a few
# screenshots so a bug report always comes with pictures.
#
#   ./scripts/device_check.sh                 # uses the latest release
#   ./scripts/device_check.sh path/to.apk     # uses a local APK
#
# Everything it prints is meant to be pasted into the bug report.

set -uo pipefail

PKG="com.wesal.chat"
OUT="${OUT:-wesal-check-$(date +%Y%m%d-%H%M%S)}"
REPO_APK="${1:-}"

say() { printf '\n\033[1m== %s\033[0m\n' "$*"; }

# ---------------------------------------------------------------- adb
if ! command -v adb >/dev/null 2>&1; then
  echo "adb not found — install the Android platform-tools and put adb on your PATH." >&2
  exit 1
fi

adb start-server >/dev/null 2>&1 || true
DEVICES="$(adb devices | sed '1d' | awk '$2=="device" {print $1}')"
if [ -z "$DEVICES" ]; then
  echo "No phone found. Turn on USB debugging and plug the phone in." >&2
  adb devices >&2
  exit 1
fi
echo "Phone: $(echo "$DEVICES" | head -1)"

mkdir -p "$OUT"

# ---------------------------------------------------------------- apk
APK="$REPO_APK"
if [ -z "$APK" ]; then
  say "Downloading the latest release"
  URL="$(curl -fsSL https://api.github.com/repos/sgusjdhussh-droid/-/releases/latest \
    | grep -o '"browser_download_url": *"[^"]*\.apk"' | head -1 | cut -d'"' -f4)"
  if [ -z "$URL" ]; then
    echo "Could not read the latest release." >&2
    exit 1
  fi
  APK="$OUT/Wesal-latest.apk"
  curl -fL --retry 3 -o "$APK" "$URL" || { echo "The download failed." >&2; exit 1; }
  echo "APK: $URL"
fi

say "The digest of the APK"
if command -v sha256sum >/dev/null 2>&1; then
  sha256sum "$APK"
else
  shasum -a 256 "$APK"
fi

say "Installing (over the old build, the signature has to match)"
adb install -r "$APK" 2>&1 | tail -3

say "The version that is installed now"
adb shell dumpsys package "$PKG" 2>/dev/null | grep -E "versionName|versionCode|firstInstallTime|lastUpdateTime" | head -6

say "The signing certificate of the installed build"
adb shell dumpsys package "$PKG" 2>/dev/null | grep -i -A1 "signatures" | head -6

say "Opening the app"
adb logcat -c 2>/dev/null || true
adb shell am start -n "$PKG/.MainActivity" >/dev/null 2>&1
sleep 6

shot() {
  local name="$1"
  adb exec-out screencap -p > "$OUT/$name.png" 2>/dev/null \
    && echo "  saved $OUT/$name.png" || echo "  (no screenshot: $name)"
}

say "Screenshots"
shot "01-home"

say "The crash log (nothing here = no crash)"
CRASHES="$(adb logcat -d -v brief 2>/dev/null | grep -E "FATAL EXCEPTION|AndroidRuntime.*$PKG" | tail -20)"
if [ -z "$CRASHES" ]; then
  echo "  no crash in the log ✓"
else
  echo "$CRASHES"
fi

say "The errors of the app (warnings are fine)"
adb logcat -d -v brief 2>/dev/null | grep -E "^[EW]/" | grep "$PKG" | tail -25

say "What to do now (by hand, on the phone)"
cat <<'TXT'
  1. الإعدادات ⚙️ ← «🔎 فحص الجهاز» → انسخ النتيجة كاملة.
  2. افتح محادثة، ابعت صورة، وشوف شريط الرفع + زر ✕.
  3. دوس «الكاميرا» من منتقي الوسائط → المعاينة لازم تكون ملء الشاشة.
  4. اقفل التطبيق وخلّي حد يبعتلك رسالة → لازم تشوف شارة على الأيقونة.
  5. افتح محادثة أو الجروبات → «الجروبات» ليها شاشة لوحدها.
  6. اطفي النت → الشريط الأصفر على الرئيسية + المحادثات موجودة.
  7. من «الإعدادات» بدّل «الوضع الليلي» → الألوان بتتغير فورًا.
TXT

say "Done"
echo "The screenshots and the log are in: $OUT"
