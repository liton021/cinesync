"""Prove FCM can start the app process and post a notification without a room.

Temporary ID token is read via run-as directly into memory. Never print commands
with secrets, private state, dumpsys output or third-party HTTP response bodies.
"""
import json
from pathlib import Path
import subprocess
import sys
import time
from urllib.request import Request, urlopen

PACKAGE = "com.liton.cinesync.debug"
TEST = "com.liton.cinesync.push.PushKilledProcessTest"
results = []


def adb(*args):
    return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=120)


def phase(name):
    result = adb("shell", "am", "instrument", "-w", "-r", "-e", "pushKilledSmoke", "true",
                 "-e", "class", f"{TEST}#{name}", f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner")
    if result.returncode or "OK (1 test)" not in result.stdout:
        # The test never logs tokens. Keep the Android assertion for diagnostics,
        # but not private run-as file contents or network response bodies.
        Path(f"phone-push-killed-{name}.txt").write_text(result.stdout + result.stderr)
        raise RuntimeError(f"{name} instrumentation failed")
    results.append(f"{name}: PASS")


def main():
    try:
        phase("prepare")
        result = adb("exec-out", "run-as", PACKAGE, "cat", "cache/push-killed-check.json")
        if result.returncode:
            raise RuntimeError("private test handoff failed")
        state = json.loads(result.stdout)
        adb("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME")
        adb("shell", "am", "kill", PACKAGE)
        if adb("shell", "pidof", PACKAGE).stdout.strip():
            raise RuntimeError("app process is still alive; killed-process test is invalid")
        results.append("App process absent before FCM send: PASS")
        request = Request("https://cinesync-push.onelitonbd.workers.dev/v1/events", method="POST",
                          headers={"Authorization": "Bearer " + state["idToken"], "Content-Type": "application/json",
                                   "User-Agent": "CineSync-Actions-Check/1.0"},
                          data=json.dumps({"room": state["room"], "channel": "debug", "kind": "chat", "key": state["key"]}).encode())
        with urlopen(request, timeout=25) as response:
            if response.status != 202:
                raise RuntimeError("event not accepted")
        for _ in range(45):
            dump = adb("shell", "dumpsys", "notification", "--noredact").stdout
            if "CineSync killed-process FCM probe" in dump:
                results.append("Real FCM wakes killed app and displays the saved chat: PASS")
                return
            time.sleep(2)
        raise RuntimeError("notification did not arrive within 90 seconds")
    finally:
        try:
            phase("cleanup")
        finally:
            Path("phone-push-killed-results.txt").write_text("\n".join(results) + "\n")
            for result in results:
                print(result)


if __name__ == "__main__":
    try:
        main()
    except Exception:
        print("Killed-process FCM check: FAIL. Sensitive state was not logged.", file=sys.stderr)
        sys.exit(1)
