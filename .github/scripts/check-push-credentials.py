"""Read Cloudflare settings and validate an FCM message without delivering it.

Credentials stay in runner environment/memory. Never log third-party response
bodies or exception messages: either can contain sensitive credential details.
"""

import json
import os
from pathlib import Path
import re
import sys

from google.auth.transport.requests import Request
from google.oauth2 import service_account
import requests


class CheckFailed(Exception):
    """Contains only a fixed, safe diagnostic written by this script."""


def secret(name):
    value = os.environ.get(name, "").strip()
    if not value:
        raise CheckFailed(f"Required repository secret {name} is missing or empty.")
    return value


def check_cloudflare():
    account = secret("CLOUDFLARE_ACCOUNT_ID")
    token = secret("CLOUDFLARE_API_TOKEN")
    if not re.fullmatch(r"[a-fA-F0-9]{32}", account):
        raise CheckFailed("Cloudflare Account ID must be the 32-character account identifier.")
    response = requests.get(
        f"https://api.cloudflare.com/client/v4/accounts/{account}/workers/scripts/cinesync-push/settings",
        headers={"Authorization": f"Bearer {token}"},
        timeout=30,
        allow_redirects=False,
    )
    if response.status_code != 200 or response.json().get("success") is not True:
        raise CheckFailed(
            f"Cloudflare settings check failed (HTTP {response.status_code}). "
            "Check the token, account, and permission for the existing cinesync-push Worker."
        )
    return "Token can read the existing cinesync-push Worker. No deployment was performed."


def check_fcm():
    try:
        info = json.loads(secret("FCM_SERVICE_ACCOUNT_JSON"))
    except json.JSONDecodeError:
        raise CheckFailed("FCM_SERVICE_ACCOUNT_JSON is not valid JSON; store the complete file unchanged.") from None
    if not isinstance(info, dict) or info.get("type") != "service_account":
        raise CheckFailed("FCM_SERVICE_ACCOUNT_JSON must be a service-account key, not google-services.json.")
    config = json.loads(Path("app/src/main/assets/firebase-config.json").read_text())
    project = config.get("projectId", "")
    if not re.fullmatch(r"[a-z][a-z0-9-]{4,61}[a-z0-9]", project):
        raise CheckFailed("CineSync's configured Firebase Project ID is missing or invalid.")
    if info.get("project_id") != project:
        raise CheckFailed("The service-account project does not match CineSync's current Firebase project.")
    try:
        credentials = service_account.Credentials.from_service_account_info(
            info, scopes=["https://www.googleapis.com/auth/firebase.messaging"]
        )
        credentials.refresh(Request())
    except Exception:
        raise CheckFailed(
            "Google service-account authentication failed. Check that the JSON key is complete, active, and enabled."
        ) from None
    print("Google service-account OAuth authentication: PASS", flush=True)
    response = requests.post(
        f"https://fcm.googleapis.com/v1/projects/{project}/messages:send",
        headers={"Authorization": f"Bearer {credentials.token}"},
        json={
            "validate_only": True,
            "message": {
                "topic": "cinesync-credential-check",
                "notification": {
                    "title": "CineSync setup check",
                    "body": "Validation only; this notification is not delivered.",
                },
            },
        },
        timeout=30,
        allow_redirects=False,
    )
    if response.status_code != 200:
        raise CheckFailed(
            f"FCM validation failed (HTTP {response.status_code}). "
            "Check that the Firebase Cloud Messaging API is enabled and the account has FCM send permission."
        )
    return "Google accepted an FCM validate_only send request for CineSync's configured project."


def main():
    results = []
    for name, check in (("Cloudflare Worker access", check_cloudflare), ("FCM send permission", check_fcm)):
        try:
            detail = check()
            passed = True
        except CheckFailed as error:
            detail, passed = str(error), False
        except Exception as error:
            # Do not stringify arbitrary exceptions or include response bodies.
            detail, passed = f"Check could not complete ({type(error).__name__}); credentials were not logged.", False
        print(f"{name}: {'PASS' if passed else 'FAIL'} - {detail}", flush=True)
        results.append((name, passed, detail))
    summary = ["## Push credential validation", "", "| Check | Result | Detail |", "|---|---|---|"]
    summary += [f"| {name} | {'PASS' if passed else 'FAIL'} | {detail} |" for name, passed, detail in results]
    summary += [
        "", "No device notifications were sent; no Worker deployment, secret update, or room-data change was made.",
        "Cloudflare deployment/write permission and Android device delivery are not covered by this check.",
    ]
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        Path(os.environ["GITHUB_STEP_SUMMARY"]).write_text("\n".join(summary) + "\n")
    return 0 if all(passed for _, passed, _ in results) else 1


if __name__ == "__main__":
    sys.exit(main())
