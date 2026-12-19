#!/usr/bin/env python3
"""Regression guard: raw Wesal session/preferences must not enter Android backups."""
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"

manifest = ET.parse(ROOT / "android/app/src/main/AndroidManifest.xml").getroot()
app = manifest.find("application")
assert app is not None, "Android manifest has no application element"
assert app.get(ANDROID_NS + "allowBackup") == "false", (
    "Raw app backup is enabled; SharedPreferences contain the session token "
    "and ECDH private key"
)

for filename in ("backup_rules.xml", "data_extraction_rules.xml"):
    doc = ET.parse(ROOT / "android/app/src/main/res/xml" / filename).getroot()
    includes = doc.findall(".//include")
    assert not any(
        item.get("domain") == "sharedpref" for item in includes
    ), f"{filename} includes raw SharedPreferences"
    # If a resource later adds an include scope, explicitly excluding the
    # entire shared-preferences domain remains a required invariant.
    excludes = doc.findall(".//exclude")
    assert any(
        item.get("domain") == "sharedpref" and item.get("path") == "."
        for item in excludes
    ), f"{filename} does not exclude all SharedPreferences"

# The supported encrypted portability path must remain present.
assert (ROOT / "android/app/src/main/java/com/wesal/chat/BackupManager.kt").is_file()
print("PASS: Android OS backup excludes raw preferences; in-app encrypted backup remains available")
