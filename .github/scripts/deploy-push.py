"""Deploy using runner-only secrets. Never echo cloud API responses on failure."""
import json
import os
from pathlib import Path
import subprocess
import sys


def main():
    raw = os.environ.get("FCM_SERVICE_ACCOUNT_JSON", "")
    try:
        account = json.loads(raw)
        assert account["type"] == "service_account" and account["project_id"] == "flowmindbd"
        assert account["private_key"] and account["client_email"]
    except Exception:
        print("FCM secret is missing or invalid; nothing was deployed.")
        return 1
    directory = Path(__file__).resolve().parents[2] / "push"
    for label, command, data in (
        ("Deploy Worker with SQLite Durable Object", ["npx", "wrangler", "deploy", "--var", "BUILD_REVISION:" + os.environ.get("GITHUB_SHA", "manual")], None),
        ("Set FCM runtime secret", ["npx", "wrangler", "secret", "bulk"], json.dumps({"FCM_SERVICE_ACCOUNT_JSON": raw})),
    ):
        result = subprocess.run(command, cwd=directory, input=data, text=True, capture_output=True)
        if result.returncode:
            # Only fixed messages. The CLI's verbose error can contain account
            # credentials / API response bodies and must not enter Actions logs.
            print(f"{label}: FAIL (exit {result.returncode}). Check Cloudflare Workers Scripts Edit permission and Free-plan Durable Objects availability.")
            return 1
        print(f"{label}: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
