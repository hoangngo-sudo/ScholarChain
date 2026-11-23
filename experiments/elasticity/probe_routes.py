#!/usr/bin/env python3
"""Probe which read routes of the live runner succeed, before choosing a load (experiment-engineer).

Usage (the human runs it; the API token comes only from the environment and is never printed):
    python3 -I experiments/elasticity/probe_routes.py [--profile scholarchain-deploy] [--repeat 3]

For each candidate it prints the HTTP status, the latency and, on an error, the response's error code
and message (the API's own JSON error body; it carries no secret).
"""
import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from load_test import discover_task_ips  # noqa: E402  (same read-only discovery)

HIGH = "sch1:ffc0385d9902b17f711bb5c267f1f36d14674770c32394433e88d4278eb18881"  # 62 works
LOW = "sch1:00357893f90345fbd79fbae999f4fc8a2a689221dd82a98a2e781962faf38ee8"  # 2 works
CANDIDATES = [
    ("node, best-connected", "/v1/graph/nodes/" + HIGH),
    ("node, 2-work researcher", "/v1/graph/nodes/" + LOW),
    ("neighbors depth 1, best-connected", "/v1/graph/nodes/" + HIGH + "/neighbors?depth=1&limit=10"),
    ("neighbors depth 1, 2-work researcher", "/v1/graph/nodes/" + LOW + "/neighbors?depth=1&limit=10"),
    ("evidence, unknown id", "/v1/evidence/ev-0000000000000000"),
]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--profile", default="scholarchain-deploy")
    ap.add_argument("--repeat", type=int, default=3)
    a = ap.parse_args()
    token = os.environ.get("SCHOLARCHAIN_API_TOKEN", "")
    if len(token) < 16:
        print("ERROR: SCHOLARCHAIN_API_TOKEN is not set", file=sys.stderr)
        return 2
    ips = discover_task_ips(a.profile, "us-east-2", "scholarchain-dev-cluster", "scholarchain-dev-runner")
    if not ips:
        print("ERROR: no running task", file=sys.stderr)
        return 2
    print("task ip:", ips[0])
    for label, path in CANDIDATES:
        for _ in range(a.repeat):
            req = urllib.request.Request("http://%s:8080%s" % (ips[0], path),
                                         headers={"Authorization": "Bearer " + token})
            start = time.time()
            detail = ""
            try:
                with urllib.request.urlopen(req, timeout=20) as resp:
                    body = resp.read()
                    status = resp.status
                    detail = "%d bytes" % len(body)
            except urllib.error.HTTPError as e:
                status = e.code
                try:
                    err = json.loads(e.read() or b"{}")
                    err = err.get("error", err)
                    detail = "%s: %s" % (err.get("code"), str(err.get("message"))[:120])
                except Exception:
                    detail = "(no JSON body)"
            except Exception as e:
                status, detail = 0, type(e).__name__
            print("%-38s HTTP %s %6d ms  %s" % (label, status, (time.time() - start) * 1000, detail))
    return 0


if __name__ == "__main__":
    sys.exit(main())
