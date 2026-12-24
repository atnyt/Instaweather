#!/usr/bin/env python3
"""Set watchdog FCM secrets from a downloaded Firebase service-account JSON.

Usage: set-watchdog-fcm-secrets.py <service-account.json> [--dry-run]

Extracts client_email + private_key + project_id programmatically and pipes
each straight into `wrangler secret put` for instaweather-watchdog.
Values are never printed. On success the JSON file is deleted.
"""
import json, os, subprocess, sys, urllib.request

WRANGLER_DIR = os.path.expanduser("~/workspace/tools/wrangler")
WORKER = "instaweather-watchdog"

def main():
    if len(sys.argv) < 2:
        print("usage: set-watchdog-fcm-secrets.py <service-account.json> [--dry-run]")
        return 2
    path = sys.argv[1]
    dry = "--dry-run" in sys.argv[2:]
    with open(path) as f:
        sa = json.load(f)
    fields = {
        "FCM_PROJECT_ID": sa.get("project_id"),
        "FCM_CLIENT_EMAIL": sa.get("client_email"),
        "FCM_PRIVATE_KEY": sa.get("private_key"),
    }
    missing = [k for k, v in fields.items() if not v]
    if missing:
        print("missing fields:", ",".join(missing))
        return 1
    expected = os.environ.get("EXPECTED_FCM_PROJECT_ID")
    if expected and fields["FCM_PROJECT_ID"] != expected:
        print("project mismatch, refusing")
        return 1
    if dry:
        print("dry-run ok: all fields present, project matches")
        return 0
    for name, value in fields.items():
        r = subprocess.run(
            ["npx", "wrangler", "secret", "put", name, "--name", WORKER],
            input=value.encode(), cwd=WRANGLER_DIR,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        ok = r.returncode == 0 and b"Success" in r.stdout
        print(name, "set" if ok else "FAILED")
        if not ok:
            return 1
    os.remove(path)
    print("service-account json deleted")
    try:
        status_url = os.environ.get("WATCHDOG_STATUS_URL")
        if not status_url:
            print("status check skipped (WATCHDOG_STATUS_URL not set)")
            return 0
        req = urllib.request.Request(status_url)
        if os.environ.get("TEST_SECRET"):
            req.add_header("x-test-secret", os.environ["TEST_SECRET"])
        with urllib.request.urlopen(req, timeout=15) as resp:
            st = json.load(resp)
        print("directPushConfigured:", st.get("directPushConfigured"))
    except Exception as e:
        print("status check failed:", type(e).__name__)
    return 0

if __name__ == "__main__":
    sys.exit(main())
