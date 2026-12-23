#!/usr/bin/env python3
"""Android 12 emulator-only, signed in-place upgrade and actual Home/launch smoke test."""
import re
import subprocess
import struct
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PKG = "dev.agafon.arcstep"
HOME_ACTION = ["-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME"]
base, candidate = sys.argv[1:3]


def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, stderr=subprocess.STDOUT, timeout=60).strip()


def shell(*args):
    return adb("shell", *args)


def wait_for(fn, label, seconds=40):
    stop = time.monotonic() + seconds
    while time.monotonic() < stop:
        if fn():
            return
        time.sleep(1)
    raise AssertionError(label)


def home():
    return shell("cmd", "package", "resolve-activity", "--brief", "--user", "0", *HOME_ACTION).splitlines()[-1]


def foreground(package):
    result = shell("dumpsys", "activity", "activities")
    resumed = [line for line in result.splitlines() if "mResumedActivity" in line or "topResumedActivity" in line]
    return any(package + "/" in line for line in resumed)


def manifest_state():
    result = shell("dumpsys", "package", PKG)
    return {
        key: re.search(pattern, result).group(1)
        for key, pattern in {
            "first_install": r"firstInstallTime=([^\r\n]+)",
            "version": r"versionCode=(\d+)",
            "name": r"versionName=([^\r\n]+)",
        }.items()
    }


def assert_no_launcher_crash():
    crash = adb("logcat", "-b", "crash", "-d")
    assert f"Process: {PKG}" not in crash, crash[-6000:]


def read_settings():
    root = ET.fromstring(shell("cat", pref_path))
    return {
        item.attrib["name"]: item.attrib.get("value") if item.tag == "boolean" else item.text or ""
        for item in root if item.tag in ("boolean", "string")
    }


# The root access below applies ONLY to the disposable emulator to seed and read
# synthetic settings in a non-debuggable, release-signed apk.
assert shell("getprop", "ro.kernel.qemu") == "1" or shell("getprop", "ro.boot.qemu") == "1"
assert shell("getprop", "ro.build.version.sdk") == "31"
print(adb("root"), flush=True)
adb("wait-for-device")
assert shell("id", "-u") == "0", "Use a rootable test image; never a physical user phone"
shell("settings", "put", "global", "device_provisioned", "1")
shell("settings", "put", "secure", "user_setup_complete", "1")
shell("wm", "size", "1080x1920")
shell("wm", "density", "320")
shell("input", "keyevent", "82")
adb("logcat", "-b", "crash", "-c")

assert "Success" in adb("install", base)
before = manifest_state()
component = shell("cmd", "package", "resolve-activity", "--brief", "--user", "0", *HOME_ACTION, "-p", PKG).splitlines()[-1]
assert component.startswith(PKG + "/"), component
print(shell("cmd", "package", "set-home-activity", "--user", "0", component), flush=True)
shell("am", "start", "-W", "-n", component)
shell("input", "keyevent", "KEYCODE_HOME")
wait_for(lambda: home().startswith(PKG + "/") and foreground(PKG), "Baseline not active as Home")
print(f"BASELINE Home={home()} version={before['name']}", flush=True)

# Use two launcher-visible fixture apps and nondefault wheel settings.
settings_pkg = "com.android.settings"
settings_component = shell("cmd", "package", "resolve-activity", "--brief", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-p", settings_pkg).splitlines()[-1]
assert settings_component.startswith(settings_pkg + "/"), settings_component
installed = set(line.removeprefix("package:") for line in shell("pm", "list", "packages").splitlines())
phone = next((p for p in ("com.google.android.dialer", "com.android.dialer",
                           "com.google.android.contacts", "com.android.contacts",
                           "com.android.calculator2", "com.google.android.calculator",
                           "com.android.chrome", "com.android.calendar",
                           "com.google.android.calendar", "com.android.documentsui") if p in installed), None)
# A missing optional app is normal in different emulator images. The second pin
# is a persistence fixture; only Settings (the verified first pin) is launched.
if phone is None:
    phone = next(p for p in sorted(installed) if p != settings_pkg and p != PKG)
print(f"Second synthetic pin: {phone}", flush=True)
expected = {
    "enabled": "true", "haptic": "false",
    "pins": settings_pkg + "|" + phone,
    "order": "Новости|Общение|Игры",
    "group:" + settings_pkg: "Инструменты",
}
data_dir = "/data/user/0/" + PKG
pref_dir = data_dir + "/shared_prefs"
pref_path = pref_dir + "/arcstep_wheel.xml"
app_uid = shell("stat", "-c", "%u", data_dir)
assert app_uid.isdigit() and int(app_uid) >= 10000
shell("am", "force-stop", PKG)
root = ET.Element("map")
for name, value in expected.items():
    if name in ("enabled", "haptic"):
        ET.SubElement(root, "boolean", name=name, value=value)
    else:
        ET.SubElement(root, "string", name=name).text = value
with tempfile.TemporaryDirectory() as td:
    path = Path(td) / "arcstep_wheel.xml"
    ET.ElementTree(root).write(path, encoding="utf-8", xml_declaration=True)
    adb("push", str(path), "/data/local/tmp/arcstep-wheel-fixture.xml")
    shell("mkdir", "-p", pref_dir)
    shell("chown", f"{app_uid}:{app_uid}", pref_dir)
    shell("cp", "/data/local/tmp/arcstep-wheel-fixture.xml", pref_path)
    shell("chown", f"{app_uid}:{app_uid}", pref_path)
    shell("chmod", "600", pref_path)
    shell("restorecon", "-RF", pref_dir)
    shell("rm", "/data/local/tmp/arcstep-wheel-fixture.xml")
shell("am", "start", "-W", "-n", component)
wait_for(lambda: foreground(PKG), "Baseline Home failed with fixture")
assert read_settings() == expected
assert_no_launcher_crash()
print("BASELINE synthetic wheel settings present", flush=True)

# Compare the same UI probe on baseline and candidate to distinguish a
# launcher regression from a coordinate/emulator/test-fixture failure.
def probe_pin(label):
    png = subprocess.check_output(["adb", "exec-out", "screencap", "-p"], timeout=20)
    assert png[:8] == b"\x89PNG\r\n\x1a\n"
    width, height = struct.unpack(">II", png[16:24])
    density = int(re.findall(r"(?:Physical|Override) density: (\d+)", shell("wm", "density"))[-1])
    radius = round(119 * density / 160)
    x = width // 2
    print(f"{label}: framebuffer {width}x{height}, density {density}, radius {radius}", flush=True)
    for y in (int(height * .50), int(height * .40)):
        shell("am", "force-stop", PKG)
        shell("am", "start", "-W", "-n", component)
        wait_for(lambda: foreground(PKG), "Home did not resume")
        time.sleep(1)
        shell("input", "swipe", str(x), str(y), str(x), str(y), "900")
        time.sleep(.7)
        shell("input", "tap", str(x), str(y - radius))
        time.sleep(3)
        assert_no_launcher_crash()
        resumed = [line.strip() for line in shell("dumpsys", "activity", "activities").splitlines()
                   if "mResumedActivity" in line or "topResumedActivity" in line]
        focus = [line.strip() for line in shell("dumpsys", "window").splitlines()
                 if "mCurrentFocus" in line]
        print(f"{label}: tap ({x}, {y-radius}), resumed={resumed}, focus={focus}", flush=True)
        if foreground(settings_pkg) or any(settings_pkg + "/" in l for l in focus):
            shell("input", "keyevent", "KEYCODE_HOME")
            wait_for(lambda: foreground(PKG), "Home failed after pin launch")
            assert_no_launcher_crash()
            print(f"PASS {label}: pin launched Settings and returned Home", flush=True)
            return True
    return False

baseline_pin = probe_pin("baseline")
print(f"Baseline UI pin verified: {baseline_pin}", flush=True)
shell("input", "keyevent", "KEYCODE_HOME")
# No uninstall, no pm clear, no data reset.
assert "Success" in adb("install", "-r", candidate)
after = manifest_state()
assert int(after["version"]) > int(before["version"]), (before, after)
assert before["first_install"] == after["first_install"], (before, after)
assert home().startswith(PKG + "/"), home()
shell("input", "keyevent", "KEYCODE_HOME")
wait_for(lambda: foreground(PKG), "Updated Arcstep not active as Home")
assert read_settings() == expected, (read_settings(), expected)
print(f"PASS: {before['name']} -> {after['name']} installed in place, Home role and all 5 synthetic wheel settings preserved", flush=True)

candidate_pin = probe_pin("candidate")
assert candidate_pin, ("Candidate pin not verified; baseline pin verified=" + str(baseline_pin))
print("PASS: actual long-press wheel pin launched Settings; returned to Arcstep Home; no launcher crash", flush=True)
