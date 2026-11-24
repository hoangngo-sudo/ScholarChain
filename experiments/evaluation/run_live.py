#!/usr/bin/env python3
"""Run benchmark-v1 against the deployed service and freeze the raw responses.

Phase 16, experiment-engineer. The base URL and the bearer token come from the
environment (SCHOLARCHAIN_BASE_URL, SCHOLARCHAIN_API_TOKEN). The token is never
printed, logged or written: it is read once and placed only in the Authorization
header.

Usage:
    export SCHOLARCHAIN_BASE_URL=http://<task-ip>:8080
    export SCHOLARCHAIN_API_TOKEN=...            # never echo this value
    python3 -I experiments/evaluation/run_live.py --run-id phase16-eval-001

    # discover the task IP read-only instead of setting the URL:
    python3 -I experiments/evaluation/run_live.py --run-id phase16-eval-001 --discover

    # space /v1/query calls so the runtime's embedding provider is not overloaded
    # (Voyage allows 3 embedding requests/min; one semantic explanation uses two):
    python3 -I experiments/evaluation/run_live.py --run-id phase16-eval-003 --query-interval 45

Each run writes experiments/evaluation/raw/<run-id>/ once and refuses to reuse a
directory. Per question:
    <QID>-query.json            request metadata, status, body, timing
    <QID>-evidence-<id>.json    one GET /v1/evidence/<id> per returned evidence id
    <QID>-explain.json          GET /v1/explain/<queryId> (audit projection)
and RUN-STATUS.json at the end. A failed request is recorded, never retried into
a different result, and the run continues so a partial result is preserved.
"""

import argparse
import datetime as dt
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
EVALUATION = os.path.join(REPO, "experiments", "evaluation")
BENCHMARK = os.path.join(EVALUATION, "benchmark-v1.json")

CLUSTER = "scholarchain-dev-cluster"
SERVICE = "scholarchain-dev-runner"
REGION = "us-east-2"
PORT = 8080


def utc_now():
    return dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def git_sha():
    try:
        return subprocess.run(["git", "-C", REPO, "rev-parse", "HEAD"], check=True,
                              capture_output=True, text=True).stdout.strip()
    except Exception:
        return None


def discover_base_url():
    """Read-only ECS/EC2 discovery of the single RUNNING task's public IP."""
    def aws(*arguments):
        completed = subprocess.run(["aws", "--region", REGION, "--output", "json"] + list(arguments),
                                   check=True, capture_output=True, text=True)
        return json.loads(completed.stdout) if completed.stdout.strip() else {}

    task_arns = aws("ecs", "list-tasks", "--cluster", CLUSTER, "--service-name", SERVICE,
                    "--desired-status", "RUNNING").get("taskArns", [])
    if not task_arns:
        raise SystemExit("ERROR no RUNNING task for " + SERVICE)
    tasks = aws("ecs", "describe-tasks", "--cluster", CLUSTER, "--tasks", *task_arns)["tasks"]
    interfaces = []
    for task in tasks:
        if task.get("lastStatus") != "RUNNING":
            continue
        for attachment in task.get("attachments", []):
            for detail in attachment.get("details", []):
                if detail.get("name") == "networkInterfaceId":
                    interfaces.append(detail["value"])
    if not interfaces:
        raise SystemExit("ERROR no network interface on the RUNNING task")
    described = aws("ec2", "describe-network-interfaces", "--network-interface-ids", *interfaces)
    addresses = sorted(item["Association"]["PublicIp"] for item in described["NetworkInterfaces"]
                       if item.get("Association"))
    if not addresses:
        raise SystemExit("ERROR no public IP on the RUNNING task")
    return "http://" + addresses[0] + ":" + str(PORT), addresses


class Pacer:
    """Evenly spaced requests, so the service's per-minute limiter is respected."""

    def __init__(self, per_minute):
        self.interval = 60.0 / float(per_minute)
        self.last = 0.0

    def wait(self):
        now = time.monotonic()
        delay = self.interval - (now - self.last)
        if delay > 0:
            time.sleep(delay)
        self.last = time.monotonic()


def call(method, url, token, payload, timeout, pacer, retries=3, extra_headers=None):
    headers = {"Authorization": "Bearer " + token, "Accept": "application/json"}
    if extra_headers:
        headers.update(extra_headers)
    data = None
    if payload is not None:
        data = json.dumps(payload).encode("utf-8")
        headers["Content-Type"] = "application/json"
    started = time.monotonic()
    attempt = 0
    while True:
        pacer.wait()
        attempt += 1
        request = urllib.request.Request(url, data=data, method=method, headers=headers)
        try:
            with urllib.request.urlopen(request, timeout=timeout) as response:
                body = response.read().decode("utf-8", "replace")
                return {
                    "http_status": response.status,
                    "elapsed_ms": int((time.monotonic() - started) * 1000),
                    "attempts": attempt,
                    "body": body,
                    "response": json.loads(body) if body.strip() else None,
                    "error": None,
                }
        except urllib.error.HTTPError as error:
            body = error.read().decode("utf-8", "replace")
            if error.code == 429 and attempt <= retries:
                time.sleep(5.0 * attempt)
                continue
            return {
                "http_status": error.code,
                "elapsed_ms": int((time.monotonic() - started) * 1000),
                "attempts": attempt,
                "body": body,
                "response": json.loads(body) if body.strip() else None,
                "error": "HTTP " + str(error.code),
            }
        except Exception as error:  # timeouts, resets, DNS
            if attempt <= retries:
                time.sleep(2.0 * attempt)
                continue
            return {
                "http_status": 0,
                "elapsed_ms": int((time.monotonic() - started) * 1000),
                "attempts": attempt,
                "body": None,
                "response": None,
                "error": type(error).__name__,
            }


def write_json(path, document):
    with open(path, "w", encoding="utf-8") as handle:
        json.dump(document, handle, indent=2, sort_keys=True, ensure_ascii=True)
        handle.write("\n")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--discover", action="store_true",
                        help="discover the task public IP read-only through the AWS CLI")
    parser.add_argument("--base-url", default=os.environ.get("SCHOLARCHAIN_BASE_URL"))
    parser.add_argument("--per-minute", type=int, default=50,
                        help="request pacing; stay under the service limit of 60 requests/min")
    parser.add_argument("--query-interval", type=float, default=0.0,
                        help="minimum idle seconds between the end of one /v1/query and the start "
                             "of the next, so the runtime's embedding provider (Voyage, 3 "
                             "requests/min) is not overloaded; 0 keeps plain --per-minute pacing")
    parser.add_argument("--timeout", type=int, default=120)
    parser.add_argument("--only", nargs="*", help="run only these question ids")
    parser.add_argument("--token-file",
                        help="read the token from this file (first line); the file is never echoed. "
                             "The environment variable is used when both are given")
    arguments = parser.parse_args()

    token = os.environ.get("SCHOLARCHAIN_API_TOKEN")
    token_source = "environment"
    if not token and arguments.token_file:
        try:
            with open(arguments.token_file, "r", encoding="utf-8") as handle:
                token = handle.readline().strip()
            token_source = "file " + os.path.relpath(arguments.token_file, REPO)
        except OSError as error:
            raise SystemExit("BLOCKED-ON OWNER=human: cannot read --token-file: " +
                             type(error).__name__)
    if not token:
        raise SystemExit("BLOCKED-ON OWNER=human: SCHOLARCHAIN_API_TOKEN is not set in this shell "
                         "and --token-file was not given")
    base_url = arguments.base_url
    addresses = []
    if arguments.discover:
        base_url, addresses = discover_base_url()
    if not base_url:
        raise SystemExit("BLOCKED-ON OWNER=human: SCHOLARCHAIN_BASE_URL is not set and "
                         "--discover was not given")
    base_url = base_url.rstrip("/")

    run_dir = os.path.join(EVALUATION, "raw", arguments.run_id)
    if os.path.exists(run_dir):
        raise SystemExit("ERROR raw run directory already exists: " + run_dir +
                         " (raw output is immutable; choose a new run id)")

    benchmark = json.load(open(BENCHMARK, "r", encoding="utf-8"))
    selected = benchmark["questions"]
    if arguments.only:
        selected = [question for question in selected if question["id"] in set(arguments.only)]
        if not selected:
            raise SystemExit("ERROR --only matched no question")

    os.makedirs(run_dir)

    pacer = Pacer(arguments.per_minute)
    started = utc_now()
    counts = {"questions": 0, "query_ok": 0, "query_failed": 0, "evidence_ok": 0,
              "evidence_failed": 0, "explain_ok": 0, "explain_failed": 0,
              "query_retry_attempts": 0, "evidence_retry_attempts": 0,
              "explain_retry_attempts": 0}
    previous_query_finished = None

    for question in selected:
        qid = question["id"]
        counts["questions"] += 1
        if arguments.query_interval > 0 and previous_query_finished is not None:
            delay = arguments.query_interval - (time.monotonic() - previous_query_finished)
            if delay > 0:
                print("WAIT " + qid + " query_interval_sleep_s=" + ("%.1f" % delay))
                time.sleep(delay)
        payload = {"question": question["question"]}
        idempotency_key = "phase16-" + arguments.run_id + "-" + qid
        result = call("POST", base_url + "/v1/query", token, payload, arguments.timeout, pacer,
                      extra_headers={"Idempotency-Key": idempotency_key})
        record = {
            "question_id": qid,
            "question": question["question"],
            "request": {"method": "POST", "path": "/v1/query",
                        "body": payload,
                        "idempotency_key": idempotency_key},
            "http_status": result["http_status"],
            "elapsed_ms": result["elapsed_ms"],
            "attempts": result["attempts"],
            "error": result["error"],
            "response": result["response"],
            "raw_body": result["body"] if result["response"] is None else None,
            "recorded_utc": utc_now(),
        }
        write_json(os.path.join(run_dir, qid + "-query.json"), record)
        counts["query_retry_attempts"] += result["attempts"] - 1
        previous_query_finished = time.monotonic()

        response = result["response"] or {}
        if result["http_status"] == 200 and response:
            counts["query_ok"] += 1
            for evidence_id in response.get("evidenceIds") or []:
                fetched = call("GET", base_url + "/v1/evidence/" + evidence_id, token, None,
                               arguments.timeout, pacer)
                write_json(
                    os.path.join(run_dir, qid + "-evidence-" + evidence_id + ".json"),
                    {
                        "question_id": qid,
                        "evidence_id": evidence_id,
                        "http_status": fetched["http_status"],
                        "error": fetched["error"],
                        "response": fetched["response"],
                        "recorded_utc": utc_now(),
                    },
                )
                counts["evidence_retry_attempts"] += fetched["attempts"] - 1
                if fetched["http_status"] == 200:
                    counts["evidence_ok"] += 1
                else:
                    counts["evidence_failed"] += 1
            query_id = response.get("queryId")
            if query_id:
                explained = call("GET", base_url + "/v1/explain/" + query_id, token, None,
                                 arguments.timeout, pacer)
                write_json(
                    os.path.join(run_dir, qid + "-explain.json"),
                    {
                        "question_id": qid,
                        "query_id": query_id,
                        "http_status": explained["http_status"],
                        "error": explained["error"],
                        "response": explained["response"],
                        "recorded_utc": utc_now(),
                    },
                )
                counts["explain_retry_attempts"] += explained["attempts"] - 1
                if explained["http_status"] == 200:
                    counts["explain_ok"] += 1
                else:
                    counts["explain_failed"] += 1
        else:
            counts["query_failed"] += 1
        print("RAN " + qid + " status=" + str(result["http_status"]) +
              " elapsed_ms=" + str(result["elapsed_ms"]))

    status = {
        "run_id": arguments.run_id,
        "benchmark_version": benchmark["benchmark_version"],
        "benchmark_path": os.path.relpath(BENCHMARK, REPO),
        "base_url": base_url,
        "task_public_ips": addresses,
        "question_filter": arguments.only,
        "counts": counts,
        "started_utc": started,
        "finished_utc": utc_now(),
        "git_sha": git_sha(),
        "python": sys.version.split()[0],
        "per_minute": arguments.per_minute,
        "query_interval_seconds": arguments.query_interval,
        "timeout_seconds": arguments.timeout,
        "token_source": token_source,
    }
    write_json(os.path.join(run_dir, "RUN-STATUS.json"), status)
    print("LOAD_DONE out=" + os.path.relpath(run_dir, REPO) + " " + json.dumps(counts))
    return 0


if __name__ == "__main__":
    sys.exit(main())
