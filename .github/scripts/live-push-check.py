"""Live auth/membership checks. Fake registrations are removed BEFORE any event;
no real/fake device notification is sent by this check. All test data is removed.
"""
import json
import os
from pathlib import Path
import secrets
import sys
import time
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[2]
CONFIG = json.loads((ROOT / "app/src/main/assets/firebase-config.json").read_text())
BASE = "https://cinesync-push.onelitonbd.workers.dev"


def request(url, data=None, token=None, method=None):
    headers = {"Content-Type": "application/json", "User-Agent": "CineSync-Actions-Check/1.0"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = Request(url, data=None if data is None else json.dumps(data).encode(), headers=headers, method=method)
    for attempt in range(4):
        try:
            with urlopen(req, timeout=25) as response:
                return response.status, json.load(response)
        except HTTPError as error:
            body = error.read()
            if url.startswith(BASE) and error.code in (429, 500, 502, 503, 504) and attempt < 3:
                time.sleep(2 ** attempt)
                continue
            try:
                return error.code, json.loads(body)
            except ValueError:
                raise CheckFailed(f"HTTP {error.code} non-JSON response") from None


def auth(action, body):
    return request(f"https://identitytoolkit.googleapis.com/v1/accounts:{action}?key={CONFIG['apiKey']}", body)


def database(room, path, token, data):
    return request(f"{CONFIG['databaseUrl']}/rooms/{room}/{path}.json?" + urlencode({"auth": token}), data, method="PUT")


def check(condition, name):
    if not condition:
        raise CheckFailed(name)
    print(f"{name}: PASS", flush=True)


class CheckFailed(Exception):
    pass


def main():
    users = []
    room = "P" + "".join(secrets.choice("ABCDEFGHJKMNPQRSTUVWXYZ23456789") for _ in range(7))
    payload = {"room": room, "channel": "debug"}
    try:
        status, health = 0, {}
        for attempt in range(6):
            try:
                status, health = request(BASE + "/health")
                if status == 200 and health.get("protocol") == 1 and (not os.environ.get("GITHUB_SHA") or health.get("revision") == os.environ["GITHUB_SHA"]):
                    break
            except Exception:
                pass
            time.sleep(2 ** attempt)
        check(status == 200 and health.get("protocol") == 1 and (not os.environ.get("GITHUB_SHA") or health.get("revision") == os.environ["GITHUB_SHA"]), "Deployed Worker health and revision")
        for _ in range(3):
            status, user = auth("signUp", {"returnSecureToken": True})
            check(status == 200 and "idToken" in user, "Disposable Firebase identity")
            users.append(user)
        owner, guest, outsider = users
        meta = {"hostId": "push-host", "members": {"push-host": True}, "authMembers": {owner["localId"]: "push-host"}}
        status, _ = database(room, "meta", owner["idToken"], meta)
        check(status == 200, "Disposable room creation")
        meta["members"]["push-guest"] = True
        meta["authMembers"][guest["localId"]] = "push-guest"
        status, _ = database(room, "meta", guest["idToken"], meta)
        check(status == 200, "Second phone membership")
        register = {**payload, "token": "cinesync-nondelivery-check_" + secrets.token_urlsafe(80), "invites": True}
        status, _ = request(BASE + "/v1/register", register)
        check(status == 401, "Unauthenticated registration rejected")
        status, result = request(BASE + "/v1/register", register, outsider["idToken"])
        if status != 403:
            codes = {"ERR_JWT_EXPIRED", "ERR_JWT_CLAIM_VALIDATION_FAILED", "ERR_JWS_SIGNATURE_VERIFICATION_FAILED",
                     "ERR_JWKS_NO_MATCHING_KEY", "ERR_JWKS_TIMEOUT", "ERR_JOSE_NOT_SUPPORTED", "verification_unavailable",
                     "room_namespace", "room_membership", "room_storage", "event_read"}
            reason = result.get("reason") or result.get("stage")
            detail = result.get("detail", "")
            if detail not in {"TypeError", "TimeoutError", "AbortError", "SyntaxError", "unavailable"} and not (
                isinstance(detail, str) and detail.startswith("database_http_") and detail[14:].isdigit()
            ):
                detail = ""
            raise CheckFailed(f"Non-member check HTTP {status}; " + (reason if reason in codes else "unexpected_response") + "; " + detail)
        check(True, "Non-member registration rejected")
        for user in (owner, guest):
            status, response = request(BASE + "/v1/register", register, user["idToken"])
            if status != 200:
                reason = response.get("error")
                stage = response.get("stage")
                allowed = {"unauthorized", "not_a_two_phone_member", "rate_limited", "temporarily_unavailable",
                           "room_namespace", "room_membership", "room_storage", "event_read"}
                raise CheckFailed(f"Member registration HTTP {status}; " + (reason if reason in allowed else "unexpected_response") + "; " + (stage if stage in allowed else ""))
            check(status == 200 and response == {"ok": True}, "Private member registration")
            status, _ = request(BASE + "/v1/unregister", payload, user["idToken"])
            check(status == 200, "Private registration removal")
        # No recipient remains: this exercises durable dedup without sending FCM.
        row = {"id": "live_check", "from": "push-host", "type": "CHAT", "pushAt": {".sv": "timestamp"},
               "payload": {"text": "Disposable security check", "name": "Test"}}
        status, _ = database(room, "chat/live_check", owner["idToken"], row)
        check(status == 200, "Durable test event")
        event = {**payload, "kind": "chat", "key": "live_check", "target": "ignored", "body": "ignored"}
        status, _ = request(BASE + "/v1/events", event, guest["idToken"])
        check(status == 422, "Cannot notify as the other phone")
        status, response = request(BASE + "/v1/events", event, owner["idToken"])
        check(status == 202 and response.get("queued") is False, "Event accepted without device delivery")
        status, response = request(BASE + "/v1/events", event, owner["idToken"])
        check(status == 202 and response.get("duplicate") is True, "Persistent duplicate suppression")
    finally:
        for user in users:
            try:
                request(BASE + "/v1/unregister", payload, user["idToken"])
            except Exception:
                pass
        if users:
            try:
                status, _ = request(f"{CONFIG['databaseUrl']}/rooms/{room}.json?" + urlencode({"auth": users[0]["idToken"]}), method="DELETE")
                check(status == 200, "Disposable room cleanup")
            except Exception:
                print("Disposable room cleanup: FAIL")
        for user in users:
            status, _ = auth("delete", {"idToken": user["idToken"]})
            check(status == 200, "Disposable identity cleanup")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        # Third-party exception strings can contain URLs with ID tokens/API keys.
        safe = str(error) if isinstance(error, CheckFailed) else type(error).__name__
        print(f"Live push check failed ({safe}); sensitive responses were not logged.", file=sys.stderr)
        sys.exit(1)
