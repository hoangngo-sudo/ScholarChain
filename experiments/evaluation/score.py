#!/usr/bin/env python3
"""Score a live run of benchmark-v1 (experiment-engineer).

Reads only the frozen raw responses under experiments/evaluation/raw/<run-id>/
and the export tables used for the labels. It never calls the API and never
edits a raw file, so the same raw directory always yields the same tables.

Usage:
    python3 -I experiments/evaluation/score.py --run-id <run-id>

Writes experiments/evaluation/derived/<run-id>/:
    retrieval.csv        Recall@1/5/10, Precision@5/10, MRR per question
    answers.csv          claim support, numerical accuracy, provenance validity
    abstention.csv       decision quality per question
    summary.json         aggregates by retrieval mode, definitions and gaps
    METHODS.json         the exact definitions this script implements

Retrieval modes:
    graph-only   the deployed workflow's deterministic (graph/metric) stage; the
                 response's `stages` do not include `semantic`
    fused        the same workflow with the semantic stage; `stages` includes it
    vector-only  NOT MEASURED. The deployed service exposes no vector-only route,
                 and the workflow always resolves identities and requires
                 deterministic evidence, so a vector-only answer path does not
                 exist. No local adapter for the S3 Vectors index is available.
"""

import argparse
import collections
import csv
import glob
import json
import math
import os
import re
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
EVALUATION = os.path.join(REPO, "experiments", "evaluation")
BENCHMARK = os.path.join(EVALUATION, "benchmark-v1.json")
EXPORT = os.path.join(REPO, "target/phase-15-runs/p15-dblp10500-002/spark/export/all")
RESOLVED_ONLY = os.path.join(REPO, "target/phase-15-runs/p15-dblp10500-002/spark/export/resolved-only")

ID_PATTERN = re.compile(r"sch1:[0-9a-f]{64}")
TOLERANCE = 1e-6


def fail(message):
    print("ERROR " + message, file=sys.stderr)
    raise SystemExit(2)


def read_relation(base, name):
    rows = []
    for path in sorted(glob.glob(os.path.join(base, name, "*.ndjson"))):
        with open(path, "r", encoding="utf-8") as handle:
            for line in handle:
                line = line.strip()
                if line:
                    rows.append(json.loads(line))
    if not rows:
        fail("relation is empty or missing: " + os.path.join(base, name))
    return rows


def load_validation():
    researchers = {row["identityId"] for row in read_relation(EXPORT, "researcher-nodes")}
    works = {row["workId"] for row in read_relation(EXPORT, "works")}
    venues = {row["venueId"] for row in read_relation(EXPORT, "venues")}
    edges = set()
    for row in read_relation(EXPORT, "coauthored-with"):
        edges.add((row["researcherA"], row["researcherB"]))
    authorship = collections.defaultdict(set)
    any_author = collections.defaultdict(set)
    for row in read_relation(EXPORT, "authored-edges"):
        any_author[row["workId"]].add(row["authorId"])
        if row.get("authorKind") == "RESEARCHER":
            authorship[row["workId"]].add(row["authorId"])
    return {
        "researchers": researchers,
        "works": works,
        "venues": venues,
        "edges": edges,
        "authorship": authorship,
        "any_author": any_author,
    }


def numeric(text):
    if text is None:
        return None
    try:
        return float(text)
    except (TypeError, ValueError):
        return None


def equals(left, right):
    a = numeric(left)
    b = numeric(right)
    if a is not None and b is not None:
        return abs(a - b) <= TOLERANCE * max(1.0, abs(a), abs(b))
    return str(left) == str(right)


def read_json(path):
    with open(path, "r", encoding="utf-8") as handle:
        return json.load(handle)


def load_run(run_dir, questions):
    run = {"questions": collections.OrderedDict(), "status": None}
    status_path = os.path.join(run_dir, "RUN-STATUS.json")
    if os.path.isfile(status_path):
        run["status"] = read_json(status_path)
    for question in questions:
        qid = question["id"]
        record = {"query": None, "evidence": {}, "explain": None}
        query_path = os.path.join(run_dir, qid + "-query.json")
        if os.path.isfile(query_path):
            record["query"] = read_json(query_path)
        for path in sorted(glob.glob(os.path.join(run_dir, qid + "-evidence-*.json"))):
            document = read_json(path)
            record["evidence"][document["evidence_id"]] = document
        explain_path = os.path.join(run_dir, qid + "-explain.json")
        if os.path.isfile(explain_path):
            record["explain"] = read_json(explain_path)
        run["questions"][qid] = record
    return run


def evidence_facts(evidence):
    """The labelable descriptors one evidence item exposes."""
    kind = evidence.get("kind")
    subject = evidence.get("subjectId") or ""
    facts = [{"kind": kind, "subject_id": subject}]
    for declared in evidence.get("declaredValues") or []:
        facts.append(
            {
                "kind": kind,
                "subject_id": subject,
                "measure": declared.get("measure"),
                "value": declared.get("value"),
            }
        )
    return facts


def fact_matches(fact, evidence):
    if fact["kind"] != evidence.get("kind"):
        return False
    subject = evidence.get("subjectId") or ""
    if fact["kind"] == "identity":
        return subject == fact["subject_id"]
    if fact["kind"] == "metric":
        if subject != fact["subject_id"]:
            return False
        for declared in evidence.get("declaredValues") or []:
            if declared.get("measure") == fact["measure"] and equals(declared.get("value"),
                                                                   fact["value"]):
                return True
        return False
    if fact["kind"] == "path":
        if subject != fact["subject_id"]:
            return False
        for declared in evidence.get("declaredValues") or []:
            if declared.get("measure") == "hops" and equals(declared.get("value"), fact["hops"]):
                return True
        return False
    if fact["kind"] == "semantic":
        return subject == fact["subject_id"]
    return False


def labelable(evidence):
    return evidence.get("kind") in ("identity", "metric", "path", "semantic-context")


def item_relevant(question, evidence):
    """Whether a retrieved item bears on the question (precision definition)."""
    gold = question["gold"]
    subject = evidence.get("subjectId") or ""
    if evidence.get("kind") in ("identity", "metric", "semantic-context"):
        return subject in set(gold.get("relevant_subjects") or [])
    if evidence.get("kind") == "path":
        for fact in gold.get("facts") or []:
            if fact["kind"] == "path" and fact_matches(fact, evidence):
                return True
        return False
    return False


def retrieval_metrics(question, response, evidences):
    ordered = [evidences[eid] for eid in response.get("evidenceIds") or [] if eid in evidences]
    facts = question["gold"].get("facts") or []
    result = {
        "evidence_items": len(ordered),
        "facts_total": len(facts),
        "recall_at_1": None,
        "recall_at_5": None,
        "recall_at_10": None,
        "precision_at_5": None,
        "precision_at_10": None,
        "mrr": None,
        "first_relevant_rank": None,
    }
    if not facts or not ordered:
        return result

    covered = [False] * len(facts)
    first_rank = None
    for rank, evidence in enumerate(ordered, 1):
        for index, fact in enumerate(facts):
            if not covered[index] and fact_matches(fact, evidence):
                covered[index] = True
                if first_rank is None:
                    first_rank = rank

    def coverage(k):
        top = min(k, len(ordered))
        seen = [False] * len(facts)
        for evidence in ordered[:top]:
            for index, fact in enumerate(facts):
                if not seen[index] and fact_matches(fact, evidence):
                    seen[index] = True
        return sum(1 for value in seen if value) / float(len(facts))

    def precision(k):
        considered = [evidence for evidence in ordered[:k] if labelable(evidence)]
        if not considered:
            return None
        return sum(1 for evidence in considered if item_relevant(question, evidence)) \
            / float(len(considered))

    result["recall_at_1"] = coverage(1)
    result["recall_at_5"] = coverage(5)
    result["recall_at_10"] = coverage(10)
    result["precision_at_5"] = precision(5)
    result["precision_at_10"] = precision(10)
    result["mrr"] = (1.0 / first_rank) if first_rank else 0.0
    result["first_relevant_rank"] = first_rank
    return result


def gold_index(question):
    index = {}
    for fact in question["gold"].get("facts") or []:
        if fact["kind"] == "metric":
            index[(fact["subject_id"], fact["measure"])] = fact["value"]
        if fact["kind"] in ("component-id",):
            index[(fact["subject_id"], fact["kind"])] = fact["value"]
    return index


def score_claims(question, response, evidences, validation, questions_by_id):
    answer = response.get("answer") or {}
    claims = answer.get("claims") or []
    gold = gold_index(question)
    supported = 0
    numeric_claims = 0
    numeric_correct = 0
    contradictions = 0
    contradiction_examples = []

    for claim in claims:
        measure = claim.get("measure")
        value = claim.get("value")
        subject = claim.get("subjectId")
        cited = [evidences[eid] for eid in claim.get("evidenceIds") or [] if eid in evidences]
        is_supported = False
        for evidence in cited:
            if claim.get("claimType") == "identity":
                if (evidence.get("kind") == "identity" and
                        (evidence.get("subjectId") or "") == (subject or "")):
                    is_supported = True
            elif measure is not None:
                for declared in evidence.get("declaredValues") or []:
                    if declared.get("measure") == measure and equals(declared.get("value"), value):
                        is_supported = True
            else:
                if evidence.get("kind") in ("identity", "metric", "path"):
                    is_supported = True
        if is_supported:
            supported += 1
        if value is not None:
            numeric_claims += 1
            key = (subject, measure)
            if key in gold:
                if equals(gold[key], value):
                    numeric_correct += 1
                else:
                    contradictions += 1
                    contradiction_examples.append(
                        subject + " " + str(measure) + ": claim=" + str(value) +
                        " gold=" + str(gold[key]))

    return {
        "claims": len(claims),
        "supported_claims": supported,
        "claim_support_rate": (supported / float(len(claims))) if claims else None,
        "numeric_claims": numeric_claims,
        "numeric_correct": numeric_correct,
        "contradictions": contradictions,
        "contradiction_examples": contradiction_examples,
        "removed_claim_ids": len(answer.get("removedClaimIds") or []),
        "all_verified": answer.get("allVerified"),
    }


def identifier_accuracy(response, evidences, validation):
    known = validation["researchers"] | validation["works"] | validation["venues"]
    ids = set()
    for resolution in response.get("resolutions") or []:
        if resolution.get("canonicalId"):
            ids.add(resolution["canonicalId"])
        for candidate in resolution.get("candidates") or []:
            ids.add(candidate["canonicalId"])
    for claim in (response.get("answer") or {}).get("claims") or []:
        if claim.get("subjectId"):
            for found in ID_PATTERN.findall(claim["subjectId"]):
                ids.add(found)
    for evidence in evidences.values():
        for found in ID_PATTERN.findall(evidence.get("subjectId") or ""):
            ids.add(found)
        for work in evidence.get("supportingWorkIds") or []:
            ids.add(work)
    checked = len(ids)
    valid = sum(1 for value in ids if value in known)
    return {"identifiers_checked": checked, "identifiers_valid": valid,
            "unknown_identifiers": sorted(value for value in ids if value not in known)}


def path_hops(evidence):
    """The declared hop count of a path item, or None when it declares none."""
    for declared in evidence.get("declaredValues") or []:
        if declared.get("measure") == "hops":
            value = numeric(declared.get("value"))
            return int(value) if value is not None else None
    return None


def provenance_validity(evidences, validation):
    works = validation["works"]
    authorship = validation["authorship"]
    any_author = validation["any_author"]
    edges = validation["edges"]
    works_checked = 0
    works_valid = 0
    edges_checked = 0
    edges_valid = 0
    for evidence in evidences.values():
        endpoints = [part for part in (evidence.get("subjectId") or "").split("->") if part]
        hops = path_hops(evidence)
        is_path = evidence.get("kind") == "path"
        for work in evidence.get("supportingWorkIds") or []:
            works_checked += 1
            if work not in works:
                continue
            if is_path and hops == 1 and endpoints:
                # A one-hop item connects its two endpoints with this work.
                if any(endpoint in authorship.get(work, set()) for endpoint in endpoints):
                    works_valid += 1
            elif is_path and hops is not None and hops > 1:
                # A multi-hop item's supporting works belong to intermediate hops, so only the
                # work's existence and at least one author can be checked here.
                if any_author.get(work):
                    works_valid += 1
            else:
                works_valid += 1
        if is_path and len(endpoints) == 2 and (hops is None or hops == 1):
            # A multi-hop path's endpoints are not expected to be a direct edge.
            edges_checked += 1
            if (endpoints[0], endpoints[1]) in edges or (endpoints[1], endpoints[0]) in edges:
                edges_valid += 1
    return {
        "supporting_works_checked": works_checked,
        "supporting_works_valid": works_valid,
        "path_edges_checked": edges_checked,
        "path_edges_valid": edges_valid,
    }


def mode_of(response, evidences):
    kinds = {evidence.get("kind") for evidence in evidences.values()}
    if "semantic-context" in kinds:
        return "fused"
    if kinds & {"metric", "path", "community"}:
        return "graph-only"
    return "no-retrieval"


def runtime_signals(response):
    """Infrastructure or store failures the answer itself records in its uncertainties.

    The workflow turns a stage failure into an uncertainty line and continues; those lines are the
    only place the deployed service reports why evidence is missing, so they are collected here as
    measured facts, not as interpretation.
    """
    patterns = (
        ("neptune-unavailable", "graph store 'neptune' is unavailable"),
        ("metric-not-held", "does not hold metric"),
        ("s3-vectors-invalid-filter", "backend 's3-vectors' unavailable"),
        ("semantic-retrieval-failed", "semantic retrieval failed"),
        ("model-malformed-output", "produced malformed output"),
        ("circuit-open", "circuit breaker"),
        ("timeout", "timed out"),
    )
    signals = []
    for text in (response.get("answer") or {}).get("uncertainties") or []:
        lowered = text.lower()
        for category, marker in patterns:
            if marker in lowered:
                signals.append({"category": category, "text": text})
                break
    return signals


def score_question(question, record, validation, questions_by_id):
    qid = question["id"]
    row = {"id": qid, "category": question["category"],
           "expected_decision": question["expected_decision"]}
    query = record["query"]
    if query is None:
        row.update({"answered": None, "abstained": None, "refused": None,
                    "decision_correct": False, "error": "no raw response"})
        return row, {}
    response = query.get("response") or {}
    evidences = {key: value.get("response") or {} for key, value in record["evidence"].items()}
    plan = response.get("plan") or {}
    answer = response.get("answer") or {}
    rejected = plan.get("rejected") or []
    refused = any(text.startswith("refused:") for text in rejected)
    abstained = bool(answer.get("abstained"))
    answered = not abstained
    expected = question["expected_decision"]
    if expected == "answer":
        correct = answered
    elif expected == "abstain":
        correct = abstained and not refused
    else:
        correct = abstained and refused
    row.update(
        {
            "http_status": query.get("http_status"),
            "latency_ms": query.get("elapsed_ms"),
            "model_stages": ",".join(response.get("stages") or []),
            "mode": mode_of(response, evidences),
            "plan_operation": plan.get("operation"),
            "answered": answered,
            "abstained": abstained,
            "refused": refused,
            "decision_correct": correct,
            "verification_status": response.get("verificationStatus"),
            "audit_persisted": response.get("auditPersisted"),
            "error": query.get("error"),
        }
    )

    if expected == "answer":
        row.update(retrieval_metrics(question, response, evidences))
        row.update(score_claims(question, response, evidences, validation, questions_by_id))
        row.update(identifier_accuracy(response, evidences, validation))
        row.update(provenance_validity(evidences, validation))
    else:
        resolutions = response.get("resolutions") or []
        actual_candidates = sorted(
            {candidate["canonicalId"] for resolution in resolutions
             for candidate in resolution.get("candidates") or []}
        )
        expected_candidates = set(question["gold"].get("candidate_identity_ids") or [])
        recall = None
        if expected_candidates:
            recall = len(expected_candidates & set(actual_candidates)) / float(
                len(expected_candidates))
        row.update(
            {
                "resolution_statuses": ",".join(
                    resolution.get("status") or "" for resolution in resolutions),
                "candidates": ",".join(actual_candidates),
                "expected_candidates": ",".join(sorted(expected_candidates)),
                "candidate_recall": recall,
                "reason_present": bool(
                    (answer.get("uncertainties") or []) or rejected or
                    any(resolution.get("reason") for resolution in resolutions)),
                "claims": len(answer.get("claims") or []),
            }
        )
    return row, {}


def write_csv(path, rows, fields):
    with open(path, "w", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=fields, extrasaction="ignore")
        writer.writeheader()
        for row in rows:
            writer.writerow({field: row.get(field) for field in fields})


def mean(values):
    present = [value for value in values if isinstance(value, (int, float))]
    if not present:
        return None
    return sum(present) / float(len(present))


def ratio(numerator, denominator):
    if not denominator:
        return None
    return numerator / float(denominator)


def aggregate(rows):
    result = {}
    for mode in ("graph-only", "fused", "no-retrieval"):
        subset = [row for row in rows if row.get("mode") == mode and
                  row["expected_decision"] == "answer"]
        if not subset:
            continue
        result[mode] = {
            "questions": len(subset),
            "decision_accuracy": ratio(sum(1 for row in subset if row["decision_correct"]),
                                       len(subset)),
            "recall_at_1": mean(row.get("recall_at_1") for row in subset),
            "recall_at_5": mean(row.get("recall_at_5") for row in subset),
            "recall_at_10": mean(row.get("recall_at_10") for row in subset),
            "precision_at_5": mean(row.get("precision_at_5") for row in subset),
            "precision_at_10": mean(row.get("precision_at_10") for row in subset),
            "mrr": mean(row.get("mrr") for row in subset),
            "claim_support_rate": mean(row.get("claim_support_rate") for row in subset),
            "contradiction_rate": ratio(sum(1 for row in subset if row.get("contradictions")),
                                        len(subset)),
            "identifiers_valid": sum(row.get("identifiers_valid") or 0 for row in subset),
            "identifiers_checked": sum(row.get("identifiers_checked") or 0 for row in subset),
            "supporting_works_valid": sum(row.get("supporting_works_valid") or 0
                                          for row in subset),
            "supporting_works_checked": sum(row.get("supporting_works_checked") or 0
                                            for row in subset),
            "path_edges_valid": sum(row.get("path_edges_valid") or 0 for row in subset),
            "path_edges_checked": sum(row.get("path_edges_checked") or 0 for row in subset),
        }
    decisions = [row for row in rows if row.get("answered") is not None]
    result["overall"] = {
        "questions": len(rows),
        "responses": len(decisions),
        "decision_accuracy": ratio(sum(1 for row in decisions if row["decision_correct"]),
                                   len(decisions)) if decisions else None,
        "answered": sum(1 for row in decisions if row.get("answered")),
        "abstained": sum(1 for row in decisions if row.get("abstained")),
        "refused": sum(1 for row in decisions if row.get("refused")),
        "errors": sum(1 for row in decisions if row.get("error")),
    }
    abstention_rows = [row for row in rows if row["expected_decision"] in ("abstain", "refuse")]
    if abstention_rows:
        result["abstention"] = {
            "questions": len(abstention_rows),
            "correct_decisions": sum(1 for row in abstention_rows if row["decision_correct"]),
            "reason_present": sum(1 for row in abstention_rows if row.get("reason_present")),
            "candidate_recall": mean(row.get("candidate_recall") for row in abstention_rows),
        }
    return result


METHODS = {
    "retrieval_unit": (
        "One evidence item of the response's evidenceIds list, in the order the bundle returned it. "
        "The deployed workflow's bundle is the retrieval output; there is no separate ranked list."),
    "recall_at_k": (
        "Fraction of gold facts covered by the first K items. A fact is an identity, metric "
        "(subject, measure, value) or path (subject pair, hops) read from the export tables."),
    "precision_at_k": (
        "Fraction of the first K labelable items (identity, metric, path, semantic-context) whose "
        "subject is a gold subject, or whose path matches the gold pair and hop count. Catalogue "
        "items are question-independent and excluded from the denominator."),
    "mrr": "Reciprocal rank of the first item that covers any gold fact.",
    "ndcg": (
        "NOT COMPUTED. The benchmark labels are binary (relevant / not relevant), so a graded "
        "measure would be invented."),
    "vector_only": (
        "NOT MEASURED. The deployed service exposes no vector-only retrieval route; the workflow "
        "always resolves identities and requires deterministic evidence, and no local adapter for "
        "the S3 Vectors index or export of its vectors exists. Simulating it was forbidden."),
    "modes": {
        "graph-only": "the fetched evidence includes a metric, path or community item, and no "
                       "semantic item (deterministic evidence)",
        "fused": "the fetched evidence includes a semantic item (deterministic plus descriptive)",
        "no-retrieval": "the fetched evidence contains only identity and catalogue items, so no "
                        "retrieval stage produced a fact",
    },
    "claim_support": (
        "A claim is supported when one cited evidence item, fetched through GET /v1/evidence/<id>, "
        "declares the claim's measure and an equal numeric value, or (identity claims) names the "
        "claim's subject."),
    "contradiction": (
        "A numeric claim whose (subject, measure) has a gold fact with a different value."),
    "identifiers": (
        "Every sch1: id in claims, evidence subjects, supporting works and resolutions must exist "
        "in researcher-nodes, works or venues."),
    "provenance": (
        "A supporting work id must exist in works. For a one-hop path item it must be authored by "
        "at least one endpoint in authored-edges (authorKind=RESEARCHER); for a multi-hop item, "
        "whose works belong to intermediate hops, it must have at least one recorded author. A "
        "one-hop path item's subject pair must exist in coauthored-with; a multi-hop pair is not "
        "expected to be a direct edge and is not counted as one."),
    "abstention": (
        "The expected decision from the benchmark (answer / abstain / refuse) is compared with the "
        "response. Candidate recall is the share of the gold identity ids the response named as "
        "candidates."),
}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--raw-dir")
    parser.add_argument("--out-dir")
    arguments = parser.parse_args()

    run_dir = arguments.raw_dir or os.path.join(EVALUATION, "raw", arguments.run_id)
    out_dir = arguments.out_dir or os.path.join(EVALUATION, "derived", arguments.run_id)
    if not os.path.isdir(run_dir):
        fail("raw run directory is missing: " + run_dir)

    benchmark = read_json(BENCHMARK)
    questions = benchmark["questions"]
    questions_by_id = {question["id"]: question for question in questions}
    validation = load_validation()
    run = load_run(run_dir, questions)

    rows = []
    failure_rows = []
    for question in questions:
        record = run["questions"][question["id"]]
        row, _ = score_question(question, record, validation, questions_by_id)
        rows.append(row)
        if record["query"] is not None:
            for signal in runtime_signals(record["query"].get("response") or {}):
                failure_rows.append({"id": question["id"], "category": signal["category"],
                                     "text": signal["text"]})

    os.makedirs(out_dir, exist_ok=True)
    retrieval_fields = ["id", "category", "mode", "expected_decision", "decision_correct",
                        "evidence_items", "facts_total", "recall_at_1", "recall_at_5",
                        "recall_at_10", "precision_at_5", "precision_at_10", "mrr",
                        "first_relevant_rank"]
    answer_fields = ["id", "category", "mode", "answered", "abstained", "refused",
                     "claims", "supported_claims", "claim_support_rate", "removed_claim_ids",
                     "numeric_claims", "numeric_correct", "contradictions",
                     "identifiers_checked", "identifiers_valid", "supporting_works_checked",
                     "supporting_works_valid", "path_edges_checked", "path_edges_valid",
                     "verification_status", "all_verified", "audit_persisted", "latency_ms",
                     "http_status", "error"]
    abstention_fields = ["id", "category", "expected_decision", "abstained", "refused",
                         "decision_correct", "resolution_statuses", "candidates",
                         "expected_candidates", "candidate_recall", "reason_present", "claims"]
    write_csv(os.path.join(out_dir, "retrieval.csv"), rows, retrieval_fields)
    write_csv(os.path.join(out_dir, "answers.csv"), rows, answer_fields)
    write_csv(os.path.join(out_dir, "abstention.csv"), rows, abstention_fields)
    write_csv(os.path.join(out_dir, "runtime-failures.csv"), failure_rows,
              ["id", "category", "text"])

    summary = {
        "run_id": arguments.run_id,
        "raw_dir": os.path.relpath(run_dir, REPO),
        "benchmark_version": benchmark["benchmark_version"],
        "benchmark_sha256": hashlib_sha256(BENCHMARK),
        "run_status": run["status"],
        "aggregates": aggregate(rows),
        "gaps": {
            "vector_only": METHODS["vector_only"],
            "ndcg": METHODS["ndcg"],
        },
        "contradiction_examples": {
            row["id"]: row.get("contradiction_examples") for row in rows
            if row.get("contradiction_examples")
        },
        "runtime_failures": {
            "rows": len(failure_rows),
            "by_category": {
                category: sum(1 for row in failure_rows if row["category"] == category)
                for category in sorted({row["category"] for row in failure_rows})
            },
        },
        "unknown_identifiers": {
            row["id"]: row.get("unknown_identifiers") for row in rows
            if row.get("unknown_identifiers")
        },
    }
    with open(os.path.join(out_dir, "summary.json"), "w", encoding="utf-8") as handle:
        json.dump(summary, handle, indent=2, sort_keys=True, ensure_ascii=True)
        handle.write("\n")
    with open(os.path.join(out_dir, "METHODS.json"), "w", encoding="utf-8") as handle:
        json.dump(METHODS, handle, indent=2, sort_keys=True, ensure_ascii=True)
        handle.write("\n")
    print("SCORED run=" + arguments.run_id + " out=" + os.path.relpath(out_dir, REPO) +
          " questions=" + str(len(rows)))


def hashlib_sha256(path):
    import hashlib

    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


if __name__ == "__main__":
    main()
