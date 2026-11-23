#!/usr/bin/env python3
"""Phase 15 elasticity load generator (experiment-engineer).

Drives POST /v1/query against every running task of the ECS runner service, stage by stage as the
manifest says, and writes one CSV row per request. There is no load balancer (Phase 12 Option A), so
the task IPs are rediscovered every `task_ip_refresh_seconds` through read-only AWS CLI calls and the
clients spread requests over all of them: a task the scaler adds starts receiving traffic.

Usage (the human runs it; the API token comes only from the environment):
    read -s SCHOLARCHAIN_API_TOKEN; export SCHOLARCHAIN_API_TOKEN
    python3 -I experiments/elasticity/load_test.py --manifest experiments/elasticity/manifest.json \
        --profile scholarchain-deploy [--dry-run]

The token is never printed, logged or written. Raw output goes to a new directory
experiments/elasticity/raw/<experiment>-<UTC start>/ and is never rewritten.
"""
import argparse
import csv
import datetime as dt
import itertools
import json
import os
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
import uuid

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


def utc(ts=None):
    return dt.datetime.fromtimestamp(ts if ts is not None else time.time(), dt.timezone.utc).strftime(
        "%Y-%m-%dT%H:%M:%S.%fZ")[:-4] + "Z"


def aws_json(profile, region, *args):
    cmd = ["aws", "--region", region, "--output", "json"] + (["--profile", profile] if profile else []) + list(args)
    out = subprocess.run(cmd, check=True, capture_output=True, text=True).stdout
    return json.loads(out) if out.strip() else {}


def discover_task_ips(profile, region, cluster, service):
    """Public IPs of the service's RUNNING tasks (read-only ECS and EC2 calls)."""
    arns = aws_json(profile, region, "ecs", "list-tasks", "--cluster", cluster, "--service-name", service,
                    "--desired-status", "RUNNING").get("taskArns", [])
    if not arns:
        return []
    tasks = aws_json(profile, region, "ecs", "describe-tasks", "--cluster", cluster, "--tasks", *arns)["tasks"]
    enis = []
    for task in tasks:
        if task.get("lastStatus") != "RUNNING":
            continue
        for att in task.get("attachments", []):
            for d in att.get("details", []):
                if d.get("name") == "networkInterfaceId":
                    enis.append(d["value"])
    if not enis:
        return []
    nis = aws_json(profile, region, "ec2", "describe-network-interfaces", "--network-interface-ids", *enis)
    return sorted(n["Association"]["PublicIp"] for n in nis["NetworkInterfaces"] if n.get("Association"))


class Shared:
    def __init__(self):
        self.lock = threading.Lock()
        self.ips = []
        self.cycle = iter(())
        self.sent = 0
        self.done = threading.Event()  # ends the IP refresher at the end of the run
        self.capped = False  # set once max_total_requests is reached

    def set_ips(self, ips):
        with self.lock:
            if ips and ips != self.ips:
                self.ips = list(ips)
                self.cycle = itertools.cycle(self.ips)

    def next_ip(self):
        with self.lock:
            return next(self.cycle, None)

    def take_ticket(self, cap):
        with self.lock:
            if self.sent >= cap:
                self.capped = True
                return False
            self.sent += 1
            return True


def one_request(ip, port, token, question, timeout):
    body = json.dumps({"question": question}).encode()
    req = urllib.request.Request(
        "http://%s:%d/v1/query" % (ip, port), data=body, method="POST",
        headers={"Authorization": "Bearer " + token, "Content-Type": "application/json",
                 "Idempotency-Key": "elastic-" + uuid.uuid4().hex})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            resp.read()
            return resp.status, ""
    except urllib.error.HTTPError as e:
        return e.code, ""
    except Exception as e:  # timeouts, resets: recorded, never hidden
        return 0, type(e).__name__


def client(shared, writer, wlock, stage, clients, deadline, cfg, token):
    questions = itertools.cycle(cfg["questions"])
    while time.time() < deadline and not shared.capped:
        ip = shared.next_ip()
        if ip is None:
            time.sleep(1)
            continue
        if not shared.take_ticket(cfg["max_total_requests"]):
            return
        start = time.time()
        status, error = one_request(ip, cfg["port"], token, next(questions), cfg["request_timeout_seconds"])
        end = time.time()
        with wlock:
            writer.writerow([utc(start), utc(end), int((end - start) * 1000), status, error, ip, stage, clients])


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--manifest", required=True)
    ap.add_argument("--profile", default="scholarchain-deploy")
    ap.add_argument("--dry-run", action="store_true", help="discover task IPs and print the plan; send nothing")
    a = ap.parse_args()

    m = json.load(open(a.manifest))
    w, svc = m["workload"], m["service"]
    cfg = {"questions": w["questions"], "max_total_requests": w["max_total_requests"],
           "request_timeout_seconds": w["request_timeout_seconds"], "port": svc["port"]}
    ips = discover_task_ips(a.profile, m["region"], svc["cluster"], svc["service"])
    total_s = sum(s["seconds"] for s in w["stages"])
    print("PLAN experiment=%s stages=%s total_seconds=%d cap=%d task_ips=%d" % (
        m["experiment"], ",".join("%s:%dx%ds" % (s["name"], s["clients"], s["seconds"]) for s in w["stages"]),
        total_s, w["max_total_requests"], len(ips)))
    if a.dry_run:
        return 0
    token = os.environ.get("SCHOLARCHAIN_API_TOKEN", "")
    if len(token) < 16:
        print("ERROR: SCHOLARCHAIN_API_TOKEN is not set (16+ characters expected)", file=sys.stderr)
        return 2
    if not ips:
        print("ERROR: no RUNNING task with a public IP", file=sys.stderr)
        return 2

    started = time.time()
    out = os.path.join(REPO, "experiments", "elasticity", "raw",
                       m["experiment"] + "-" + dt.datetime.utcfromtimestamp(started).strftime("%Y%m%dT%H%M%SZ"))
    os.makedirs(out, exist_ok=False)
    commit = subprocess.run(["git", "-C", REPO, "rev-parse", "HEAD"], capture_output=True, text=True).stdout.strip()

    shared = Shared()
    shared.set_ips(ips)
    ipf = open(os.path.join(out, "task-ips.csv"), "w", newline="")
    ipw = csv.writer(ipf)
    ipw.writerow(["utc", "task_count", "task_ips"])
    ipw.writerow([utc(), len(ips), " ".join(ips)])

    def refresher():
        while not shared.done.wait(w["task_ip_refresh_seconds"]):
            try:
                found = discover_task_ips(a.profile, m["region"], svc["cluster"], svc["service"])
                shared.set_ips(found)
                ipw.writerow([utc(), len(found), " ".join(found)])
                ipf.flush()
            except Exception as e:
                ipw.writerow([utc(), -1, "refresh failed: " + type(e).__name__])

    rf = open(os.path.join(out, "requests.csv"), "w", newline="")
    writer = csv.writer(rf)
    writer.writerow(["utc_start", "utc_end", "latency_ms", "http_status", "error", "task_ip", "stage", "clients"])
    wlock = threading.Lock()
    refresh_thread = threading.Thread(target=refresher, daemon=True)
    refresh_thread.start()

    stage_log = []
    for stage in w["stages"]:
        s_start = time.time()
        deadline = s_start + stage["seconds"]
        print("STAGE %s clients=%d start=%s" % (stage["name"], stage["clients"], utc(s_start)), flush=True)
        threads = [threading.Thread(target=client, args=(shared, writer, wlock, stage["name"], stage["clients"],
                                                         deadline, cfg, token)) for _ in range(stage["clients"])]
        for t in threads:
            t.start()
        while time.time() < deadline:
            time.sleep(min(10, max(0, deadline - time.time())))
            rf.flush()
            print("  %s sent=%d task_ips=%d" % (utc(), shared.sent, len(shared.ips)), flush=True)
        for t in threads:
            t.join()
        stage_log.append({"name": stage["name"], "clients": stage["clients"], "utc_start": utc(s_start),
                          "utc_end": utc()})
        if shared.capped and stage["clients"] > 0:
            print("CAP reached: max_total_requests=%d; later load stages send nothing" % w["max_total_requests"])

    shared.done.set()
    refresh_thread.join(timeout=60)
    rf.close()
    ipf.close()
    ended = time.time()
    with open(os.path.join(out, "run.json"), "w") as f:
        json.dump({"manifest": m, "git_commit": commit, "utc_start": utc(started), "utc_end": utc(ended),
                   "requests_sent": shared.sent, "stages": stage_log}, f, indent=2)
    print("LOAD_DONE out=%s sent=%d utc_end=%s" % (os.path.relpath(out, REPO), shared.sent, utc(ended)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
