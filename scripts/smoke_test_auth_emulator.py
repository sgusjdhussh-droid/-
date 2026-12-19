#!/usr/bin/env python3
"""UI smoke test and screenshot capture for the Compose phone-auth screen on an emulator.

Never submits valid credentials or sends authentication traffic. ShareSheet is opened,
then dismissed; language, registration mode, country picker, text input, password visibility,
and invalid-phone validation are exercised locally.
"""
from __future__ import annotations
import os
import subprocess
import sys
import time
import traceback
import xml.etree.ElementTree as ET
from pathlib import Path

OUT = Path(os.environ.get("AUTH_SCREENSHOT_DIR", "artifacts/auth-emulator"))
OUT.mkdir(parents=True, exist_ok=True)


def _report_exception(exc_type, exc, tb):
    details = "".join(traceback.format_exception(exc_type, exc, tb))
    (OUT / "smoke-failure.txt").write_text(details, encoding="utf-8")
    summary = "".join(traceback.format_exception_only(exc_type, exc)).strip()
    print(f"::error title=Auth UI emulator smoke test::{summary}", flush=True)
    sys.__excepthook__(exc_type, exc, tb)


sys.excepthook = _report_exception


def adb(*args: str, check: bool = True, capture: bool = True) -> str:
    result = subprocess.run(["adb", *args], check=check, text=True,
                           stdout=subprocess.PIPE if capture else None,
                           stderr=subprocess.STDOUT if capture else None)
    return result.stdout or ""


def ui_tree() -> ET.Element:
    adb("shell", "uiautomator", "dump", "/sdcard/wesal-auth-ui.xml")
    local = OUT / "ui.xml"
    adb("pull", "/sdcard/wesal-auth-ui.xml", str(local))
    return ET.parse(local).getroot()


def nodes_with(root: ET.Element, needle: str) -> list[ET.Element]:
    needle = needle.casefold()
    return [node for node in root.iter("node")
            if any(needle in node.attrib.get(key, "").casefold()
                   for key in ("text", "content-desc", "hint"))]


def tap_node(root: ET.Element, needle: str, occurrence: int = 0, exact: bool = False) -> None:
    matches = nodes_with(root, needle)
    if exact:
        folded = needle.casefold()
        matches = [node for node in matches
                   if any(node.attrib.get(key, "").casefold() == folded
                          for key in ("text", "content-desc", "hint"))]
    if len(matches) <= occurrence:
        dump = " | ".join("/".join(n.attrib.get(k, "") for k in ("text", "content-desc", "hint"))
                          for n in root.iter("node"))
        raise AssertionError(f"UI element {needle!r} not found. Nodes: {dump[:4000]}")
    bounds = matches[occurrence].attrib.get("bounds", "")
    try:
        left_top, right_bottom = bounds.split("][")
        x1, y1 = map(int, left_top.strip("[").split(","))
        x2, y2 = map(int, right_bottom.strip("]").split(","))
    except Exception as exc:
        raise AssertionError(f"No usable bounds for {needle!r}: {bounds}") from exc
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(.65)


def require(root: ET.Element, needle: str) -> None:
    if not nodes_with(root, needle):
        raise AssertionError(f"Expected visible/accessibility text: {needle}")


# The workflow installs and starts the Debug app before invoking this script.
adb("shell", "am", "force-stop", "com.wesal.chat.debug")
adb("shell", "am", "start", "-n", "com.wesal.chat.debug/com.wesal.chat.MainActivity")
time.sleep(5)
root = ui_tree()
for label in ("وصال", "تسجيل الدخول", "الانتقال لإنشاء حساب"):
    require(root, label)
# Save the screenshot through a binary subprocess (text-mode helper is intentionally not used).
with (OUT / "wesal-login-ar.png").open("wb") as image:
    subprocess.run(["adb", "exec-out", "screencap", "-p"], check=True, stdout=image)
if (OUT / "wesal-login-ar.png").stat().st_size < 40_000:
    raise AssertionError("Login screenshot is unexpectedly small or blank")

# Language menu changes the actual Compose text/direction.
tap_node(root, "عربي")
root = ui_tree()
require(root, "English")
tap_node(root, "English")
root = ui_tree()
require(root, "Sign in")
require(root, "Go to create account")

# The account-creation action reuses the existing phone-account flow.
tap_node(root, "Go to create account")
root = ui_tree()
require(root, "Create your account")
require(root, "Display name")

# Return to login, then verify the real Android Sharesheet is invoked.
tap_node(root, "Return to sign in")
root = ui_tree()
require(root, "Welcome back")
tap_node(root, "Share app")
time.sleep(1)
activities = adb("shell", "dumpsys", "activity", "activities")
if "ChooserActivity" not in activities and "ResolverActivity" not in activities:
    raise AssertionError("Android Sharesheet/Resolver was not opened")
adb("shell", "input", "keyevent", "KEYCODE_BACK")
time.sleep(.5)

# Country picker opens and closes without making network calls.
root = ui_tree()
tap_node(root, "Country dial code")
root = ui_tree()
require(root, "Choose a country")
adb("shell", "input", "keyevent", "KEYCODE_BACK")
time.sleep(.5)

# Verify keyboard input and eye toggle locally. No valid submit is ever tapped.
root = ui_tree()
tap_node(root, "Phone number")
adb("shell", "input", "text", "12")
time.sleep(.4)
root = ui_tree()
# Compose TextField's entered value is not consistently exposed by UIAutomator
# across Android API/image versions. Validate the value through the app's own
# local phone validation instead of depending on accessibility-node text.
tap_node(root, "Password")
adb("shell", "input", "text", "testpass")
root = ui_tree()
tap_node(root, "Show password")
root = ui_tree()
require(root, "Hide password")
tap_node(root, "Hide password")
root = ui_tree()
require(root, "Show password")
# Dismiss the software keyboard before locating/tapping the form action. Without
# this, a stale accessibility tree may point at a button hidden behind the IME.
adb("shell", "input", "keyevent", "KEYCODE_BACK")
time.sleep(.5)

# Invalid phone is rejected on-device; do not invoke the existing Supabase RPC.
root = ui_tree()
tap_node(root, "Sign in", exact=True)
root = ui_tree()
require(root, "Enter a valid phone number")

# Leave the persisted UI preference in Arabic for the workflow's reduced-motion
# follow-up check, which intentionally asserts the default Arabic login label.
root = ui_tree()
tap_node(root, "Choose language")
root = ui_tree()
tap_node(root, "العربية")
root = ui_tree()
require(root, "تسجيل الدخول")

print(f"Auth emulator UI smoke test passed; screenshot: {OUT / 'wesal-login-ar.png'}")
