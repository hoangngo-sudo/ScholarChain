#!/usr/bin/env python3
"""Apply the human-authored H9 rule to an identifier-stratum label sheet.

H9 (docs/agent-runs/phase-06/preconditions/decisions.md) is a *human* decision
about how the identifier stratum is labelled. This script does not judge any
pair; it applies the rule mechanically to the evidence the sheet already cites:

  * `SAME`      - at least one identifier scheme agrees on both sides;
  * `DIFFERENT` - no scheme agrees, and at least one scheme has both sides
                  present with different values;
  * otherwise   - `UNDECIDABLE`, and the row is excluded from the gold file
                  because the reader's label vocabulary is closed to SAME and
                  DIFFERENT.

The scheme reported in `notes` is the first deciding scheme in the policy's
authority order (author: orcid, openalex, dblp; work: doi, arxiv, openalex), so
the note is deterministic and reproduces from the sheet alone.

Usage:
  python3 apply-h9-rule.py \
    --sheet <sheet.tsv> --gold-out <gold.tsv> --summary-out <summary.txt>

Exit code 0 on success. The script writes no label it cannot derive from a
cited scheme comparison, and it fails loudly if the evidence string is not in
one of the documented forms.
"""

import argparse
import re
import sys

COLUMNS = [
    "pair_id",
    "entity_kind",
    "record_a_id",
    "record_b_id",
    "identifier_evidence",
    "policy_outcome",
    "policy_score",
    "human_label",
    "human_note",
]

GOLD_HEADER = ["pairKey", "candidateAId", "candidateBId", "label", "reviewer", "reviewedAt", "notes"]

REVIEWER = "Minh Ngo"
REVIEWED_AT = "2026-11-01"

AUTHORITY = {
    "author": ["orcid", "openalex", "dblp"],
    "work": ["doi", "arxiv", "openalex"],
}

AGREE = re.compile(r"^(?P<scheme>[a-z]+)=(?P<value>.*) \(agree\)$")
DISAGREE = re.compile(
    r"^(?P<scheme>[a-z]+) A=(?P<a>.*?) B=(?P<b>.*?) \(disagree\)$")
NO_COMPARISON = re.compile(
    r"^(?P<scheme>[a-z]+) A=(?P<a>.*?) B=(?P<b>.*?) \(no comparison: (?P<reason>[^)]*)\)$")
A_ONLY = re.compile(r"^(?P<scheme>[a-z]+) A=(?P<a>.*) \(B absent\)$")
B_ONLY = re.compile(r"^(?P<scheme>[a-z]+) B=(?P<b>.*) \(A absent\)$")


def parse_clause(clause):
    """Return (scheme, relation) where relation is agree|disagree|partial|uncomparable."""
    match = AGREE.match(clause)
    if match:
        return match.group("scheme"), "agree"
    match = DISAGREE.match(clause)
    if match:
        return match.group("scheme"), "disagree"
    match = NO_COMPARISON.match(clause)
    if match:
        return match.group("scheme"), "uncomparable"
    match = A_ONLY.match(clause)
    if match:
        return match.group("scheme"), "partial"
    match = B_ONLY.match(clause)
    if match:
        return match.group("scheme"), "partial"
    raise SystemExit("unrecognised evidence clause: %r" % clause)


def apply_h9(kind, evidence):
    """Return (label, scheme, relation) or (None, None, reason) for UNDECIDABLE."""
    clauses = [part.strip() for part in evidence.split(";") if part.strip()]
    parsed = [parse_clause(clause) for clause in clauses]
    order = AUTHORITY[kind]
    rank = {scheme: index for index, scheme in enumerate(order)}

    def ordered(relation):
        found = [(rank.get(scheme, len(order)), scheme) for scheme, rel in parsed if rel == relation]
        found.sort()
        return [scheme for _, scheme in found]

    agreeing = ordered("agree")
    if agreeing:
        return "SAME", agreeing[0], "agree"
    disagreeing = ordered("disagree")
    if disagreeing:
        return "DIFFERENT", disagreeing[0], "disagree"
    if any(rel == "uncomparable" for _, rel in parsed):
        return None, None, "no scheme compared: cited values failed normalisation"
    if any(rel == "partial" for _, rel in parsed):
        return None, None, "no scheme has both sides present"
    return None, None, "no identifier evidence cited"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--sheet", required=True)
    parser.add_argument("--gold-out", required=True)
    parser.add_argument("--summary-out", required=True)
    options = parser.parse_args()

    with open(options.sheet, encoding="utf-8") as handle:
        lines = [line for line in handle.read().split("\n") if line.strip()]

    header = lines[0].split("\t")
    if header != COLUMNS:
        raise SystemExit("sheet header does not match the documented nine columns: %r" % header)

    gold_rows = []
    skipped = []
    counts = {"SAME": 0, "DIFFERENT": 0}
    per_kind = {}
    outcome_mix = {}
    method_mix = {}
    both_sided = 0
    one_sided = 0

    for line in lines[1:]:
        cells = line.split("\t")
        if len(cells) != len(COLUMNS):
            raise SystemExit("expected %d columns, found %d" % (len(COLUMNS), len(cells)))
        pair_key, kind, record_a, record_b, evidence, outcome = cells[0:6]
        if cells[7].strip() or cells[8].strip():
            raise SystemExit("row %s already carries a human label; refusing to overwrite" % pair_key)
        label, scheme, relation = apply_h9(kind, evidence)
        clauses = [part.strip() for part in evidence.split(";") if part.strip()]
        relations = [parse_clause(clause)[1] for clause in clauses]
        if any(rel in ("agree", "disagree", "uncomparable") for rel in relations):
            both_sided += 1
        else:
            one_sided += 1
        bucket = per_kind.setdefault(kind, {"SAME": 0, "DIFFERENT": 0, "UNDECIDABLE": 0, "rows": 0})
        bucket["rows"] += 1
        outcome_key = (kind, outcome)
        outcome_mix[outcome_key] = outcome_mix.get(outcome_key, 0) + 1
        if label is None:
            bucket["UNDECIDABLE"] += 1
            skipped.append((pair_key, kind, relation))
        else:
            counts[label] += 1
            bucket[label] += 1
            method_mix[(kind, outcome, label, scheme)] = method_mix.get((kind, outcome, label, scheme), 0) + 1
            gold_rows.append(
                [pair_key, record_a, record_b, label, REVIEWER, REVIEWED_AT,
                 "rule H9: %s(%s) applied mechanically" % (scheme, relation)])

    gold_rows.sort(key=lambda row: row[0])
    with open(options.gold_out, "w", encoding="utf-8", newline="\n") as handle:
        handle.write("\t".join(GOLD_HEADER) + "\n")
        for row in gold_rows:
            handle.write("\t".join(row) + "\n")

    total = len(lines) - 1
    report = []
    report.append("P4 identifier-stratum gold set - H9 rule applied mechanically")
    report.append("sheet: identifier-stratum-label-sheet-200.tsv (9 columns, human_label/human_note empty)")
    report.append("rule: decisions.md H9 (human-authored); applied by entity-resolution-engineer")
    report.append("reviewer of record: %s; reviewedAt: %s" % (REVIEWER, REVIEWED_AT))
    report.append("")
    report.append("rows selected: %d" % total)
    report.append("SAME: %d" % counts["SAME"])
    report.append("DIFFERENT: %d" % counts["DIFFERENT"])
    report.append("UNDECIDABLE skipped: %d" % len(skipped))
    report.append("gold rows written: %d" % len(gold_rows))
    report.append("")
    report.append("evidence shape of the selected rows:")
    report.append("  rows citing at least one both-sided scheme: %d" % both_sided)
    report.append("  rows citing a one-sided identifier only: %d" % one_sided)
    report.append("")
    report.append("per-kind split (rows / SAME / DIFFERENT / UNDECIDABLE):")
    for kind in ("author", "work"):
        bucket = per_kind.get(kind, {"SAME": 0, "DIFFERENT": 0, "UNDECIDABLE": 0, "rows": 0})
        report.append("  %s: %d / %d / %d / %d" % (
            kind, bucket["rows"], bucket["SAME"], bucket["DIFFERENT"], bucket["UNDECIDABLE"]))
    report.append("")
    report.append("policy outcome of the selected rows (kind/outcome: rows):")
    for (kind, outcome) in sorted(outcome_mix):
        report.append("  %s/%s: %d" % (kind, outcome, outcome_mix[(kind, outcome)]))
    report.append("")
    report.append("deciding scheme by (kind/outcome/label/scheme: rows):")
    for key in sorted(method_mix):
        kind, outcome, label, scheme = key
        report.append("  %s/%s/%s/%s: %d" % (kind, outcome, label, scheme, method_mix[key]))
    report.append("")
    report.append("UNDECIDABLE rows (excluded from the gold file):")
    reasons = {}
    for _, kind, reason in skipped:
        reasons[(kind, reason)] = reasons.get((kind, reason), 0) + 1
    for key in sorted(reasons):
        report.append("  %s / %s: %d" % (key[0], key[1], reasons[key]))
    report.append("")
    report.append("Excluded rows are not labelled DIFFERENT and are not scored. The label")
    report.append("vocabulary of GoldSet is closed to SAME and DIFFERENT (H9).")

    with open(options.summary_out, "w", encoding="utf-8", newline="\n") as handle:
        handle.write("\n".join(report) + "\n")

    sys.stdout.write("\n".join(report) + "\n")


if __name__ == "__main__":
    main()
