#!/usr/bin/env python3
"""Phase 15 elasticity load generator (experiment-engineer).

Drives the ECS runner service stage by stage as the manifest says and writes one CSV row per request.
There is no load balancer (Phase 12 Option A), so the task IPs are rediscovered every
`task_ip_refresh_seconds` through read-only AWS CLI calls and clients spread requests over all of
them: a task the scaler adds starts receiving traffic.

Request kinds (manifest `workload.requests`; run 01's manifest has none and means `query` only):
    query  POST /v1/query with a question and a fresh Idempotency-Key (the real LLM workflow)
    light  a lightweight authenticated GET with no LLM call (run 02: GET /v1/graph/nodes/<id>, a
           Neptune read), used to load the service's CPU; `paths` lists the ids it cycles through
A stage either names `clients` (that many `query` clients, the run-01 form) or a `mix`, for example
{"light": 30, "query": 2}. Each kind has its own request cap (`workload.max_requests`).

Clock: WSL2 clocks drift, so before and after the run the offset between this host's clock and AWS's
is measured from the HTTP `Date` header of the regional STS endpoint and stored in run.json. Every
timestamp written is this host's UTC clock; the offset says how far it may be from CloudWatch's.

Usage (the human runs it; the API token comes only from the environment):
    python3 -I experiments/elasticity/load_test.py --manifest experiments/elasticity/<manifest>.json \
        --profile scholarchain-deploy [--dry-run]

The token is never printed, logged or written. Raw output goes to a new directory
experiments/elasticity/raw/<experiment>-<UTC start>/ and is never rewritten.
"""
import argparse
import csv
import datetime as dt
import email.utils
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


def clock_offset(region, samples=5):
    """Seconds by which AWS's clock is ahead of this host's (Date header, 1 s resolution)."""
    readings = []
    for _ in range(samples):
        before = time.time()
        try:
            with urllib.request.urlopen(urllib.request.Request(
                    "https://sts.%s.amazonaws.com/" % region, method="HEAD"), timeout=10) as resp:
                date = resp.headers.get("Date")
        except urllib.error.HTTPError as e:  # any status still carries a Date header
            date = e.headers.get("Date")
        except Exception as e:
            return {"error": type(e).__name__}
        after = time.time()
        server = email.utils.parsedate_to_datetime(date).timestamp()
        readings.append(server - (before + after) / 2.0)
        time.sleep(0.3)
    readings.sort()
    return {"median_seconds": round(readings[len(readings) // 2], 3), "min": round(readings[0], 3),
            "max": round(readings[-1], 3), "samples": len(readings), "resolution_seconds": 1.0,
            "source": "HTTP Date header of https://sts.%s.amazonaws.com/" % region}


class Shared:
    def __init__(self, caps):
        self.lock = threading.Lock()
        self.ips = []
        self.cycle = iter(())
        self.caps = dict(caps)
        self.sent = {k: 0 for k in caps}
        self.capped = {k: False for k in caps}
        self.done = threading.Event()  # ends the IP refresher at the end of the run

    def set_ips(self, ips):
        with self.lock:
            if ips and ips != self.ips:
                self.ips = list(ips)
                self.cycle = itertools.cycle(self.ips)

    def next_ip(self):
        with self.lock:
            return next(self.cycle, None)

    def take_ticket(self, kind):
        with self.lock:
            if self.sent[kind] >= self.caps[kind]:
                self.capped[kind] = True
                return False
            self.sent[kind] += 1
            return True

    def total(self):
        with self.lock:
            return sum(self.sent.values())


def one_request(spec, ip, port, token, question, timeout, path):
    headers = {"Authorization": "Bearer " + token}
    data = None
    if spec["method"] == "POST":
        data = json.dumps({"question": question}).encode()
        headers["Content-Type"] = "application/json"
        headers["Idempotency-Key"] = "elastic-" + uuid.uuid4().hex
    req = urllib.request.Request("http://%s:%d%s" % (ip, port, path), data=data,
                                 method=spec["method"], headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            resp.read()
            return resp.status, ""
    except urllib.error.HTTPError as e:
        return e.code, ""
    except Exception as e:  # timeouts, resets: recorded, never hidden
        return 0, type(e).__name__


def client(kind, shared, writer, wlock, stage, clients, deadline, cfg, token):
    spec = cfg["requests"][kind]
    questions = itertools.cycle(cfg["questions"])
    paths = itertools.cycle(spec.get("paths") or [spec["path"]])  # a GET spec may cycle several ids
    while time.time() < deadline and not shared.capped[kind]:
        ip = shared.next_ip()
        if ip is None:
            time.sleep(1)
            continue
        if not shared.take_ticket(kind):
            return
        start = time.time()
        status, error = one_request(spec, ip, cfg["port"], token, next(questions), cfg["timeouts"][kind],
                                    next(paths))
        end = time.time()
        with wlock:
            writer.writerow([utc(start), utc(end), int((end - start) * 1000), status, error, ip, stage, clients,
                             kind])


def stage_mix(stage):
    """The clients per kind of one stage; the run-01 form `clients: n` means n query clients."""
    if "mix" in stage:
        return {k: int(v) for k, v in stage["mix"].items() if int(v) > 0}
    return {"query": int(stage.get("clients", 0))} if int(stage.get("clients", 0)) > 0 else {}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--manifest", required=True)
    ap.add_argument("--profile", default="scholarchain-deploy")
    ap.add_argument("--dry-run", action="store_true", help="discover task IPs and print the plan; send nothing")
    a = ap.parse_args()

    m = json.load(open(a.manifest))
    w, svc = m["workload"], m["service"]
    requests = w.get("requests", {"query": {"method": "POST", "path": "/v1/query"}})
    caps = w.get("max_requests", {"query": w.get("max_total_requests", 0)})
    timeouts = {k: requests[k].get("timeout_seconds", w.get("request_timeout_seconds", 60)) for k in requests}
    cfg = {"questions": w["questions"], "requests": requests, "timeouts": timeouts, "port": svc["port"]}
    for stage in w["stages"]:
        unknown = set(stage_mix(stage)) - set(requests)
        if unknown or not set(stage_mix(stage)) <= set(caps):
            print("ERROR: stage %s uses a kind without a request spec or cap: %s" % (stage["name"], sorted(unknown)),
                  file=sys.stderr)
            return 2
    ips = discover_task_ips(a.profile, m["region"], svc["cluster"], svc["service"])
    total_s = sum(s["seconds"] for s in w["stages"])
    print("PLAN experiment=%s stages=%s total_seconds=%d caps=%s task_ips=%d" % (
        m["experiment"], ",".join("%s:%s:%ds" % (s["name"], "+".join("%s%d" % (k, n) for k, n in
                                                                    stage_mix(s).items()) or "idle", s["seconds"])
                                  for s in w["stages"]), total_s, json.dumps(caps), len(ips)))
    if a.dry_run:
        print("CLOCK offset " + json.dumps(clock_offset(m["region"])))
        return 0
    token = os.environ.get("SCHOLARCHAIN_API_TOKEN", "")
    if len(token) < 16:
        print("ERROR: SCHOLARCHAIN_API_TOKEN is not set (16+ characters expected)", file=sys.stderr)
        return 2
    if not ips:
        print("ERROR: no RUNNING task with a public IP", file=sys.stderr)
        return 2

    offset_before = clock_offset(m["region"])
    started = time.time()
    out = os.path.join(REPO, "experiments", "elasticity", "raw",
                       m["experiment"] + "-" + dt.datetime.utcfromtimestamp(started).strftime("%Y%m%dT%H%M%SZ"))
    os.makedirs(out, exist_ok=False)
    commit = subprocess.run(["git", "-C", REPO, "rev-parse", "HEAD"], capture_output=True, text=True).stdout.strip()
    print("CLOCK offset_before " + json.dumps(offset_before), flush=True)

    shared = Shared(caps)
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
    writer.writerow(["utc_start", "utc_end", "latency_ms", "http_status", "error", "task_ip", "stage", "clients",
                     "kind"])
    wlock = threading.Lock()
    refresh_thread = threading.Thread(target=refresher, daemon=True)
    refresh_thread.start()

    stage_log = []
    for stage in w["stages"]:
        mix = stage_mix(stage)
        clients = sum(mix.values())
        s_start = time.time()
        deadline = s_start + stage["seconds"]
        print("STAGE %s mix=%s start=%s" % (stage["name"], json.dumps(mix), utc(s_start)), flush=True)
        threads = [threading.Thread(target=client, args=(kind, shared, writer, wlock, stage["name"], clients,
                                                         deadline, cfg, token))
                   for kind, n in mix.items() for _ in range(n)]
        for t in threads:
            t.start()
        while time.time() < deadline:
            time.sleep(min(10, max(0, deadline - time.time())))
            rf.flush()
            print("  %s sent=%s task_ips=%d" % (utc(), json.dumps(shared.sent), len(shared.ips)), flush=True)
        for t in threads:
            t.join()
        stage_log.append({"name": stage["name"], "mix": mix, "clients": clients, "utc_start": utc(s_start),
                          "utc_end": utc()})
        for kind in mix:
            if shared.capped[kind]:
                print("CAP reached for %s: %d requests; that kind sends nothing more" % (kind, caps[kind]))

    shared.done.set()
    refresh_thread.join(timeout=60)
    rf.close()
    ipf.close()
    ended = time.time()
    offset_after = clock_offset(m["region"])
    print("CLOCK offset_after " + json.dumps(offset_after), flush=True)
    with open(os.path.join(out, "run.json"), "w") as f:
        json.dump({"manifest": m, "git_commit": commit, "utc_start": utc(started), "utc_end": utc(ended),
                   "requests_sent": shared.total(), "requests_sent_by_kind": shared.sent, "stages": stage_log,
                   "clock_offset_before": offset_before, "clock_offset_after": offset_after}, f, indent=2)
    print("LOAD_DONE out=%s sent=%s utc_end=%s" % (os.path.relpath(out, REPO), json.dumps(shared.sent), utc(ended)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
