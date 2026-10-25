#!/usr/bin/env python3
"""datasets/scripts/validate_manifest.py

Offline, deterministic validation of the ScholarChain dataset artifacts.

Prints exactly one PASS/FAIL line per check and exits non-zero if any check
fails. No network access. No writes. Standard library only.

The YAML parser below intentionally supports only the subset used by
datasets/dataset-manifest.yaml and datasets/candidates.yaml:

  * block mappings with "key: value" or "key:" + nested block
  * block sequences with "- value" or "- key: value"
  * double-quoted single-line scalars (with \\" and \\\\ escapes)
  * plain scalars: true / false / null / integers / bare strings
  * full-line "#" comments and blank lines

Anchors, aliases, flow collections ([...], {...}), block scalars (| and >) and
tabs are rejected loudly rather than silently mis-parsed. A manifest feature
that this validator cannot read must be a hard error, because a silently
ignored field is a silent loss of evidence.
"""

from __future__ import annotations

import ast
import hashlib
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
DATASETS_ROOT = os.path.dirname(HERE)

MANIFEST_PATH = os.path.join(DATASETS_ROOT, "dataset-manifest.yaml")
CANDIDATES_PATH = os.path.join(DATASETS_ROOT, "candidates.yaml")
CHECKSUM_PATH = os.path.join(DATASETS_ROOT, "checksums", "samples.sha256")
SAMPLES_README = os.path.join(DATASETS_ROOT, "samples", "README.md")
LICENSES_DIR = os.path.join(DATASETS_ROOT, "licenses")
SCHEMAS_DIR = os.path.join(DATASETS_ROOT, "schemas")
SCRIPT_DIR = os.path.join(DATASETS_ROOT, "scripts")
FETCH_SCRIPT = os.path.join(SCRIPT_DIR, "fetch_sample.sh")
GENERATE_SCRIPT = os.path.join(SCRIPT_DIR, "generate_sample.py")

SELECTED_IDS = ["dblp", "openalex", "orcid", "crossref", "opencitations"]
CANDIDATE_IDS = ["arxiv", "semantic_scholar", "papers_with_code"]
ACCESS_DATE = "2026-10-24"
SAMPLE_SIZE_CAP = 1048576
FILE_SIZE_CAP = 262144
ALLOWED_EVIDENCE = {"observed", "documented", "unverified"}

REQUIRED_TOP = [
    "manifest_version",
    "schema_version",
    "owner",
    "access_date",
    "raw_bucket_template",
    "datasets",
]

REQUIRED_DATASET_FIELDS = [
    "id",
    "name",
    "required",
    "purpose",
    "source_url",
    "documentation_urls",
    "license",
    "snapshot_date",
    "snapshot_precision",
    "retrieval",
    "format",
    "size",
    "raw_prefix",
    "integrity",
    "schema_version",
    "schema_note",
    "selected_subset_rule",
    "incremental_update_strategy",
    "linkage_fields",
    "privacy",
    "limitations",
    "validation_commands",
    "owning_agent",
    "evidence_status",
    "evidence_observed",
    "evidence_documented",
    "evidence_unverified",
]

NESTED_REQUIRED = {
    "license": ["status", "statement", "url", "access_date"],
    "retrieval": ["command", "script", "bounded_only"],
    "format": ["container", "compression", "encoding"],
    "size": ["expected", "expected_label", "observed", "observed_label"],
    "integrity": ["policy", "algorithm", "location"],
}

URL_RE = re.compile(r"https?://[^\s\"'<>`]+")
DATE_RE = re.compile(r"^\d{4}(-\d{2}(-\d{2})?)?$")
DENIED_URL_PATTERNS = [
    re.compile(r"\.tar\.gz($|\?)", re.I),
    re.compile(r"\.tar($|\?)", re.I),
    re.compile(r"\.zip($|\?)", re.I),
    re.compile(r"\.xml\.gz($|\?)", re.I),
    re.compile(r"\.jsonl\.gz($|\?)", re.I),
    re.compile(r"\.csv\.gz($|\?)", re.I),
    re.compile(r"^s3://", re.I),
    re.compile(r"no-sign-request", re.I),
]


class YamlSubsetError(Exception):
    pass


# ---------------------------------------------------------------------------
# Minimal YAML-subset parser
# ---------------------------------------------------------------------------


def _scalar(raw, lineno):
    if raw.startswith('"'):
        if not raw.endswith('"') or len(raw) < 2:
            raise YamlSubsetError("line %d: unterminated quoted scalar" % lineno)
        body = raw[1:-1]
        out = []
        i = 0
        while i < len(body):
            ch = body[i]
            if ch == "\\":
                if i + 1 >= len(body):
                    raise YamlSubsetError("line %d: dangling escape" % lineno)
                nxt = body[i + 1]
                if nxt == '"':
                    out.append('"')
                elif nxt == "\\":
                    out.append("\\")
                else:
                    raise YamlSubsetError(
                        "line %d: unsupported escape \\%s" % (lineno, nxt)
                    )
                i += 2
                continue
            if ch == '"':
                raise YamlSubsetError(
                    "line %d: unescaped double quote inside quoted scalar" % lineno
                )
            out.append(ch)
            i += 1
        return "".join(out)

    if raw[0] in "[{|>&*!%@`'":
        raise YamlSubsetError(
            "line %d: unsupported YAML construct starting with %r" % (lineno, raw[0])
        )
    if raw in ("true", "false"):
        return raw == "true"
    if raw in ("null", "~"):
        return None
    if re.fullmatch(r"-?\d+", raw):
        return int(raw)
    return raw


def _looks_like_key(body):
    return re.match(r"^[A-Za-z0-9_.\-]+\s*:(\s|$)", body) is not None


def _parse_map(entries, i, indent):
    result = {}
    while i < len(entries):
        ind, content, lineno = entries[i]
        if ind < indent:
            break
        if ind > indent:
            raise YamlSubsetError(
                "line %d: unexpected indentation (expected %d, found %d)"
                % (lineno, indent, ind)
            )
        if content.startswith("-"):
            break
        key, sep, rest = content.partition(":")
        if not sep:
            raise YamlSubsetError("line %d: expected 'key: value'" % lineno)
        key = key.strip()
        if not re.fullmatch(r"[A-Za-z0-9_.\-]+", key):
            raise YamlSubsetError("line %d: invalid key %r" % (lineno, key))
        if key in result:
            raise YamlSubsetError("line %d: duplicate key %r" % (lineno, key))
        rest = rest.strip()
        if rest == "":
            i += 1
            if i < len(entries) and entries[i][0] > indent:
                value, i = _parse_block(entries, i, entries[i][0])
            else:
                value = None
        else:
            value = _scalar(rest, lineno)
            i += 1
        result[key] = value
    return result, i


def _parse_seq(entries, i, indent):
    items = []
    while i < len(entries):
        ind, content, lineno = entries[i]
        if ind < indent:
            break
        if ind > indent:
            raise YamlSubsetError(
                "line %d: unexpected indentation in sequence" % lineno
            )
        if not content.startswith("-"):
            break
        body = content[1:]
        if body and not body.startswith(" "):
            raise YamlSubsetError("line %d: malformed sequence marker" % lineno)
        body = body.strip()
        if body == "":
            i += 1
            if i < len(entries) and entries[i][0] > indent:
                value, i = _parse_block(entries, i, entries[i][0])
            else:
                value = None
        elif _looks_like_key(body):
            sub = [(indent + 2, body, lineno)]
            i += 1
            while i < len(entries) and entries[i][0] > indent:
                sub.append(entries[i])
                i += 1
            value, consumed = _parse_map(sub, 0, indent + 2)
            if consumed != len(sub):
                raise YamlSubsetError(
                    "line %d: sequence item block was not fully consumed" % lineno
                )
        else:
            value = _scalar(body, lineno)
            i += 1
        items.append(value)
    return items, i


def _parse_block(entries, i, indent):
    if entries[i][1].startswith("-"):
        return _parse_seq(entries, i, indent)
    return _parse_map(entries, i, indent)


def load_yaml(path):
    with open(path, "r", encoding="utf-8") as fh:
        text = fh.read()
    entries = []
    for lineno, raw in enumerate(text.splitlines(), 1):
        if "\t" in raw:
            raise YamlSubsetError("line %d: tab characters are not allowed" % lineno)
        stripped = raw.strip()
        if not stripped or stripped.startswith("#"):
            continue
        indent = len(raw) - len(raw.lstrip(" "))
        if indent % 2 != 0:
            raise YamlSubsetError("line %d: odd indentation %d" % (lineno, indent))
        entries.append((indent, stripped, lineno))
    if not entries:
        raise YamlSubsetError("file is empty: %s" % path)
    value, idx = _parse_block(entries, 0, entries[0][0])
    if idx != len(entries):
        raise YamlSubsetError("trailing content at line %d" % entries[idx][2])
    return value


# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------


def walk_strings(node):
    if isinstance(node, str):
        yield node
    elif isinstance(node, dict):
        for value in node.values():
            for item in walk_strings(value):
                yield item
    elif isinstance(node, list):
        for value in node:
            for item in walk_strings(value):
                yield item


def dataset_by_id(manifest, wanted):
    for entry in manifest.get("datasets") or []:
        if isinstance(entry, dict) and entry.get("id") == wanted:
            return entry
    return None


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()


def read_text(path):
    with open(path, "r", encoding="utf-8") as fh:
        return fh.read()


def iter_files(root):
    for dirpath, _dirnames, filenames in os.walk(root):
        for name in sorted(filenames):
            yield os.path.join(dirpath, name)


def strip_shell_comments(text):
    """Drop shell comment lines and trailing comments, keeping executable text.

    Prose that merely names an option or a token can then never satisfy or trip
    a check about what the script actually does.
    """
    out = []
    for line in text.splitlines():
        if line.lstrip().startswith("#"):
            out.append("")
            continue
        in_single = False
        in_double = False
        cut = len(line)
        i = 0
        while i < len(line):
            ch = line[i]
            if ch == "'" and not in_double:
                in_single = not in_single
            elif ch == '"' and not in_single:
                in_double = not in_double
            elif ch == "#" and not in_single and not in_double:
                if i == 0 or line[i - 1] in " \t":
                    cut = i
                    break
            i += 1
        out.append(line[:cut])
    return "\n".join(out)


def join_shell_continuations(text):
    """Join backslash-newline continuations so one command stays one line."""
    return re.sub(r"\\\n", " ", text)


def shell_accepted_options(text):
    """Return options the shell script parses, taken from `case` branch labels.

    Only constructs of the form `--foo)` or `--foo|--bar=*)` count, so a
    comment that mentions `--url` is not an accepted option.
    """
    code = strip_shell_comments(text)
    options = set()
    branch_re = re.compile(
        r"^[ \t]*((?:--[A-Za-z0-9][A-Za-z0-9-]*(?:=[^)\s]*)?[ \t]*\|?[ \t]*)+)\)",
        re.M,
    )
    for match in branch_re.finditer(code):
        for opt in re.findall(r"--[A-Za-z0-9][A-Za-z0-9-]*", match.group(1)):
            options.add(opt)
    return options


def shell_usage_options(text):
    """Return options that head a line inside the script's usage/help body."""
    options = set()
    in_usage = False
    for raw in text.splitlines():
        stripped = raw.strip()
        if re.fullmatch(r"usage\(\)\s*\{", stripped):
            in_usage = True
            continue
        if not in_usage:
            continue
        if stripped.startswith("USAGE"):
            break
        match = re.match(r"(--[A-Za-z0-9][A-Za-z0-9-]*)", stripped)
        if match:
            options.add(match.group(1))
    return options


def url_like_options(options):
    """Options that would let a caller supply a URL at runtime."""
    found = []
    for opt in sorted(options):
        lowered = opt.lower()
        if "url" in lowered or "uri" in lowered:
            found.append(opt)
        elif lowered in ("--endpoint", "--host", "--remote", "--source"):
            found.append(opt)
    return found


def ast_call_name(func):
    parts = []
    while isinstance(func, ast.Attribute):
        parts.append(func.attr)
        func = func.value
    if isinstance(func, ast.Name):
        parts.append(func.id)
    return ".".join(reversed(parts))


def load_checksums():
    entries = {}
    if not os.path.exists(CHECKSUM_PATH):
        return entries
    for line in read_text(CHECKSUM_PATH).splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split()
        if len(parts) != 2:
            entries.setdefault("__malformed__", []).append(line)
            continue
        entries[parts[1]] = parts[0]
    return entries


# ---------------------------------------------------------------------------
# Checks
# ---------------------------------------------------------------------------


class Runner:
    def __init__(self):
        self.passed = 0
        self.failed = 0
        self.failures = []

    def report(self, check_id, ok, message, detail=None):
        if ok:
            self.passed += 1
            print("PASS  %s  %s" % (check_id, message))
        else:
            self.failed += 1
            print("FAIL  %s  %s" % (check_id, message))
            if detail:
                for line in str(detail).splitlines():
                    print("        %s" % line)
            self.failures.append(check_id)


def main():
    runner = Runner()
    manifest = None
    candidates = None

    # C01 -------------------------------------------------------------------
    try:
        manifest = load_yaml(MANIFEST_PATH)
        runner.report(
            "C01", True, "dataset-manifest.yaml parses under the documented YAML subset"
        )
    except (YamlSubsetError, OSError) as exc:
        runner.report("C01", False, "dataset-manifest.yaml does not parse", exc)
        print("\nSUMMARY passed=%d failed=%d" % (runner.passed, runner.failed))
        return 1

    # C02 -------------------------------------------------------------------
    missing = [f for f in REQUIRED_TOP if f not in manifest]
    runner.report(
        "C02",
        not missing,
        "manifest has every required top-level field",
        "missing: " + ", ".join(missing) if missing else None,
    )

    datasets = manifest.get("datasets") if isinstance(manifest, dict) else None
    if not isinstance(datasets, list):
        runner.report("C03", False, "manifest 'datasets' is a list", "got %r" % type(datasets))
        datasets = []
    else:
        ids = [d.get("id") for d in datasets if isinstance(d, dict)]
        runner.report(
            "C03",
            ids == SELECTED_IDS,
            "manifest selects exactly DBLP, OpenAlex, ORCID, Crossref, OpenCitations",
            "found: %s" % ids if ids != SELECTED_IDS else None,
        )

    # C04 -------------------------------------------------------------------
    dblp = dataset_by_id(manifest, "dblp")
    ok = isinstance(dblp, dict) and dblp.get("required") is True
    runner.report("C04", ok, "DBLP is present and marked required: true (mandatory seed)")

    # C05 -------------------------------------------------------------------
    problems = []
    for entry in datasets:
        if not isinstance(entry, dict):
            problems.append("non-mapping dataset entry")
            continue
        got = set(entry.keys())
        for field in REQUIRED_DATASET_FIELDS:
            if field not in got:
                problems.append("%s missing %s" % (entry.get("id"), field))
        for parent, fields in NESTED_REQUIRED.items():
            node = entry.get(parent)
            if not isinstance(node, dict):
                problems.append("%s '%s' is not a mapping" % (entry.get("id"), parent))
                continue
            for field in fields:
                if field not in node:
                    problems.append("%s %s.%s missing" % (entry.get("id"), parent, field))
        for list_field in (
            "documentation_urls",
            "linkage_fields",
            "limitations",
            "validation_commands",
            "evidence_observed",
            "evidence_documented",
            "evidence_unverified",
        ):
            node = entry.get(list_field)
            if not isinstance(node, list) or not node:
                problems.append("%s '%s' must be a non-empty list" % (entry.get("id"), list_field))
    runner.report(
        "C05",
        not problems,
        "every dataset entry carries all required fields",
        "\n".join(problems) if problems else None,
    )

    # C06 -------------------------------------------------------------------
    bad_urls = []
    for entry in datasets:
        if not isinstance(entry, dict):
            continue
        for text in walk_strings(entry):
            for url in URL_RE.findall(text):
                if url.lower().startswith("http://"):
                    bad_urls.append("%s: %s" % (entry.get("id"), url))
        for key in ("source_url", "download_url"):
            value = entry.get(key)
            if isinstance(value, str) and not value.startswith("https://"):
                bad_urls.append("%s: %s is not https" % (entry.get("id"), key))
        for url in entry.get("documentation_urls") or []:
            if not isinstance(url, str) or not url.startswith("https://"):
                bad_urls.append("%s: documentation URL is not https: %r" % (entry.get("id"), url))
        lic = entry.get("license") or {}
        if not str(lic.get("url", "")).startswith("https://"):
            bad_urls.append("%s: license.url is not https" % entry.get("id"))
    runner.report(
        "C06",
        not bad_urls,
        "every URL in the manifest is https",
        "\n".join(bad_urls) if bad_urls else None,
    )

    # C07 -------------------------------------------------------------------
    license_problems = []
    for entry in datasets:
        if not isinstance(entry, dict):
            continue
        lic = entry.get("license") or {}
        status = str(lic.get("status", "")).lower()
        statement = str(lic.get("statement", ""))
        if status in ("unverified", ""):
            license_problems.append("%s license.status=%r" % (entry.get("id"), lic.get("status")))
        if "unverified" in statement.lower():
            license_problems.append("%s license statement is marked unverified" % entry.get("id"))
        if not statement.strip():
            license_problems.append("%s license statement is empty" % entry.get("id"))
        if lic.get("access_date") != ACCESS_DATE:
            license_problems.append(
                "%s license.access_date=%r" % (entry.get("id"), lic.get("access_date"))
            )
    runner.report(
        "C07",
        not license_problems,
        "no selected dataset has an unverified or empty license (access date %s)" % ACCESS_DATE,
        "\n".join(license_problems) if license_problems else None,
    )

    # C08 -------------------------------------------------------------------
    evidence_problems = []
    for entry in datasets:
        if not isinstance(entry, dict):
            continue
        status = entry.get("evidence_status")
        if status not in ALLOWED_EVIDENCE:
            evidence_problems.append("%s evidence_status=%r" % (entry.get("id"), status))
        elif status == "unverified":
            evidence_problems.append("%s is selected but evidence_status is unverified" % entry.get("id"))
        if entry.get("evidence_status") == "observed" and not entry.get("evidence_observed"):
            evidence_problems.append("%s claims observed but lists no observation" % entry.get("id"))
        if entry.get("evidence_unverified") is None:
            evidence_problems.append("%s does not declare unverified fields" % entry.get("id"))
    runner.report(
        "C08",
        not evidence_problems,
        "evidence_status is declared, in range, and never promoted beyond its observation",
        "\n".join(evidence_problems) if evidence_problems else None,
    )

    # C09 -------------------------------------------------------------------
    date_problems = []
    for entry in datasets:
        if not isinstance(entry, dict):
            continue
        value = entry.get("snapshot_date")
        if not isinstance(value, str) or not DATE_RE.fullmatch(value):
            date_problems.append("%s snapshot_date=%r" % (entry.get("id"), value))
        if value in ("YYYY-MM-DD", "YYYY-MM", "unknown"):
            date_problems.append("%s snapshot_date is a placeholder" % entry.get("id"))
        if entry.get("snapshot_precision") not in ("day", "month", "year"):
            date_problems.append("%s snapshot_precision=%r" % (entry.get("id"), entry.get("snapshot_precision")))
    runner.report(
        "C09",
        not date_problems,
        "every snapshot_date is a real partial date with an explicit precision",
        "\n".join(date_problems) if date_problems else None,
    )

    # C10 -------------------------------------------------------------------
    # A label is a claim about provenance. "measured" requires an actual
    # measurement; "not_measured"/"not_documented" require the corresponding
    # explicit absence and must not smuggle in a size anyway.
    measurement_re = re.compile(
        r"\d+(?:[.,]\d+)?\s*(?:B|bytes|KB|KiB|MB|MiB|GB|GiB|TB|TiB|G|M)\b", re.I
    )
    size_problems = []
    for entry in datasets:
        if not isinstance(entry, dict):
            continue
        size = entry.get("size") or {}
        for label_field, value_field, allowed in (
            ("expected_label", "expected", ("documented", "not_documented", "measured")),
            ("observed_label", "observed", ("measured", "not_measured")),
        ):
            label = size.get(label_field)
            value = str(size.get(value_field, "")).strip()
            if label not in allowed:
                size_problems.append(
                    "%s %s=%r is not one of %s"
                    % (entry.get("id"), label_field, label, ", ".join(allowed))
                )
            if not value:
                size_problems.append("%s size.%s is empty" % (entry.get("id"), value_field))
                continue
            measured = measurement_re.search(value) is not None
            if label == "measured" and not measured:
                size_problems.append(
                    "%s claims a measured size but states no measured quantity" % entry.get("id")
                )
            if label in ("not_measured", "not_documented") and measured:
                size_problems.append(
                    "%s labels %s=%r but its value asserts a size: %s"
                    % (entry.get("id"), label_field, label, value)
                )
            if label == "not_measured" and not re.search(r"\bnone\b", value, re.I):
                size_problems.append(
                    "%s %s=%r does not state explicitly that nothing was measured"
                    % (entry.get("id"), label_field, label)
                )
            if label == "documented" and re.search(
                r"\bnot\s+(?:stated|documented|reported)\b", value, re.I
            ):
                size_problems.append(
                    "%s labels %s documented while saying it was not documented"
                    % (entry.get("id"), label_field)
                )
    runner.report(
        "C10",
        not size_problems,
        "size labels match their values: measured implies a measurement, not_measured/not_documented imply none",
        "\n".join(size_problems) if size_problems else None,
    )

    # C11 -------------------------------------------------------------------
    # A dataset declares either one prefix scalar or a block sequence of at
    # most two prefixes (OpenCitations has separate Index and Meta partitions).
    # Every prefix must be a single s3://${RAW_BUCKET}/ template, so a literal
    # bucket name, a hardcoded URL or two prefixes joined into one string can
    # never pass as templated.
    prefix_problems = []
    for entry in datasets:
        if not isinstance(entry, dict):
            continue
        raw = entry.get("raw_prefix")
        if isinstance(raw, str):
            prefixes = [raw]
        elif isinstance(raw, list):
            prefixes = raw
        else:
            prefixes = None
        if not prefixes or len(prefixes) > 2:
            prefix_problems.append(
                "%s raw_prefix must be a scalar or a list of at most two prefixes: %r"
                % (entry.get("id"), raw)
            )
            continue
        for prefix in prefixes:
            if not isinstance(prefix, str):
                prefix_problems.append(
                    "%s raw_prefix entry is not a string: %r" % (entry.get("id"), prefix)
                )
            elif not prefix.startswith("s3://${RAW_BUCKET}/"):
                prefix_problems.append(
                    "%s raw_prefix is not an s3://${RAW_BUCKET}/ template: %r"
                    % (entry.get("id"), prefix)
                )
            elif prefix.count("s3://") != 1:
                prefix_problems.append(
                    "%s raw_prefix joins more than one object-store URL: %r"
                    % (entry.get("id"), prefix)
                )
    if "${RAW_BUCKET}" not in str(manifest.get("raw_bucket_template", "")):
        prefix_problems.append("raw_bucket_template is not templated")
    runner.report(
        "C11",
        not prefix_problems,
        "every S3 raw prefix is one ${RAW_BUCKET} template, or a list of at most two (no bucket name is hardcoded)",
        "\n".join(prefix_problems) if prefix_problems else None,
    )

    # C12 -------------------------------------------------------------------
    linkage_problems = []
    for entry in datasets:
        if not isinstance(entry, dict):
            continue
        fields = entry.get("linkage_fields") or []
        if not fields:
            linkage_problems.append("%s has no linkage fields" % entry.get("id"))
        if not any("doi" in str(f).lower() for f in fields):
            linkage_problems.append("%s has no DOI linkage field" % entry.get("id"))
    if isinstance(dblp, dict):
        dblp_fields = [str(f) for f in dblp.get("linkage_fields") or []]
        for needed in ("dblp_key", "doi"):
            if needed not in dblp_fields:
                linkage_problems.append("dblp linkage fields missing %s" % needed)
    runner.report(
        "C12",
        not linkage_problems,
        "linkage fields exist per dataset; DBLP carries dblp_key and doi",
        "\n".join(linkage_problems) if linkage_problems else None,
    )

    # C13 -------------------------------------------------------------------
    owner_problems = []
    for entry in datasets:
        if not isinstance(entry, dict):
            continue
        if entry.get("owning_agent") != "dataset-engineer":
            owner_problems.append("%s owning_agent=%r" % (entry.get("id"), entry.get("owning_agent")))
    runner.report(
        "C13",
        not owner_problems,
        "every dataset names dataset-engineer as owning agent",
        "\n".join(owner_problems) if owner_problems else None,
    )

    # C14 -------------------------------------------------------------------
    try:
        candidates = load_yaml(CANDIDATES_PATH)
        cand_ok = True
        cand_detail = None
    except (YamlSubsetError, OSError) as exc:
        candidates = None
        cand_ok = False
        cand_detail = exc
    if candidates is not None:
        problems = []
        entries = candidates.get("candidates")
        if not isinstance(entries, list):
            problems.append("'candidates' is not a list")
            entries = []
        ids = [c.get("id") for c in entries if isinstance(c, dict)]
        if ids != CANDIDATE_IDS:
            problems.append("candidate ids %r != %r" % (ids, CANDIDATE_IDS))
        for cand in entries:
            if not isinstance(cand, dict):
                continue
            if cand.get("selected") is not False:
                problems.append("%s is not marked selected: false" % cand.get("id"))
            if not str(cand.get("reason_not_selected", "")).strip():
                problems.append("%s has no reason_not_selected" % cand.get("id"))
            needs = cand.get("verification_required")
            if not isinstance(needs, list) or not needs:
                problems.append("%s has no verification_required list" % cand.get("id"))
            if str(cand.get("official_url", "")) and not str(cand.get("official_url")).startswith("https://"):
                problems.append("%s official_url is not https" % cand.get("id"))
        if problems:
            cand_ok = False
            cand_detail = "\n".join(problems)
    runner.report(
        "C14",
        cand_ok,
        "candidates.yaml lists arXiv, Semantic Scholar and Papers with Code as not selected, with reasons and verification needs",
        cand_detail,
    )

    # C15 / C16 -------------------------------------------------------------
    checksums = load_checksums()
    malformed = checksums.pop("__malformed__", [])
    payload_files = []
    for sub in ("samples", "schemas"):
        root = os.path.join(DATASETS_ROOT, sub)
        for path in iter_files(root):
            rel = os.path.relpath(path, DATASETS_ROOT)
            if rel.endswith(".md"):
                continue
            payload_files.append(rel)

    missing = [rel for rel in payload_files if rel not in checksums]
    extra = [rel for rel in checksums if rel not in payload_files]
    detail = []
    if malformed:
        detail.append("malformed checksum lines: %r" % malformed)
    if missing:
        detail.append("missing checksums: " + ", ".join(missing))
    if extra:
        detail.append("checksum entries with no file: " + ", ".join(extra))
    runner.report(
        "C15",
        not (missing or extra or malformed),
        "every committed sample and schema artefact has exactly one recorded sha256",
        "\n".join(detail) if detail else None,
    )

    mismatched = []
    for rel, expected in sorted(checksums.items()):
        path = os.path.join(DATASETS_ROOT, rel)
        if not os.path.exists(path):
            mismatched.append("%s is listed but absent" % rel)
            continue
        actual = sha256_file(path)
        if actual != expected:
            mismatched.append("%s expected=%s actual=%s" % (rel, expected, actual))
    runner.report(
        "C16",
        not mismatched,
        "every recorded sha256 matches the committed bytes",
        "\n".join(mismatched) if mismatched else None,
    )

    # C17 -------------------------------------------------------------------
    total = 0
    for path in iter_files(os.path.join(DATASETS_ROOT, "samples")):
        total += os.path.getsize(path)
    runner.report(
        "C17",
        total <= SAMPLE_SIZE_CAP,
        "total committed sample payload is %d bytes (cap %d)" % (total, SAMPLE_SIZE_CAP),
    )

    # C18 -------------------------------------------------------------------
    # Sample payload is documented in samples/README.md; non-sample payload
    # (the committed DTD under schemas/) is documented in schemas/README.md.
    # Exactly one sha256 record per artefact is enforced separately by C15.
    readme = ""
    detail = None
    if os.path.exists(SAMPLES_README):
        readme = read_text(SAMPLES_README)
    schemas_readme_path = os.path.join(SCHEMAS_DIR, "README.md")
    schemas_readme = read_text(schemas_readme_path) if os.path.exists(schemas_readme_path) else ""
    problems = []
    if not readme:
        problems.append("samples/README.md is missing")
    else:
        sample_rels = [
            (rel, expected) for rel, expected in sorted(checksums.items())
            if rel.startswith("samples/")
        ]
        if not sample_rels:
            problems.append("no sample payload checksums are recorded")
        for rel, expected in sample_rels:
            name = os.path.basename(rel)
            path = os.path.join(DATASETS_ROOT, rel)
            if name not in readme:
                problems.append("%s is not documented in samples/README.md" % name)
            elif expected not in readme:
                problems.append("%s sha256 is not documented in samples/README.md" % name)
            elif str(os.path.getsize(path)) not in readme:
                problems.append("%s byte size is not documented in samples/README.md" % name)
        if "SYNTHETIC" not in readme:
            problems.append("samples/README.md does not label the synthetic fixture")
        if ACCESS_DATE not in readme:
            problems.append("samples/README.md does not record a retrieval date")
    schema_rels = [rel for rel in sorted(checksums) if rel.startswith("schemas/")]
    if schema_rels:
        if not schemas_readme:
            problems.append("schemas/README.md is missing")
        else:
            for rel in schema_rels:
                name = os.path.basename(rel)
                path = os.path.join(DATASETS_ROOT, rel)
                if name not in schemas_readme:
                    problems.append("%s is not documented in schemas/README.md" % name)
                elif str(os.path.getsize(path)) not in schemas_readme:
                    problems.append("%s byte size is not documented in schemas/README.md" % name)
    if problems:
        detail = "\n".join(problems)
    runner.report(
        "C18",
        not problems,
        "every committed payload artefact is documented with its sha256 or byte size in the README that owns it",
        detail,
    )

    # C19 -------------------------------------------------------------------
    # Detect real option parsing, not prose. A comment saying "there is no
    # --url option" is stripped before inspection; a `--url)` branch or a
    # `--url` usage line is a failure.
    fetch = read_text(FETCH_SCRIPT) if os.path.exists(FETCH_SCRIPT) else ""
    fetch_code = join_shell_continuations(strip_shell_comments(fetch))
    required_tokens = [
        "--confirm",
        "--max-bytes",
        "--verify-only",
        "HARD_MAX_BYTES=262144",
        "DEFAULT_MAX_BYTES=65536",
        "DRY_RUN=1",
        "mktemp",
        "sha256",
        "allowlisted_endpoints",
        "url_is_denied",
        "curl -fsSL",
        "unknown argument",
    ]
    problems = [tok for tok in required_tokens if tok not in fetch_code]
    accepted_options = shell_accepted_options(fetch)
    usage_options = shell_usage_options(fetch)
    if not accepted_options:
        problems.append("no option-parsing case branch was found")
    url_options = url_like_options(accepted_options | usage_options)
    if url_options:
        problems.append(
            "fetch script accepts a caller-supplied URL option: " + ", ".join(url_options)
        )
    runner.report(
        "C19",
        not problems,
        "fetch_sample.sh is dry-run by default, requires --confirm plus a bounded --max-bytes, and accepts no caller URL",
        ("problems: " + ", ".join(problems)) if problems else None,
    )

    # C20 -------------------------------------------------------------------
    # The guarantee is about URLs that can be reached, so inspect the
    # allowlist entries (the only URL source) and every curl invocation.
    # Denylist patterns and comments are implementation detail, not URLs.
    problems = []
    block = ""
    match = re.search(r"allowlisted_endpoints\(\) \{\n(.*?)\nENDPOINTS", fetch_code, re.S)
    if not match:
        problems.append("allowlist block not found in fetch_sample.sh")
    else:
        block = match.group(1)
        entries = [
            line.strip()
            for line in block.splitlines()
            if line.strip() and not re.match(r"^\s*cat\b", line)
        ]
        if not entries:
            problems.append("allowlist block is empty")
        for line in entries:
            parts = line.split("|")
            if len(parts) != 4:
                problems.append("malformed allowlist entry: %s" % line)
                continue
            name, url, cap, target = parts
            if not url.startswith("https://"):
                problems.append("allowlisted URL is not https: %s" % url)
            for pattern in DENIED_URL_PATTERNS:
                if pattern.search(url):
                    problems.append("denied URL pattern in allowlist (%s): %s" % (name, url))
            if not re.fullmatch(r"\d+", cap):
                problems.append("allowlist entry %s has a non-numeric cap %r" % (name, cap))
            elif int(cap) > FILE_SIZE_CAP:
                problems.append(
                    "allowlist entry %s cap %s exceeds %d" % (name, cap, FILE_SIZE_CAP)
                )
            if not target.startswith(("samples/", "schemas/")):
                problems.append(
                    "allowlist entry %s targets outside samples/ or schemas/: %s" % (name, target)
                )
            for param in ("rows", "per-page"):
                found = re.search(param + r"=(\d+)", url)
                if found and int(found.group(1)) > 5:
                    problems.append("%s exceeds 5 in %s" % (param, url))
    if not block:
        problems.append("no allowlist URLs to inspect")
    if url_like_options(shell_accepted_options(fetch) | shell_usage_options(fetch)):
        problems.append("a caller-supplied URL option can bypass the allowlist")
    curl_calls = re.findall(r"(?:^|[;&|]|!\s*|\bthen\s+)\s*curl\b[^\n;]*", fetch_code, re.M)
    if not curl_calls:
        problems.append("no curl invocation found in fetch_sample.sh")
    for call in curl_calls:
        if '"=https"' not in call and "'=https'" not in call:
            problems.append("curl call does not pin https: %s" % call.strip())
        if "--max-filesize" not in call:
            problems.append("curl call has no --max-filesize cap: %s" % call.strip())
    for pattern, label in (
        (r"^\s*aws\s+s3\b", "aws s3 invocation"),
        (r"^\s*terraform\s+(?:apply|destroy|plan)\b", "terraform invocation"),
        (r"^\s*docker\s+(?:push|run|build)\b", "docker invocation"),
    ):
        if re.search(pattern, fetch_code, re.M):
            problems.append("fetch_sample.sh contains a %s" % label)
    runner.report(
        "C20",
        not problems,
        "no reachable URL is full-corpus: every allowlist URL is https, bounded and denylisted, and every curl call is https-only and size-capped",
        "\n".join(problems) if problems else None,
    )

    # C21 -------------------------------------------------------------------
    # Ban actual nondeterminism and network access by inspecting imports and
    # calls, not words in comments ("No randomness" is a guarantee, not a bug).
    gen = read_text(GENERATE_SCRIPT) if os.path.exists(GENERATE_SCRIPT) else ""
    problems = []
    for token in ("SEED = 20261024", "--check", "sha256", "os.replace"):
        if token not in gen:
            problems.append("generate_sample.py missing %r" % token)
    try:
        tree = ast.parse(gen, filename=GENERATE_SCRIPT)
    except SyntaxError as exc:
        tree = None
        problems.append("generate_sample.py does not parse: %s" % exc)
    if tree is not None:
        banned_modules = {
            "random",
            "secrets",
            "uuid",
            "socket",
            "urllib",
            "urllib2",
            "requests",
            "http",
            "httplib",
            "ftplib",
            "telnetlib",
            "smtplib",
            "time",
            "datetime",
        }
        banned_calls = {
            "os.urandom",
            "os.getrandom",
            "time.time",
            "time.time_ns",
            "datetime.now",
            "datetime.utcnow",
            "datetime.today",
            "uuid.uuid1",
            "uuid.uuid4",
            "random.random",
        }
        for node in ast.walk(tree):
            if isinstance(node, ast.Import):
                for alias in node.names:
                    root = alias.name.split(".")[0]
                    if root in banned_modules:
                        problems.append(
                            "generate_sample.py imports nondeterministic or networked module %r"
                            % alias.name
                        )
            elif isinstance(node, ast.ImportFrom):
                root = (node.module or "").split(".")[0]
                if root in banned_modules:
                    problems.append(
                        "generate_sample.py imports from nondeterministic or networked module %r"
                        % (node.module or "")
                    )
            elif isinstance(node, ast.Call):
                name = ast_call_name(node.func)
                if name in banned_calls:
                    problems.append("generate_sample.py calls %s()" % name)
    if "samples/generated" not in gen and "samples\", \"generated" not in gen:
        problems.append("generate_sample.py does not write under samples/generated")
    runner.report(
        "C21",
        not problems,
        "generate_sample.py is seeded, makes no nondeterministic or network call, and writes only under samples/generated",
        "\n".join(problems) if problems else None,
    )

    # C22 -------------------------------------------------------------------
    try:
        proc = subprocess.run(
            [sys.executable, GENERATE_SCRIPT, "--check"],
            cwd=DATASETS_ROOT,
            capture_output=True,
            text=True,
            timeout=60,
        )
        out = (proc.stdout or "").strip()
        ok = proc.returncode == 0
        detail = None if ok else ((out + "\n" + (proc.stderr or "")).strip())
    except (OSError, subprocess.SubprocessError) as exc:
        ok = False
        detail = str(exc)
    runner.report(
        "C22",
        ok,
        "generated sample is byte-identical to a fresh deterministic rebuild (seed 20261024)",
        detail,
    )

    # C23 -------------------------------------------------------------------
    problems = []
    for dataset_id in SELECTED_IDS:
        path = os.path.join(LICENSES_DIR, dataset_id + ".md")
        if not os.path.exists(path):
            problems.append("missing licenses/%s.md" % dataset_id)
            continue
        text = read_text(path)
        if ACCESS_DATE not in text:
            problems.append("licenses/%s.md has no access date %s" % (dataset_id, ACCESS_DATE))
        if not re.search(r"https://\S+", text):
            problems.append("licenses/%s.md cites no https source" % dataset_id)
        if not re.search(r"^> ", text, re.M):
            problems.append("licenses/%s.md has no quoted statement block" % dataset_id)
    runner.report(
        "C23",
        not problems,
        "one license record per selected dataset, with a quoted statement, source and access date",
        "\n".join(problems) if problems else None,
    )

    # C24 -------------------------------------------------------------------
    problems = []
    for dataset_id in SELECTED_IDS:
        if not os.path.exists(os.path.join(SCHEMAS_DIR, dataset_id + ".md")):
            problems.append("missing schemas/%s.md" % dataset_id)
    if not os.path.exists(os.path.join(SCHEMAS_DIR, "identifier-normalisation.md")):
        problems.append("missing schemas/identifier-normalisation.md")
    note = os.path.join(SCHEMAS_DIR, "identifier-normalisation.md")
    if os.path.exists(note):
        text = read_text(note)
        for token in ("DOI", "ORCID", "OMID", "DBLP"):
            if token not in text:
                problems.append("identifier-normalisation.md does not cover %s" % token)
    runner.report(
        "C24",
        not problems,
        "one schema note per selected dataset plus the identifier normalisation note",
        "\n".join(problems) if problems else None,
    )

    # C25 -------------------------------------------------------------------
    problems = []
    for path in iter_files(DATASETS_ROOT):
        if ".git" in path.split(os.sep):
            continue
        size = os.path.getsize(path)
        rel = os.path.relpath(path, DATASETS_ROOT)
        if rel.endswith(".gitignore"):
            continue
        if size > FILE_SIZE_CAP:
            problems.append("%s is %d bytes (cap %d)" % (rel, size, FILE_SIZE_CAP))
    runner.report(
        "C25",
        not problems,
        "no committed file under datasets/ exceeds %d bytes" % FILE_SIZE_CAP,
        "\n".join(problems) if problems else None,
    )

    # C26 -------------------------------------------------------------------
    problems = []
    for path in (MANIFEST_PATH, CANDIDATES_PATH):
        text = read_text(path)
        for token in ("YYYY-MM-DD", "TODO", "TBD", "FIXME"):
            if token in text:
                problems.append("%s contains placeholder token %r" % (os.path.basename(path), token))
    runner.report(
        "C26",
        not problems,
        "no placeholder dates or TODO markers in the manifest or the candidate list",
        "\n".join(problems) if problems else None,
    )

    # C27 -------------------------------------------------------------------
    problems = []
    for path, shebang in (
        (FETCH_SCRIPT, "#!/bin/sh"),
        (GENERATE_SCRIPT, "#!/usr/bin/env python3"),
        (os.path.join(SCRIPT_DIR, "validate_manifest.sh"), "#!/bin/sh"),
    ):
        if not os.path.exists(path):
            problems.append("missing %s" % os.path.basename(path))
            continue
        with open(path, "r", encoding="utf-8") as fh:
            first = fh.readline().strip()
        if first != shebang:
            problems.append("%s shebang is %r" % (os.path.basename(path), first))
    runner.report(
        "C27",
        not problems,
        "every script declares its interpreter",
        "\n".join(problems) if problems else None,
    )

    print("")
    print("SUMMARY passed=%d failed=%d" % (runner.passed, runner.failed))
    if runner.failed:
        print("FAILED checks: " + ", ".join(runner.failures))
        return 1
    print("ALL CHECKS PASSED")
    return 0


if __name__ == "__main__":
    sys.exit(main())
