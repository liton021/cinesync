"""Exercise the real, signed Stable APK on a disposable Actions emulator only.

No instrumentation/debug bypass is added to the release. Only a test display
name is written; this check never opens a Firebase room or handles credentials.
"""
import hashlib
import os
from pathlib import Path
import re
import subprocess
import time
from urllib.request import urlopen
import xml.etree.ElementTree as ET

PACKAGE = "com.liton.cinesync"
ACTIVITY = PACKAGE + "/.MainActivity"
BASELINE_URL = "https://github.com/liton021/cinesync/releases/download/v0.6.0/cinesync-x86_64.apk"
BASELINE_SHA256 = "ebdd56125b6756e0ce37cff5cf2af1127a1d00a10f9ac511d76b1362d1f17b64"
RESULTS = []
OUTPUT = Path("release-smoke")


def adb(*args, binary=False):
    return subprocess.run(["adb", *args], capture_output=True, text=not binary,
                          check=True, timeout=60).stdout


def passed(label):
    RESULTS.append(label + ": PASS")
    print(RESULTS[-1], flush=True)


def tree():
    # uiautomator may exit zero without producing XML while the first cold-boot
    # window is not yet ready. Never parse the resulting `cat: ...` as XML or
    # accidentally use a stale tree from the preceding screen.
    adb("shell", "rm", "-f", "/sdcard/cinesync-release-ui.xml")
    diagnostic = ""
    try:
        diagnostic = adb("shell", "uiautomator", "dump", "--compressed", "/sdcard/cinesync-release-ui.xml")
        raw = adb("exec-out", "cat", "/sdcard/cinesync-release-ui.xml")
        result = ET.fromstring(raw)
    except subprocess.CalledProcessError as error:
        (OUTPUT / "last-ui-dump.txt").write_text((diagnostic + (error.stdout or "") + (error.stderr or ""))[:1000])
        return None
    except ET.ParseError:
        (OUTPUT / "last-ui-dump.txt").write_text((diagnostic + raw)[:1000])
        return None
    (OUTPUT / "last-ui.xml").write_text(raw)
    return result


def wait_node(predicate):
    until = time.monotonic() + 60
    while time.monotonic() < until:
        snapshot = tree()
        node = next((node for node in snapshot.iter("node") if predicate(node.attrib)), None) if snapshot is not None else None
        if node is not None:
            return node
        time.sleep(0.5)
    raise AssertionError("Expected signed-app screen was not visible")


def tap(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.attrib["bounds"]))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def screenshot(name):
    (OUTPUT / (name + ".png")).write_bytes(adb("exec-out", "screencap", "-p", binary=True))


def launch():
    adb("shell", "am", "start", "-W", "-n", ACTIVITY)


def onboard(name):
    wait_node(lambda a: a.get("text") == "What should your friends call you?")
    tap(wait_node(lambda a: a.get("class") == "android.widget.EditText"))
    adb("shell", "input", "text", name)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    tap(wait_node(lambda a: a.get("text") == "Continue" and a.get("enabled") == "true"))
    wait_node(lambda a: a.get("text") == "Hi, " + name)


def version(expected):
    state = adb("shell", "dumpsys", "package", PACKAGE)
    assert re.search(r"\bversionName=" + re.escape(expected) + r"(?:\s|$)", state)
    assert not re.search(r"\b(?:pkgFlags|flags)=\[[^\]]*\bDEBUGGABLE\b", state)


def main():
    assert os.environ.get("GITHUB_ACTIONS") == "true", "Actions disposable emulator only"
    assert not adb("shell", "pm", "list", "packages", PACKAGE).strip(), "Refuse existing app data"
    expected = os.environ["RELEASE_TAG"].removeprefix("v")
    assert re.fullmatch(r"\d+\.\d+\.\d+", expected)
    OUTPUT.mkdir(exist_ok=True)
    boot_log = adb("logcat", "-d", "-b", "main", "-b", "system", "-s", "WindowManager:I", "ActivityManager:E")
    if re.search(r"ANR in .*com\.google\.android\.apps\.nexuslauncher", boot_log):
        adb("shell", "am", "force-stop", "com.google.android.apps.nexuslauncher")
        adb("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME")
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    apk = "out/cinesync-x86_64.apk"

    adb("install", apk)
    launch()
    version(expected)
    onboard("Stable_Fresh")
    screenshot("stable-first-launch")
    passed("Signed Stable first launch and profile setup")
    adb("shell", "am", "force-stop", PACKAGE)
    launch()
    wait_node(lambda a: a.get("text") == "Hi, Stable_Fresh")
    passed("Signed Stable cold relaunch retains the profile")
    # Uninstall only the app created above, on this disposable emulator.
    adb("uninstall", PACKAGE)

    baseline = Path(os.environ["RUNNER_TEMP"]) / "cinesync-v0.6.0-x86_64.apk"
    with urlopen(BASELINE_URL, timeout=45) as response:
        data = response.read(8 * 1024 * 1024)
    assert hashlib.sha256(data).hexdigest() == BASELINE_SHA256, "Baseline checksum mismatch"
    baseline.write_bytes(data)
    adb("install", str(baseline))
    launch()
    version("0.6.0")
    onboard("Stable_Upgrade")
    screenshot("stable-baseline-profile")
    adb("shell", "am", "force-stop", PACKAGE)
    # Android itself rejects an incompatible signing key or version downgrade.
    adb("install", "-r", apk)
    launch()
    version(expected)
    wait_node(lambda a: a.get("text") == "Hi, Stable_Upgrade")
    screenshot("stable-upgrade-profile")
    passed("v0.6.0 in-place signed upgrade preserves the profile without clearing data")
    tap(wait_node(lambda a: a.get("content-desc") == "Settings"))
    wait_node(lambda a: a.get("text") == "Settings")
    passed("Signed upgraded Stable settings open")
    adb("shell", "am", "force-stop", PACKAGE)
    launch()
    wait_node(lambda a: a.get("text") == "Hi, Stable_Upgrade")
    passed("Upgraded Stable cold relaunch retains the profile")


if __name__ == "__main__":
    try:
        main()
    except Exception:
        try:
            screenshot("stable-failure")
        except Exception:
            pass
        raise
    finally:
        OUTPUT.mkdir(exist_ok=True)
        (OUTPUT / "results.txt").write_text("\n".join(RESULTS) + "\n")
