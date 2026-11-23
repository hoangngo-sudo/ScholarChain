#!/usr/bin/env python3
"""Collect the AWS side of an elasticity run (read-only), into the run's raw directory.

Usage:
    python3 -I experiments/elasticity/collect_metrics.py --run experiments/elasticity/raw/<run dir> \
        [--profile scholarchain-deploy] [--pad-minutes 5]

Reads run.json for the run's UTC window, pads it, and writes (once; an existing file is refused):
    cloudwatch.json          AWS/ECS CPUUtilization and MemoryUtilization, 60 s, Average and Maximum
    scaling-activities.json  Application Auto Scaling activities for the service
    alarms.json              the TargetTracking-* alarms of the service and their state history
    service-events.json      ECS service events (deployments, "has started/stopped N tasks")
Every call is a read: get-metric-data, describe-scaling-activities, describe-alarms,
describe-alarm-history, describe-services.
"""
import argparse
import datetime as dt
import json
import os
import subprocess
import sys


def aws_json(profile, region, *args):
    cmd = ["aws", "--region", region, "--output", "json"] + (["--profile", profile] if profile else []) + list(args)
    return json.loads(subprocess.run(cmd, check=True, capture_output=True, text=True).stdout or "{}")


def parse_utc(text):
    return dt.datetime.strptime(text.rstrip("Z")[:19], "%Y-%m-%dT%H:%M:%S").replace(tzinfo=dt.timezone.utc)


def write_once(path, value):
    if os.path.exists(path):
        raise SystemExit("refusing to overwrite raw file " + path)
    with open(path, "w") as f:
        json.dump(value, f, indent=2, default=str)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--run", required=True)
    ap.add_argument("--profile", default="scholarchain-deploy")
    ap.add_argument("--pad-minutes", type=int, default=5)
    a = ap.parse_args()

    run = json.load(open(os.path.join(a.run, "run.json")))
    m = run["manifest"]
    region, cluster, service = m["region"], m["service"]["cluster"], m["service"]["service"]
    pad = dt.timedelta(minutes=a.pad_minutes)
    start = parse_utc(run["utc_start"]) - pad
    end = parse_utc(run["utc_end"]) + pad
    iso = lambda t: t.strftime("%Y-%m-%dT%H:%M:%SZ")

    dims = [{"Name": "ClusterName", "Value": cluster}, {"Name": "ServiceName", "Value": service}]
    queries = []
    for metric in ("CPUUtilization", "MemoryUtilization"):
        for stat in ("Average", "Maximum"):
            queries.append({"Id": (metric[:3] + stat).lower(), "Label": metric + " " + stat,
                            "MetricStat": {"Metric": {"Namespace": "AWS/ECS", "MetricName": metric,
                                                      "Dimensions": dims}, "Period": 60, "Stat": stat}})
    metrics = aws_json(a.profile, region, "cloudwatch", "get-metric-data", "--start-time", iso(start),
                       "--end-time", iso(end), "--scan-by", "TimestampAscending",
                       "--metric-data-queries", json.dumps(queries))
    write_once(os.path.join(a.run, "cloudwatch.json"),
               {"window_utc": [iso(start), iso(end)], "result": metrics})

    resource = "service/%s/%s" % (cluster, service)
    activities = aws_json(a.profile, region, "application-autoscaling", "describe-scaling-activities",
                          "--service-namespace", "ecs", "--resource-id", resource)
    write_once(os.path.join(a.run, "scaling-activities.json"), activities)

    alarms = aws_json(a.profile, region, "cloudwatch", "describe-alarms",
                      "--alarm-name-prefix", "TargetTracking-" + resource)
    history = {}
    for alarm in alarms.get("MetricAlarms", []):
        history[alarm["AlarmName"]] = aws_json(
            a.profile, region, "cloudwatch", "describe-alarm-history", "--alarm-name", alarm["AlarmName"],
            "--history-item-type", "StateUpdate", "--start-date", iso(start), "--end-date", iso(end))
    write_once(os.path.join(a.run, "alarms.json"), {"alarms": alarms, "state_history": history})

    services = aws_json(a.profile, region, "ecs", "describe-services", "--cluster", cluster, "--services", service)
    events = [e for s in services.get("services", []) for e in s.get("events", [])
              if start <= dt.datetime.fromisoformat(str(e["createdAt"])).astimezone(dt.timezone.utc) <= end]
    write_once(os.path.join(a.run, "service-events.json"), {"window_utc": [iso(start), iso(end)], "events": events})

    print("COLLECTED run=%s cpu_points=%d activities=%d alarms=%d events=%d" % (
        os.path.basename(a.run.rstrip("/")),
        len(next((r["Values"] for r in metrics.get("MetricDataResults", []) if r["Id"] == "cpuaverage"), [])),
        len(activities.get("ScalingActivities", [])), len(alarms.get("MetricAlarms", [])), len(events)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
