#!/usr/bin/env python3
"""Derive the elasticity tables from one run's raw files (reproducible; raw files are only read).

Usage:
    python3 -I experiments/elasticity/summarize.py --run experiments/elasticity/raw/<run dir>

Writes experiments/elasticity/derived/<run dir name>/:
    per-minute.csv  one row per UTC minute: requests, errors, p50/p95/p99 latency (ms), task IPs seen,
                    CPU average and maximum (%), memory average (%)
    summary.md      stage totals, latency percentiles per stage, every scaling activity and alarm
                    state change with its UTC time, and the observed scale-out and scale-in
All timestamps are UTC, taken from the same clock sources the raw files name.
"""
import argparse
import collections
import csv
import datetime as dt
import json
import os
import sys


def pct(values, p):
    if not values:
        return ""
    s = sorted(values)
    k = max(0, min(len(s) - 1, int(round(p / 100.0 * (len(s) - 1)))))
    return str(s[k])


def minute(ts):
    """The UTC minute "YYYY-MM-DDTHH:MMZ" of a timestamp. CloudWatch values come back from the AWS
    CLI in the caller's local zone (for example "-06:00"), so an offset is converted to UTC first;
    the load generator's own times are already UTC ("...Z")."""
    text = str(ts).strip()
    if text.endswith("Z"):
        return text[:16] + "Z"
    parsed = dt.datetime.fromisoformat(text)
    if parsed.tzinfo is None:
        raise ValueError("timestamp without a time zone: " + text)
    return parsed.astimezone(dt.timezone.utc).strftime("%Y-%m-%dT%H:%MZ")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--run", required=True)
    a = ap.parse_args()
    run_dir = a.run.rstrip("/")
    name = os.path.basename(run_dir)
    repo = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(run_dir + "/x")))))
    out = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(run_dir))), "derived", name)
    os.makedirs(out, exist_ok=True)

    run = json.load(open(os.path.join(run_dir, "run.json")))
    reqs = list(csv.DictReader(open(os.path.join(run_dir, "requests.csv"))))
    ips = list(csv.DictReader(open(os.path.join(run_dir, "task-ips.csv"))))
    cw = json.load(open(os.path.join(run_dir, "cloudwatch.json")))["result"]
    acts = json.load(open(os.path.join(run_dir, "scaling-activities.json"))).get("ScalingActivities", [])
    alarms = json.load(open(os.path.join(run_dir, "alarms.json")))

    # Run 01 has no `kind` column: every request was a query.
    for r in reqs:
        r.setdefault("kind", "query")
        if not r["kind"]:
            r["kind"] = "query"
    # A request kind may declare the status it expects (run 03's light request is a 404 by design).
    expected = {k: str(v.get("expect_status", 200))
                for k, v in run["manifest"]["workload"].get("requests", {}).items()}
    per = collections.defaultdict(lambda: {"lat": [], "err": 0, "n": 0, "ips": 0, "q": [], "qerr": 0})
    for r in reqs:
        b = per[minute(r["utc_start"])]
        b["n"] += 1
        b["lat"].append(int(r["latency_ms"]))
        if r["http_status"] != expected.get(r["kind"], "200"):
            b["err"] += 1
        if r["kind"] == "query":
            b["q"].append(int(r["latency_ms"]))
            if r["http_status"] != expected.get("query", "200"):
                b["qerr"] += 1
    for row in ips:
        b = per[minute(row["utc"])]
        b["ips"] = max(b["ips"], int(row["task_count"]))
    series = {}
    for res in cw.get("MetricDataResults", []):
        series[res["Id"]] = {minute(t): v for t, v in zip(res["Timestamps"], res["Values"])}
    keys = sorted(set(per) | set().union(*[set(v) for v in series.values()] or [set()]))

    with open(os.path.join(out, "per-minute.csv"), "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["utc_minute", "requests", "unexpected_status", "p50_ms", "p95_ms", "p99_ms", "query_requests",
                    "query_errors", "query_p50_ms", "query_p95_ms", "task_ips_seen", "cpu_avg_pct",
                    "cpu_max_pct", "mem_avg_pct"])
        for k in keys:
            b = per.get(k, {"lat": [], "err": 0, "n": 0, "ips": "", "q": [], "qerr": 0})
            fmt = lambda sid: ("%.1f" % series[sid][k]) if sid in series and k in series[sid] else ""
            w.writerow([k, b["n"], b["err"], pct(b["lat"], 50), pct(b["lat"], 95), pct(b["lat"], 99),
                        len(b["q"]), b["qerr"], pct(b["q"], 50), pct(b["q"], 95),
                        b["ips"], fmt("cpuaverage"), fmt("cpumaximum"), fmt("memaverage")])

    by_stage = collections.defaultdict(list)
    errors = collections.Counter()
    ok_by_stage = collections.Counter()
    for r in reqs:
        by_stage[(r["stage"], r["kind"])].append(int(r["latency_ms"]))
        if r["http_status"] == expected.get(r["kind"], "200"):
            ok_by_stage[(r["stage"], r["kind"])] += 1
        else:
            errors[(r["stage"], r["kind"], r["http_status"] or r["error"])] += 1
    caps = run["manifest"]["workload"].get("max_requests") or {
        "query": run["manifest"]["workload"].get("max_total_requests")}

    lines = ["# Elasticity run %s" % name, "",
             "Derived by `experiments/elasticity/summarize.py` from `experiments/elasticity/raw/%s/`." % name, "",
             "- Commit: `%s`" % run["git_commit"], "- UTC: %s to %s" % (run["utc_start"], run["utc_end"]),
             "- Requests sent: %s (caps %s)" % (json.dumps(run.get("requests_sent_by_kind", run["requests_sent"])),
                                                  json.dumps(caps)),
             "- Clock offset, AWS minus this host (s): before %s, after %s" % (
                 json.dumps(run.get("clock_offset_before", "not measured")),
                 json.dumps(run.get("clock_offset_after", "not measured"))),
             "", "## Stages", "",
             "| Stage | Kind | Clients | UTC start | UTC end | Requests | Expected status | p50 ms | p95 ms | p99 ms |",
             "|---|---|---|---|---|---|---|---|---|---|"]
    for s in run["stages"]:
        mix = s.get("mix") or ({"query": s["clients"]} if s["clients"] else {})
        for kind in sorted(mix) or [""]:
            lat = by_stage.get((s["name"], kind), [])
            lines.append("| %s | %s | %s | %s | %s | %d | %d | %s | %s | %s |" % (
                s["name"], kind or "idle", mix.get(kind, 0), s["utc_start"], s["utc_end"], len(lat),
                ok_by_stage.get((s["name"], kind), 0), pct(lat, 50), pct(lat, 95), pct(lat, 99)))
    lines += ["", "## Unexpected responses (not the kind's expected status)", ""]
    lines += ["- %s / %s: %s × %d" % (st, kd, code, n) for (st, kd, code), n in sorted(errors.items())] or ["- none"]
    lines += ["", "## Scaling activities (Application Auto Scaling)", ""]
    for act in sorted(acts, key=lambda x: str(x.get("StartTime"))):
        lines.append("- %s → %s: %s (%s)" % (act.get("StartTime"), act.get("EndTime"), act.get("Description"),
                                              act.get("StatusCode")))
    if not acts:
        lines.append("- none recorded")
    lines += ["", "## Alarm state changes", ""]
    for alarm_name, hist in alarms.get("state_history", {}).items():
        for item in sorted(hist.get("AlarmHistoryItems", []), key=lambda x: str(x.get("Timestamp"))):
            lines.append("- %s %s: %s" % (item.get("Timestamp"), alarm_name, item.get("HistorySummary")))
    # Direction comes from the desired-count sequence ("Setting desired count to N."), starting
    # from the policy minimum, because the activity text does not say "increase" or "decrease".
    import re
    previous = run["manifest"].get("scaling_policy", {}).get("variables", {}).get("runner_autoscaling_min", 1)
    outs, ins = [], []
    for act in sorted(acts, key=lambda x: str(x.get("StartTime"))):
        found = re.search(r"desired count to (\d+)", str(act.get("Description", "")))
        if not found or act.get("StatusCode") != "Successful":
            continue
        count = int(found.group(1))
        if count > previous:
            outs.append(act)
        elif count < previous:
            ins.append(act)
        previous = count
    lines += ["", "## Result", "",
              "- Scale-out events: %d" % len(outs), "- Scale-in events: %d" % len(ins),
              "- Gate (at least one of each): %s" % ("MET" if outs and ins else "NOT MET"), ""]
    with open(os.path.join(out, "summary.md"), "w") as f:
        f.write("\n".join(lines))
    print("SUMMARY out=%s scale_out=%d scale_in=%d" % (os.path.relpath(out, repo), len(outs), len(ins)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
