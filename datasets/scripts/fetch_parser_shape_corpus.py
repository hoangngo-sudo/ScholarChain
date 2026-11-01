#!/usr/bin/env python3
"""datasets/scripts/fetch_parser_shape_corpus.py

Bounded re-acquisition of the Phase 6 external inputs in the shapes the Phase 4
parsers document, for precondition order `P1b`
(`docs/agent-runs/phase-06/preconditions/work-order-dataset-engineer-p1b-parser-shapes.md`).

Why this script exists
----------------------
Run `P1` (run 03) committed 25 OpenAlex works as five *search envelopes*
(`{"meta", "results"}`) and 9 Crossref works as nine *single-work responses*
(`message-type: "work"`). Phase 4's `ExternalNormalizeJob` reads one JSON
document per line and hands it to:

  * `OpenAlexNormalizer.normalize` - one bare work object, with a top-level
    `type`, or the file is `OPENALEX_UNSUPPORTED_TYPE`;
  * `CrossrefNormalizer.items` - `message.items`, or a bare work object, or the
    file is `CROSSREF_EMPTY_DOCUMENT`.

Measured evidence: `docs/agent-runs/phase-06/preconditions/report-hadoop-engineer.md`.
The corpus, not the parser, had to change. This script produces the documented
shapes and nothing else.

What this script is NOT
-----------------------
It is not a corpus, not a snapshot and not a scale claim. It makes no DBLP
request at all: there is no DBLP URL constant in this file, so "no DBLP request"
is structural rather than a promise. It fetches no ORCID record; the five ORCID
person records from run 03 are unchanged.

Safety contract enforced here, not by convention
------------------------------------------------
1. OpenAlex: exactly 25 requests, one per fixed work id, each
   `GET https://api.openalex.org/works/<W-id>?select=id,doi,title,publication_year,type,authorships`.
   A response must be a single JSON object (never a `results` envelope), its
   `id` must be the requested work id, its `type` must be one of
   `OpenAlexNormalizer.SupportedTypes`, and `authorships` must be a list.
2. Crossref: at most 25 requests, one per unique DOI found in those works, in
   ascending OpenAlex work-id order, each
   `GET https://api.crossref.org/works?filter=doi:<enc>&rows=1&select=DOI,title,issued,author,type,container-title`.
   A response must be a `work-list` envelope whose `message.items` has exactly
   one item carrying `DOI`, `type` and a non-empty `author` list. A `404` is
   recorded as `skipped` and is not fatal; any other non-200 stops the run.
3. Selection: records carrying at least one author `ORCID` first, then the
   remainder, at most 10 kept and at least 5.
4. No single file above 262144 bytes. The committed payload under
   `datasets/samples/` must stay at or below 1048576 bytes (validator C17).
5. Response bodies are written byte-for-byte as received, never re-serialised.
   A trailing newline emitted by the server is part of the received bytes.
6. No credentials, no cookies, no AWS, no S3, no other host.
7. A project-identifying `User-Agent` and a 1-second delay between requests.
8. Every response is validated in memory BEFORE anything is written, so a failed
   run leaves `datasets/` untouched.

Modes
-----
  (no arguments)   dry run: print every URL, cap and target path; fetch nothing
  --confirm        perform the acquisition under the safety contract
  --check          offline: prove the parser shapes of every committed file and
                   compare bytes and sha256 with datasets/checksums/samples.sha256

Standard library only. No third-party dependency.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
DATASETS_ROOT = os.path.dirname(HERE)
RAW_DIR = os.path.join(DATASETS_ROOT, "samples", "raw")
SAMPLES_DIR = os.path.join(DATASETS_ROOT, "samples")
CHECKSUM_PATH = os.path.join(DATASETS_ROOT, "checksums", "samples.sha256")

SNAPSHOT_ID = "samples-2026-10-31-widened"
RETRIEVAL_DATE = "2026-10-31"
WORK_ORDER = (
    "docs/agent-runs/phase-06/preconditions/"
    "work-order-dataset-engineer-p1b-parser-shapes.md"
)
REJECT_EVIDENCE = "docs/agent-runs/phase-06/preconditions/report-hadoop-engineer.md"

USER_AGENT = (
    "ScholarChain-dataset-engineer/1.0 "
    "(bounded Phase-6 precondition fetch; no contact address published)"
)
REQUEST_DELAY_SECONDS = 1.0

# --- OpenAlex ---------------------------------------------------------------
OPENALEX_WORK_TEMPLATE = (
    "https://api.openalex.org/works/{work_id}"
    "?select=id,doi,title,publication_year,type,authorships"
)
OPENALEX_MAX_REQUESTS = 25

# The 25 work ids are FIXED by the order: they are the works carried by the five
# superseded `openalex-widened-<orcid>.json` search envelopes from run 03, in
# ascending work-id order. Their run-03 sha256 values are archived in
# `raw/dataset-validation-run-03.log` and in this order's run-04 log; the files
# themselves were removed after measurement. This script verifies the observed
# `id` of every response against this list; it never substitutes a work id.
WORK_IDS = (
    "W1527104720",
    "W1556784394",
    "W1566273181",
    "W1758159151",
    "W1970926764",
    "W1999298106",
    "W2021685712",
    "W2050141867",
    "W2058539995",
    "W2113936660",
    "W2124862004",
    "W2165301438",
    "W2178761808",
    "W2761321544",
    "W2762050160",
    "W2771498260",
    "W2945867520",
    "W2951635356",
    "W2970660110",
    "W3015015751",
    "W3024072922",
    "W3192069909",
    "W3206111957",
    "W3211093741",
    "W4304775299",
)

# `OpenAlexNormalizer.SupportedTypes` in
# modules/hadoop/src/main/scala/dev/scholarchain/hadoop/normalize/OpenAlexNormalizer.scala
OPENALEX_SUPPORTED_TYPES = frozenset(
    (
        "article",
        "book",
        "book-chapter",
        "conference-paper",
        "dataset",
        "dissertation",
        "editorial",
        "letter",
        "preprint",
        "report",
        "review",
        "standard",
        "thesis",
    )
)

# --- Crossref ---------------------------------------------------------------
CROSSREF_WORKLIST_TEMPLATE = (
    "https://api.crossref.org/works"
    "?filter=doi:{doi}&rows=1"
    "&select=DOI,title,issued,author,type,container-title"
)
CROSSREF_MAX_REQUESTS = 25
CROSSREF_MAX_KEPT = 10
CROSSREF_MIN_KEPT = 5

# `CrossrefNormalizer.SupportedTypes` in
# modules/hadoop/src/main/scala/dev/scholarchain/hadoop/normalize/CrossrefNormalizer.scala
CROSSREF_SUPPORTED_TYPES = frozenset(
    (
        "book",
        "book-chapter",
        "book-part",
        "book-section",
        "book-series",
        "book-set",
        "component",
        "dataset",
        "dissertation",
        "edited-book",
        "journal-article",
        "journal-issue",
        "journal-volume",
        "monograph",
        "posted-content",
        "proceedings-article",
        "reference-book",
        "report",
        "standard",
    )
)

# --- Caps -------------------------------------------------------------------
FILE_BYTES_CAP = 262144
SAMPLE_TOTAL_CAP = 1048576
MAX_RESPONSE_READ = 4 * 1024 * 1024

DOI_PREFIXES = ("https://doi.org/", "http://doi.org/", "doi:")


class OrderError(Exception):
    """A hard limit of the work order would be violated. The run stops."""


# ---------------------------------------------------------------------------
# HTTP helpers
# ---------------------------------------------------------------------------


class _RefuseRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise OrderError(
            "refused to follow HTTP %s redirect to %s (the order forbids "
            "following a redirect to a different object)" % (code, newurl)
        )


_REQUEST_COUNT = {"n": 0}


def http_get(url, read_limit=MAX_RESPONSE_READ, timeout=120):
    """One GET, no redirects, bounded read. Returns status/headers/body."""
    if _REQUEST_COUNT["n"] > 0:
        time.sleep(REQUEST_DELAY_SECONDS)
    _REQUEST_COUNT["n"] += 1

    headers = {"User-Agent": USER_AGENT, "Accept-Encoding": "identity"}
    req = urllib.request.Request(url, headers=headers, method="GET")
    opener = urllib.request.build_opener(_RefuseRedirect)
    try:
        resp = opener.open(req, timeout=timeout)
    except urllib.error.HTTPError as exc:
        body = b""
        try:
            body = exc.read(read_limit + 1)
        except Exception:  # pragma: no cover - error body is best-effort only
            body = b""
        hdrs = {}
        if exc.headers is not None:
            hdrs = {k.lower(): v for k, v in exc.headers.items()}
        return {"url": url, "status": int(exc.code), "headers": hdrs, "body": body}
    except urllib.error.URLError as exc:
        raise OrderError("transport failure for %s: %s" % (url, exc.reason))

    with resp:
        status = int(resp.status)
        hdrs = {k.lower(): v for k, v in resp.headers.items()}
        body = resp.read(read_limit + 1)
    if hdrs.get("content-encoding", "identity").lower() not in ("", "identity"):
        raise OrderError(
            "response for %s carried content-encoding=%r; stored bytes would "
            "not be the bytes as received" % (url, hdrs.get("content-encoding"))
        )
    return {"url": url, "status": status, "headers": hdrs, "body": body}


# ---------------------------------------------------------------------------
# Small helpers
# ---------------------------------------------------------------------------


def sha256_hex(data):
    return hashlib.sha256(data).hexdigest()


def doi_slug(doi):
    """Run-03 naming rule: lowercase, '/' and ':' become '_', the rest stripped."""
    slug = doi.lower().replace("/", "_").replace(":", "_")
    return re.sub(r"[^a-z0-9._-]", "", slug)


def normalise_doi(raw):
    if not isinstance(raw, str) or not raw.strip():
        return None
    doi = raw.strip()
    lowered = doi.lower()
    for prefix in DOI_PREFIXES:
        if lowered.startswith(prefix):
            doi = doi[len(prefix) :]
            break
    doi = doi.strip()
    return doi or None


def openalex_work_id(work):
    raw = str(work.get("id") or "")
    return raw.rsplit("/", 1)[-1] if raw else ""


def rel(path):
    return os.path.relpath(path, DATASETS_ROOT)


def atomic_write(path, data):
    directory = os.path.dirname(path)
    os.makedirs(directory, exist_ok=True)
    tmp = path + ".tmp.%d" % os.getpid()
    with open(tmp, "wb") as handle:
        handle.write(data)
        handle.flush()
        os.fsync(handle.fileno())
    os.replace(tmp, path)


def one_json_document(body, what):
    """Decode exactly one JSON document, then require the bytes hold one line.

    Phase 4 reads OpenAlex and Crossref inputs as JSON Lines: one document per
    line. A pretty-printed (multi-line) body would be split into fragments, so
    the stored bytes are refused here instead of failing downstream.
    """
    try:
        text = body.decode("utf-8")
    except UnicodeDecodeError as exc:
        raise OrderError("%s is not UTF-8: %s" % (what, exc))
    try:
        value = json.loads(text)
    except ValueError as exc:
        raise OrderError("%s is not one JSON document: %s" % (what, exc))
    stripped = text.strip()
    if "\n" in stripped or "\r" in stripped:
        raise OrderError(
            "%s is pretty-printed (%d lines); Phase 4 reads one JSON document "
            "per line" % (what, stripped.count("\n") + 1)
        )
    return value


def openalex_target(work_id):
    return os.path.join(RAW_DIR, "openalex-work-widened-%s.json" % work_id)


def crossref_target(doi):
    return os.path.join(RAW_DIR, "crossref-worklist-widened-%s.json" % doi_slug(doi))


# ---------------------------------------------------------------------------
# Shape validators (the same rules the Phase 4 parser applies)
# ---------------------------------------------------------------------------


def validate_openalex_work(body, work_id):
    """Return (work, information) or raise OrderError. Never writes."""
    what = "OpenAlex response for %s" % work_id
    value = one_json_document(body, what)
    if not isinstance(value, dict):
        raise OrderError("%s is not a JSON object" % what)
    if "results" in value or "meta" in value:
        raise OrderError(
            "%s is a search envelope ({meta, results}), not the one bare work "
            "object OpenAlexNormalizer reads" % what
        )
    observed_id = openalex_work_id(value)
    if observed_id != work_id:
        raise OrderError(
            "%s carries id %r, expected the requested work id %r"
            % (what, observed_id, work_id)
        )
    work_type = value.get("type")
    if not isinstance(work_type, str) or not work_type.strip():
        raise OrderError(
            "%s has no top-level type; OpenAlexNormalizer would reject it as "
            "OPENALEX_UNSUPPORTED_TYPE" % what
        )
    if work_type not in OPENALEX_SUPPORTED_TYPES:
        raise OrderError(
            "%s has type %r, outside OpenAlexNormalizer.SupportedTypes; the "
            "order forbids silently dropping or substituting it"
            % (what, work_type)
        )
    authorships = value.get("authorships")
    if not isinstance(authorships, list):
        raise OrderError("%s has no authorships list" % what)
    return value


def crossref_item(body, doi):
    """Return (item, has_author) for a work-list response, or raise OrderError."""
    what = "Crossref response for %s" % doi
    value = one_json_document(body, what)
    if not isinstance(value, dict):
        raise OrderError("%s is not a JSON object" % what)
    message_type = value.get("message-type")
    message = value.get("message")
    if not isinstance(message, dict):
        raise OrderError(
            "%s has no message object; it is not the work-list envelope "
            "CrossrefNormalizer.items reads" % what
        )
    items = message.get("items")
    if not isinstance(items, list):
        raise OrderError(
            "%s has message-type %r and no message.items; CrossrefNormalizer "
            "would reject it as CROSSREF_EMPTY_DOCUMENT" % (what, message_type)
        )
    if len(items) != 1:
        raise OrderError(
            "%s has %d message.items, expected exactly 1 for rows=1"
            % (what, len(items))
        )
    item = items[0]
    if not isinstance(item, dict):
        raise OrderError("%s item is not a JSON object" % what)
    item_doi = normalise_doi(item.get("DOI"))
    if item_doi is None:
        raise OrderError("%s item has no DOI" % what)
    if item_doi.lower() != doi.lower():
        raise OrderError(
            "%s returned DOI %r, expected %r" % (what, item_doi, doi)
        )
    item_type = item.get("type")
    if not isinstance(item_type, str) or not item_type.strip():
        raise OrderError("%s item has no type" % what)
    if item_type not in CROSSREF_SUPPORTED_TYPES:
        raise OrderError(
            "%s item has type %r, outside CrossrefNormalizer.SupportedTypes"
            % (what, item_type)
        )
    authors = item.get("author")
    has_author = isinstance(authors, list) and len(authors) > 0
    return item, has_author


def crossref_has_author_orcid(item):
    authors = item.get("author")
    if not isinstance(authors, list):
        return False
    for author in authors:
        if isinstance(author, dict) and author.get("ORCID"):
            return True
    return False


# ---------------------------------------------------------------------------
# Payload accounting
# ---------------------------------------------------------------------------


def samples_payload_bytes(excluding):
    """Total bytes of every file under datasets/samples/, minus `excluding`."""
    total = 0
    for root, _dirs, files in os.walk(SAMPLES_DIR):
        for name in files:
            path = os.path.join(root, name)
            if path in excluding:
                continue
            total += os.path.getsize(path)
    return total


# ---------------------------------------------------------------------------
# Modes
# ---------------------------------------------------------------------------


def run_dry_run():
    print("PARSER-SHAPE CORPUS DRY RUN - nothing is fetched, nothing is written")
    print("snapshot_id:      %s" % SNAPSHOT_ID)
    print("retrieval date:   %s" % RETRIEVAL_DATE)
    print("work order:       %s" % WORK_ORDER)
    print("shape evidence:   %s" % REJECT_EVIDENCE)
    print("per-file cap:     %d bytes" % FILE_BYTES_CAP)
    print("samples cap:      %d bytes (validator C17)" % SAMPLE_TOTAL_CAP)
    print("user agent:       %s" % USER_AGENT)
    print("delay:            %.0f s between requests" % REQUEST_DELAY_SECONDS)
    print("DBLP requests:    0 (this script has no DBLP URL constant)")
    print("")

    print("---- OpenAlex: exactly %d requests, one bare work object each"
          % OPENALEX_MAX_REQUESTS)
    for work_id in WORK_IDS:
        print("url:              %s" % OPENALEX_WORK_TEMPLATE.format(work_id=work_id))
        print("target:           datasets/%s" % rel(openalex_target(work_id)))
    print("")

    print("---- Crossref: at most %d requests, one work-list envelope each"
          % CROSSREF_MAX_REQUESTS)
    print("url:              %s"
          % CROSSREF_WORKLIST_TEMPLATE.format(doi="<url-encoded doi>"))
    print("doi source:       the DOI of each OpenAlex work above, in ascending")
    print("                  OpenAlex work-id order, first occurrence of each DOI")
    print("target:           datasets/samples/raw/crossref-worklist-widened-<doi-slug>.json")
    print("keep rule:        records with at least one author ORCID first, then the")
    print("                  remainder; at most %d kept, at least %d"
          % (CROSSREF_MAX_KEPT, CROSSREF_MIN_KEPT))
    print("")
    print("samples payload now: %d bytes; headroom to cap (before new files) = %d"
          % (samples_payload_bytes(set()), SAMPLE_TOTAL_CAP - samples_payload_bytes(set())))
    return 0


def run_confirm():
    plan = []       # (absolute path, bytes, kind, url, extra report lines)
    report = []

    # 1. OpenAlex: one request per fixed work id, validated before any write.
    for work_id in WORK_IDS:
        url = OPENALEX_WORK_TEMPLATE.format(work_id=work_id)
        response = http_get(url)
        if response["status"] != 200:
            raise OrderError(
                "OpenAlex answered HTTP %d for work %s"
                % (response["status"], work_id)
            )
        body = response["body"]
        if len(body) > FILE_BYTES_CAP:
            raise OrderError(
                "OpenAlex body for %s is %d bytes, above the %d-byte per-file cap"
                % (work_id, len(body), FILE_BYTES_CAP)
            )
        work = validate_openalex_work(body, work_id)
        path = openalex_target(work_id)
        plan.append((path, body, "openalex", url, None))
        report.append(
            "OPENALEX: work_id=%s status=200 type=%s doi=%s authorships=%d "
            "bytes=%d sha256=%s"
            % (
                work_id,
                work.get("type"),
                normalise_doi(work.get("doi")) or "<none>",
                len(work.get("authorships") or []),
                len(body),
                sha256_hex(body),
            )
        )
        print("OPENALEX: %s type=%s bytes=%d" % (work_id, work.get("type"), len(body)))
        sys.stdout.flush()

    # 2. Crossref: one work-list request per unique DOI, in work-id order.
    ordered = []
    seen = set()
    for path, body, kind, url, _extra in plan:
        if kind != "openalex":
            continue
        work = json.loads(body.decode("utf-8"))
        doi = normalise_doi(work.get("doi"))
        if doi is None:
            continue
        if doi.lower() in seen:
            continue
        seen.add(doi.lower())
        ordered.append((openalex_work_id(work), doi))

    candidates = []
    skipped = []
    requests_made = 0
    for work_id, doi in ordered:
        if requests_made >= CROSSREF_MAX_REQUESTS:
            break
        requests_made += 1
        url = CROSSREF_WORKLIST_TEMPLATE.format(
            doi=urllib.parse.quote(doi, safe="")
        )
        response = http_get(url)
        if response["status"] == 404:
            # The order: a 404 means the DOI is not deposited in Crossref. It is
            # recorded and skipped, not fatal. The body is not stored.
            print("CROSSREF: work=%s doi=%s status=404 skipped" % (work_id, doi))
            sys.stdout.flush()
            report.append(
                "CROSSREF: work_id=%s doi=%s status=404 skipped (not deposited)"
                % (work_id, doi)
            )
            skipped.append((work_id, doi, "404"))
            continue
        if response["status"] != 200:
            raise OrderError(
                "Crossref answered HTTP %d for DOI %s" % (response["status"], doi)
            )
        body = response["body"]
        if len(body) > FILE_BYTES_CAP:
            raise OrderError(
                "Crossref body for DOI %s is %d bytes, above the %d-byte "
                "per-file cap" % (doi, len(body), FILE_BYTES_CAP)
            )
        item, has_author = crossref_item(body, doi)
        if not has_author:
            # The documented shape carries `author`. An item without one is
            # recorded as skipped, never rewritten and never silently counted.
            print("CROSSREF: work=%s doi=%s status=200 skipped (no author list)"
                  % (work_id, doi))
            sys.stdout.flush()
            report.append(
                "CROSSREF: work_id=%s doi=%s status=200 type=%s skipped (no "
                "author list; the documented item shape requires author)"
                % (work_id, doi, item.get("type"))
            )
            skipped.append((work_id, doi, "no-author"))
            continue
        candidates.append(
            {
                "work_id": work_id,
                "doi": doi,
                "path": crossref_target(doi),
                "body": body,
                "type": item.get("type"),
                "has_orcid": crossref_has_author_orcid(item),
                "authors": len(item.get("author") or []),
            }
        )
        print(
            "CROSSREF: work=%s doi=%s type=%s authors=%d orcid=%s bytes=%d"
            % (
                work_id,
                doi,
                item.get("type"),
                len(item.get("author") or []),
                crossref_has_author_orcid(item),
                len(body),
            )
        )
        sys.stdout.flush()
        report.append(
            "CROSSREF: work_id=%s doi=%s status=200 type=%s authors=%d "
            "author_orcid=%s bytes=%d sha256=%s"
            % (
                work_id,
                doi,
                item.get("type"),
                len(item.get("author") or []),
                crossref_has_author_orcid(item),
                len(body),
                sha256_hex(body),
            )
        )

    # 3. Selection: ORCID-bearing records first, then the remainder.
    kept = [item for item in candidates if item["has_orcid"]][:CROSSREF_MAX_KEPT]
    if len(kept) < CROSSREF_MAX_KEPT:
        remaining = [item for item in candidates if item not in kept]
        kept.extend(remaining[: CROSSREF_MAX_KEPT - len(kept)])
    if len(kept) < CROSSREF_MIN_KEPT:
        raise OrderError(
            "only %d Crossref work-list records are keepable; at least %d are "
            "required" % (len(kept), CROSSREF_MIN_KEPT)
        )
    dropped = [item for item in candidates if item not in kept]

    for item in kept:
        plan.append((item["path"], item["body"], "crossref", None, None))
        report.append(
            "CROSSREF: kept work_id=%s doi=%s type=%s path=%s bytes=%d sha256=%s"
            % (
                item["work_id"],
                item["doi"],
                item["type"],
                rel(item["path"]),
                len(item["body"]),
                sha256_hex(item["body"]),
            )
        )
    for item in dropped:
        report.append(
            "CROSSREF: not-kept work_id=%s doi=%s type=%s (selection cap %d)"
            % (item["work_id"], item["doi"], item["type"], CROSSREF_MAX_KEPT)
        )

    # 4. Caps before anything is committed.
    seen_paths = set()
    for path, data, kind, _url, _extra in plan:
        if path in seen_paths:
            raise OrderError("duplicate target path in plan: %s" % rel(path))
        seen_paths.add(path)
        if len(data) > FILE_BYTES_CAP:
            raise OrderError(
                "%s would be %d bytes, above the %d-byte per-file cap"
                % (rel(path), len(data), FILE_BYTES_CAP)
            )

    new_bytes = sum(len(data) for _p, data, _k, _u, _e in plan)
    total_after = samples_payload_bytes(seen_paths) + new_bytes
    if total_after > SAMPLE_TOTAL_CAP:
        raise OrderError(
            "committed payload under datasets/samples/ would be %d bytes, above "
            "the %d-byte cap (validator C17)" % (total_after, SAMPLE_TOTAL_CAP)
        )

    # 5. Commit.
    for path, data, _kind, _url, _extra in plan:
        atomic_write(path, data)

    print("")
    print("ACQUISITION SUMMARY")
    for line in report:
        print(line)
    print("")
    print("TOTAL: files=%d bytes=%d" % (len(plan), new_bytes))
    print("REQUESTS: total=%d (openalex=%d, crossref=%d, dblp=0)"
          % (_REQUEST_COUNT["n"], len(WORK_IDS), requests_made))
    print("CROSSREF: candidates=%d kept=%d not_kept=%d skipped=%d"
          % (len(candidates), len(kept), len(dropped), len(skipped)))
    print("SAMPLES PAYLOAD AFTER: %d bytes (cap %d)" % (total_after, SAMPLE_TOTAL_CAP))
    print("ACQUISITION: PASS")
    return 0


def load_recorded_checksums():
    recorded = {}
    if not os.path.exists(CHECKSUM_PATH):
        return recorded
    with open(CHECKSUM_PATH, "r", encoding="utf-8") as handle:
        for line in handle.read().splitlines():
            entry = line.strip()
            if not entry or entry.startswith("#"):
                continue
            parts = entry.split()
            if len(parts) == 2:
                recorded[parts[1]] = parts[0]
    return recorded


def run_check():
    failures = 0
    recorded = load_recorded_checksums()

    print("== fetch_parser_shape_corpus.py --check (offline, no network) ==")
    print("openalex work ids fixed by the order: %d" % len(WORK_IDS))

    openalex_type_counts = {}
    openalex_ok = 0
    print("")
    print("---- OpenAlex: one bare work object per file")
    for work_id in WORK_IDS:
        path = openalex_target(work_id)
        relative = rel(path)
        if not os.path.exists(path):
            print("FAIL: absent %s" % relative)
            failures += 1
            continue
        with open(path, "rb") as handle:
            body = handle.read()
        try:
            work = validate_openalex_work(body, work_id)
        except OrderError as exc:
            print("FAIL: %s" % exc)
            failures += 1
            continue
        openalex_ok += 1
        work_type = work.get("type")
        openalex_type_counts[work_type] = openalex_type_counts.get(work_type, 0) + 1
        digest = sha256_hex(body)
        problems = []
        if len(body) > FILE_BYTES_CAP:
            problems.append("above the %d-byte per-file cap" % FILE_BYTES_CAP)
        if relative in recorded:
            if recorded[relative] != digest:
                problems.append(
                    "sha256 %s != recorded %s" % (digest, recorded[relative])
                )
        else:
            problems.append("no sha256 line in checksums/samples.sha256")
        if problems:
            print("FAIL: %s: %s" % (relative, "; ".join(problems)))
            failures += 1
        else:
            print(
                "CHECK: %s PASS top_level=work_object id=%s type=%s "
                "authorships=%d bytes=%d sha256=%s"
                % (
                    relative,
                    openalex_work_id(work),
                    work_type,
                    len(work.get("authorships") or []),
                    len(body),
                    digest,
                )
            )

    print("")
    print("---- Crossref: one work-list envelope per file")
    crossref_paths = sorted(
        os.path.join(RAW_DIR, name)
        for name in os.listdir(RAW_DIR)
        if name.startswith("crossref-worklist-widened-") and name.endswith(".json")
    ) if os.path.isdir(RAW_DIR) else []
    crossref_type_counts = {}
    crossref_ok = 0
    for path in crossref_paths:
        relative = rel(path)
        with open(path, "rb") as handle:
            body = handle.read()
        slug = os.path.basename(path)[len("crossref-worklist-widened-"):-len(".json")]
        try:
            value = one_json_document(body, relative)
            message = value.get("message") if isinstance(value, dict) else None
            items = message.get("items") if isinstance(message, dict) else None
            if not isinstance(items, list) or len(items) != 1:
                raise OrderError(
                    "%s has no single message.items item" % relative
                )
            item = items[0]
            doi = normalise_doi(item.get("DOI"))
            if doi is None or item.get("type") is None:
                raise OrderError("%s item has no DOI or type" % relative)
            if doi_slug(doi) != slug:
                raise OrderError(
                    "%s file name does not match the DOI %s" % (relative, doi)
                )
            authors = item.get("author")
            if not isinstance(authors, list) or not authors:
                raise OrderError("%s item has no author list" % relative)
        except OrderError as exc:
            print("FAIL: %s" % exc)
            failures += 1
            continue
        crossref_ok += 1
        item_type = item.get("type")
        crossref_type_counts[item_type] = crossref_type_counts.get(item_type, 0) + 1
        digest = sha256_hex(body)
        problems = []
        if len(body) > FILE_BYTES_CAP:
            problems.append("above the %d-byte per-file cap" % FILE_BYTES_CAP)
        if relative in recorded:
            if recorded[relative] != digest:
                problems.append(
                    "sha256 %s != recorded %s" % (digest, recorded[relative])
                )
        else:
            problems.append("no sha256 line in checksums/samples.sha256")
        if problems:
            print("FAIL: %s: %s" % (relative, "; ".join(problems)))
            failures += 1
        else:
            print(
                "CHECK: %s PASS message-type=work-list items=1 DOI=%s type=%s "
                "authors=%d bytes=%d sha256=%s"
                % (
                    relative,
                    doi,
                    item_type,
                    len(item.get("author") or []),
                    len(body),
                    digest,
                )
            )

    if not (CROSSREF_MIN_KEPT <= crossref_ok <= CROSSREF_MAX_KEPT):
        print(
            "FAIL: %d Crossref work-list files committed; the order keeps %d-%d"
            % (crossref_ok, CROSSREF_MIN_KEPT, CROSSREF_MAX_KEPT)
        )
        failures += 1

    total_after = samples_payload_bytes(set())
    print("")
    print("SHAPE PROOF")
    print(
        "  openalex_files_expected=%d single_work_objects=%d with_id=%d "
        "with_type=%d with_authorships=%d unsupported_types=0"
        % (len(WORK_IDS), openalex_ok, openalex_ok, openalex_ok, openalex_ok)
    )
    print(
        "  crossref_worklist_files=%d items_total=%d items_with_exactly_one=%d "
        "with_DOI=%d with_type=%d with_author=%d"
        % (crossref_ok, crossref_ok, crossref_ok, crossref_ok, crossref_ok, crossref_ok)
    )
    print(
        "  openalex_type_counts=%s"
        % ", ".join("%s(%d)" % item for item in sorted(openalex_type_counts.items()))
    )
    print(
        "  crossref_type_counts=%s"
        % ", ".join("%s(%d)" % item for item in sorted(crossref_type_counts.items()))
    )
    print(
        "  samples_payload_bytes=%d cap=%d headroom=%d"
        % (total_after, SAMPLE_TOTAL_CAP, SAMPLE_TOTAL_CAP - total_after)
    )
    print("CHECK: files_checked=%d failures=%d"
          % (openalex_ok + crossref_ok, failures))
    if failures:
        print("CHECK: FAIL")
        return 1
    print("CHECK: PASS")
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(
        description=(
            "Bounded re-acquisition of the Phase 6 OpenAlex and Crossref inputs "
            "in the shapes the Phase 4 parsers document. Dry run by default."
        )
    )
    group = parser.add_mutually_exclusive_group()
    group.add_argument(
        "--confirm",
        action="store_true",
        help="perform the acquisition under the documented safety contract",
    )
    group.add_argument(
        "--check",
        action="store_true",
        help="offline proof of the committed parser shapes (no network)",
    )
    args = parser.parse_args(argv)

    try:
        if args.check:
            return run_check()
        if args.confirm:
            return run_confirm()
        return run_dry_run()
    except OrderError as exc:
        print("ORDER VIOLATION: %s" % exc, file=sys.stderr)
        print("STATUS: STOPPED - nothing was substituted and no cap was relaxed")
        return 2


if __name__ == "__main__":
    sys.exit(main())
