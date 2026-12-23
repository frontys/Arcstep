#!/usr/bin/env python3
"""Android 12 emulator-only, signed in-place upgrade and actual Home/launch smoke test."""
import os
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
# Preserve every observed stage, without reading user data: the workflow only
# runs on a newly booted, disposable emulator seeded with synthetic fixtures.
DIAG = Path(os.environ.get("RUNNER_TEMP", tempfile.gettempdir())) / "arcstep-wheel-probe"
DIAG.mkdir(parents=True, exist_ok=True)


def screenshot(name):
    png = subprocess.check_output(["adb", "exec-out", "screencap", "-p"], timeout=20)
    assert png[:8] == b"\x89PNG\r\n\x1a\n"
    (DIAG / (name + ".png")).write_bytes(png)
    return struct.unpack(">II", png[16:24])


def rgba_frame():
    data = subprocess.check_output(["adb", "exec-out", "screencap"], timeout=20)
    width, height, fmt = struct.unpack_from("<III", data)
    offset = len(data) - width * height * 4
    if fmt not in (1, 2) or offset not in (12, 16):
        raise ValueError(f"Unexpected screencap format: {width}x{height}, format={fmt}, header={offset}")
    return width, height, data[offset:]


def pixel(frame, x, y):
    width, height, data = frame
    x, y = int(x), int(y)
    i = (y * width + x) * 4
    return tuple(data[i:i+3])


def wheel_top(frame, x, y, scale):
    """Find the actual wheel center from the distinctive solid radial control.

    The X control's filled disc has one color unlike its outline, and that same
    fill is visible in four quadrants of the disc away from the X glyph.
    Require matching fill in all four directions, a contrasting thin outline,
    and the radial node at the expected distance. A missing wheel is not a
    failed launch: don't tap an unrelated point on the desktop.
    """
    width, height, _ = frame
    radius = round(119 * scale)
    control = round(min(20, 119 * .28) * scale)
    inset = round(38 * scale) + radius
    cx = max(inset, min(width - inset, x))
    cy = max(inset, min(height - inset, y))
    # Location can shift slightly with real drag-layer bounds or window insets.
    candidates = []
    step = max(1, round(scale * 1.5))
    for dy in range(-round(30*scale), round(30*scale)+1, step):
        for dx in range(-round(24*scale), round(24*scale)+1, step):
            px, py = cx + dx, cy + dy
            if min(px, width-px, py, height-py) <= control + 4:
                continue
            inside = [pixel(frame, px + dotx*round(control*.72), py + doty*round(control*.72))
                      for dotx, doty in ((-1,0),(1,0),(0,-1),(0,1))]
            if len(set(inside)) != 1:
                continue
            ring_r = control + max(1, round(scale))
            ring = [pixel(frame, px + dotx*ring_r, py + doty*ring_r)
                    for dotx, doty in ((-1,0),(1,0),(0,-1),(0,1))]
            if len(set(ring)) != 1:
                continue
            if sum(abs(a-b) for a,b in zip(inside[0], ring[0])) < 60:
                continue
            top_y = py - radius
            if top_y < control:
                continue
            # Node surface samples sit outside the app bitmap.
            nr = round(min(20*scale, radius*0.31)*.85)
            samples = [pixel(frame, px + nr, top_y), pixel(frame, px - nr, top_y),
                       pixel(frame, px, top_y - nr)]
            if len(set(samples)) != 1:
                continue
            candidates.append((px, py, top_y))
    if not candidates:
        return None
    # Ring alignment typically yields one center; select closest to predicted
    # location, and reject an ambiguous broad cluster instead of blind taps.
    best = min(candidates, key=lambda p: (p[0]-cx)**2 + (p[1]-cy)**2)
    return best


def probe_pin(label):
    width, height = screenshot(label + "-initial")
    density = int(re.findall(r"(?:Physical|Override) density: (\d+)", shell("wm", "density"))[-1])
    print(f"{label}: framebuffer {width}x{height}, {shell('wm', 'size')}, density {density}", flush=True)
    scale = density / 160
    # Prefer the lower middle empty workspace (previous screenshot confirmed a
    # wheel there); try several distinct reasonable empty-workspace points.
    points = [(int(width*.844), int(height*f)) for f in (.703, .82, .586, .937)] + [(width//2, int(height*f)) for f in (.75, .60, .50)]
    for i, (x, y) in enumerate(points):
        tag = f"{label}-{i}"
        shell("input", "keyevent", "KEYCODE_HOME")
        wait_for(lambda: foreground(PKG), "Home did not resume")
        time.sleep(2)
        screenshot(tag + "-home")
        shell("input", "swipe", str(x), str(y), str(x), str(y), "750")
        time.sleep(.7)
        screenshot(tag + "-held")
        try:
            center = wheel_top(rgba_frame(), x, y, scale)
        except ValueError as error:
            print(f"{tag}: {error}", flush=True)
            center = None
        if center is None:
            print(f"{tag}: visible wheel could not be detected; not tapping", flush=True)
            shell("input", "keyevent", "KEYCODE_BACK")
            continue
        px, py, top = center
        print(f"{tag}: visible wheel center=({px},{py}), pin=({px},{top})", flush=True)
        shell("input", "tap", str(px), str(top))
        time.sleep(2)
        screenshot(tag + "-tapped")
        assert_no_launcher_crash()
        resumed = [line.strip() for line in shell("dumpsys", "activity", "activities").splitlines()
                   if "mResumedActivity" in line or "topResumedActivity" in line]
        focus = [line.strip() for line in shell("dumpsys", "window").splitlines()
                 if "mCurrentFocus" in line]
        activity_log = adb("logcat", "-d", "-s", "ActivityTaskManager:I", "ActivityManager:I")
        (DIAG / (tag + "-activity.txt")).write_text(activity_log)
        print(f"{tag}: resumed={resumed}, focus={focus}", flush=True)
        if foreground(settings_pkg) or any(settings_pkg + "/" in l for l in focus):
            shell("input", "keyevent", "KEYCODE_HOME")
            wait_for(lambda: foreground(PKG), "Home failed after pin launch")
            screenshot(tag + "-returned-home")
            assert_no_launcher_crash()
            print(f"PASS {label}: pin launched Settings and returned Home", flush=True)
            return True
        shell("input", "keyevent", "KEYCODE_BACK")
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
