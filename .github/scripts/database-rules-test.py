"""Compile and exercise the published rules in a disposable database emulator."""

import hashlib
import json
from pathlib import Path
import re
import subprocess
import tempfile
import time
import unittest
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen


REPO = Path(__file__).resolve().parents[2]
RULES = json.loads((REPO / "database.rules.json").read_text())
DATABASE = "demo-cinesync-rules"
BASE = "http://127.0.0.1:9000"


def request(method, path, body=None, uid=None, admin=False, headers=None):
    query = {"ns": DATABASE}
    auth_headers = {}
    if admin or uid is not None:
        auth_headers["Authorization"] = "Bearer owner"
    if uid is not None:
        # The emulator evaluates rules using this identity, rather than admin access.
        query["auth_variable_override"] = json.dumps({"uid": uid})
    req = Request(
        BASE + path + ".json?" + urlencode(query),
        data=None if body is None else json.dumps(body).encode(),
        method=method,
        headers={"Content-Type": "application/json", **auth_headers, **(headers or {})},
    )
    try:
        with urlopen(req, timeout=10) as response:
            return response.status, json.load(response), response.headers
    except HTTPError as error:
        return error.code, json.load(error), error.headers


class RoomRulesTest(unittest.TestCase):
    def setUp(self):
        self.assertEqual(200, request("DELETE", "/rooms", admin=True)[0])
        self.host = {"hostId": "phone-a", "createdAt": 1, "protocol": 2,
                     "members": {"phone-a": True}, "authMembers": {"alice": "phone-a"}}

    def create(self):
        self.assertEqual(200, request("PUT", "/rooms/ABCDEF/meta", self.host, uid="alice")[0])

    def test_documentation_matches_compiled_rules(self):
        example = re.search(r"```json\s+(.*?)\s+```", (REPO / "docs/SETUP.md").read_text(), re.S)
        self.assertEqual(RULES, json.loads(example.group(1)))

    def test_authentication_and_membership_protect_room_content(self):
        self.assertEqual(401, request("PUT", "/rooms/ABCDEF/meta", self.host)[0])
        self.create()
        for path in ("meta", "playback", "chat", "presence", "signals", "queue", "together"):
            self.assertEqual(401, request("GET", "/rooms/ABCDEF/" + path)[0])
        self.assertEqual(200, request("GET", "/rooms/ABCDEF/meta", uid="bob")[0])
        self.assertEqual(401, request("GET", "/rooms/ABCDEF/playback", uid="bob")[0])
        self.assertEqual(401, request("PUT", "/rooms/ABCDEF/playback", {"positionMs": 1}, uid="bob")[0])
        self.assertEqual(401, request("GET", "/rooms", uid="alice")[0])

    def test_guest_metadata_transaction_playback_chat_and_reopen(self):
        self.create()
        # Mimic the Android SDK's compare-and-set metadata transaction.
        status, meta, headers = request("GET", "/rooms/ABCDEF/meta", uid="bob", headers={"X-Firebase-ETag": "true"})
        self.assertEqual(200, status)
        meta["members"]["phone-b"] = True
        meta["authMembers"]["bob"] = "phone-b"
        self.assertEqual(200, request("PUT", "/rooms/ABCDEF/meta", meta, uid="bob", headers={"if-match": headers["ETag"]})[0])
        self.assertEqual(200, request("PUT", "/rooms/ABCDEF/meta", meta, uid="bob")[0])
        playback = {"url": "https://example.com/movie", "positionMs": 82000, "paused": True}
        self.assertEqual(200, request("PUT", "/rooms/ABCDEF/playback", playback, uid="alice")[0])
        self.assertEqual(playback, request("GET", "/rooms/ABCDEF/playback", uid="bob")[1])
        self.assertEqual(200, request("PUT", "/rooms/ABCDEF/chat/message", {"text": "hello"}, uid="alice")[0])
        self.assertEqual(200, request("PUT", "/rooms/ABCDEF/chat/message/deliveredBy/phone-b", 123, uid="bob")[0])
        self.assertEqual(200, request("PUT", "/rooms/ABCDEF/chat/message/readBy/phone-b", 124, uid="bob")[0])
        self.assertEqual(200, request("PUT", "/rooms/ABCDEF/chat/message/reactions/phone-b", "❤️", uid="bob")[0])
        self.assertEqual(200, request("PUT", "/rooms/ABCDEF/queue/next", {"url": "https://example.com/next"}, uid="alice")[0])
        self.assertEqual(200, request("GET", "/rooms/ABCDEF/queue", uid="bob")[0])
        self.assertEqual(401, request("GET", "/rooms/ABCDEF/queue", uid="charlie")[0])
        self.assertEqual(200, request("PUT", "/rooms/ABCDEF/together/plans", {"at": 12345}, uid="alice")[0])
        self.assertEqual(12345, request("GET", "/rooms/ABCDEF/together/plans/at", uid="bob")[1])
        self.assertEqual(401, request("GET", "/rooms/ABCDEF/together", uid="charlie")[0])
        for path in ("presence/phone-a/session", "signals/phone-a/session/0"):
            self.assertEqual(200, request("PUT", "/rooms/ABCDEF/" + path, {"ts": 1}, uid="alice")[0])
            self.assertEqual(200, request("DELETE", "/rooms/ABCDEF/" + path, uid="alice")[0])
        self.assertEqual(playback, request("GET", "/rooms/ABCDEF/playback", uid="alice")[1])
        self.assertEqual(401, request("GET", "/rooms/ABCDEF/chat", uid="charlie")[0])
        self.assertEqual(401, request("PUT", "/rooms/ABCDEF/chat/intruder", {"text": "no"}, uid="charlie")[0])
        self.assertEqual(200, request("DELETE", "/rooms/ABCDEF", uid="alice")[0])

    def test_registration_requires_a_matching_device_membership(self):
        self.create()
        self.assertEqual(401, request("PATCH", "/rooms/ABCDEF/meta", {"authMembers/bob": "phone-b"}, uid="bob")[0])
        # Registration permission only covers metadata, not content in the same write.
        patch = {"meta/members/phone-b": True, "meta/authMembers/bob": "phone-b", "playback/positionMs": 1}
        self.assertEqual(401, request("PATCH", "/rooms/ABCDEF", patch, uid="bob")[0])

    def test_existing_rooms_can_record_their_auth_members(self):
        legacy = {"hostId": "phone-a", "members": {"phone-a": True, "phone-b": True}}
        self.assertEqual(200, request("PUT", "/rooms/ABCDEF/meta", legacy, admin=True)[0])
        legacy["authMembers"] = {"alice": "phone-a"}
        self.assertEqual(200, request("PUT", "/rooms/ABCDEF/meta", legacy, uid="alice")[0])
        legacy["authMembers"]["bob"] = "phone-b"
        self.assertEqual(200, request("PUT", "/rooms/ABCDEF/meta", legacy, uid="bob")[0])


def main():
    # Pinned to the official emulator bundled with firebase-tools v13.29.3.
    with tempfile.TemporaryDirectory(prefix="cinesync-rules-") as directory:
        jar = Path(directory) / "database-emulator.jar"
        with urlopen("https://storage.googleapis.com/firebase-preview-drop/emulator/firebase-database-emulator-v4.11.2.jar", timeout=60) as response:
            jar.write_bytes(response.read())
        assert hashlib.md5(jar.read_bytes()).hexdigest() == "2fd771101c0e1f7898c04c9204f2ce63"
        log_path = Path(directory) / "database.log"
        with log_path.open("w") as log:
            process = subprocess.Popen(["java", "-jar", str(jar), "--host", "127.0.0.1", "--port", "9000"], stdout=log, stderr=subprocess.STDOUT, cwd=directory)
            try:
                for _ in range(60):
                    if process.poll() is not None:
                        raise RuntimeError("Database emulator exited before becoming ready")
                    try:
                        if request("GET", "/", admin=True)[0] == 200:
                            break
                    except (URLError, TimeoutError):
                        time.sleep(0.25)
                else:
                    raise RuntimeError("Database emulator did not become ready")
                status, result, _ = request("PUT", "/.settings/rules", RULES, admin=True)
                assert status == 200, f"Rules failed to compile: {result}"
                print("Rules compiled by the Firebase Realtime Database emulator", flush=True)
                suite = unittest.defaultTestLoader.loadTestsFromTestCase(RoomRulesTest)
                successful = unittest.TextTestRunner(verbosity=2).run(suite).wasSuccessful()
                if not successful:
                    raise AssertionError("Database rules checks failed")
            except BaseException:
                print(log_path.read_text())
                raise
            finally:
                process.terminate()
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


if __name__ == "__main__":
    main()
