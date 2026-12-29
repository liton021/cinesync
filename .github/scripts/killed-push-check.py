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


class CheckFailure(RuntimeError):
    """Only fixed, non-sensitive diagnostic messages may use this exception."""


def adb(*args):
    return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=120)


def phase(name):
    result = adb("shell", "am", "instrument", "-w", "-r", "-e", "pushKilledSmoke", "true",
                 "-e", "class", f"{TEST}#{name}", f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner")
    if result.returncode or "OK (1 test)" not in result.stdout:
        # The test never logs tokens. Keep the Android assertion for diagnostics,
        # but not private run-as file contents or network response bodies.
        Path(f"phone-push-killed-{name}.txt").write_text(result.stdout + result.stderr)
        raise CheckFailure(f"{name} instrumentation failed")
    results.append(f"{name}: PASS")


def handoff():
    # Instrumentation teardown and run-as may briefly overlap. Retry only this
    # private file read, never a failed delivery assertion or an FCM event send.
    reason = "private handoff unavailable"
    for _ in range(5):
        result = adb("exec-out", "run-as", PACKAGE, "cat", "cache/push-killed-check.json")
        if result.returncode:
            reason = "private handoff command failed"
        else:
            try:
                state = json.loads(result.stdout)
            except json.JSONDecodeError:
                reason = "private handoff was not JSON"
            else:
                if isinstance(state, dict) and all(isinstance(state.get(key), str) and state[key] for key in ("idToken", "room", "key")):
                    results.append("Private debug handoff parsed without logging credentials: PASS")
                    return state
                reason = "private handoff schema invalid"
        time.sleep(0.5)
    raise CheckFailure(reason)


def main():
    try:
        phase("prepare")
        state = handoff()
        adb("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME")
        adb("shell", "am", "kill", PACKAGE)
        if adb("shell", "pidof", PACKAGE).stdout.strip():
            raise CheckFailure("app process is still alive; killed-process test is invalid")
        results.append("App process absent before FCM send: PASS")
        request = Request("https://cinesync-push.onelitonbd.workers.dev/v1/events", method="POST",
                          headers={"Authorization": "Bearer " + state["idToken"], "Content-Type": "application/json",
                                   "User-Agent": "CineSync-Actions-Check/1.0"},
                          data=json.dumps({"room": state["room"], "channel": "debug", "kind": "chat", "key": state["key"]}).encode())
        with urlopen(request, timeout=25) as response:
            if response.status != 202:
                raise CheckFailure("event not accepted")
        for _ in range(45):
            dump = adb("shell", "dumpsys", "notification", "--noredact").stdout
            if "CineSync killed-process FCM probe" in dump:
                results.append("Real FCM wakes killed app and displays the saved chat: PASS")
                return
            time.sleep(2)
        raise CheckFailure("notification did not arrive within 90 seconds")
    except Exception as error:
        # Never log exception text from adb, JSON or HTTP libraries: it could
        # include private content. Our CheckFailure messages are fixed strings.
        reason = str(error) if isinstance(error, CheckFailure) else type(error).__name__
        results.append("Killed-process check: FAIL (" + reason + ")")
        raise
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
