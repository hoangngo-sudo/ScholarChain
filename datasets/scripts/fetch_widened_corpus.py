#!/usr/bin/env python3
"""datasets/scripts/fetch_widened_corpus.py

Bounded acquisition of the Phase 6 "widened corpus": a small OBSERVED sample
that carries author identifiers, acquired under the Phase 6 precondition order
`docs/agent-runs/phase-06/preconditions/work-order-dataset-engineer.md`.

What this script is NOT
-----------------------
It does not build a corpus and it does not fetch a snapshot. Every artefact it
writes is a bounded prefix or a bounded API response, committed with its source,
retrieval command, licence, byte size and sha256. The full DBLP dump, the
OpenAlex snapshot, the ORCID bulk archive and the Crossref public data file
remain unreachable from this repository.

Safety contract enforced here, not by convention
------------------------------------------------
1. DBLP: EXACTLY ONE range request for `https://dblp.org/xml/dblp.xml.gz` with
   `Range: bytes=0-1048575`. The response must be HTTP 206, must carry a
   `Content-Range` starting `bytes 0-1048575/`, and must be exactly 1048576
   bytes. No whole dump, no second range, no loop, no redirect.

   Proven-range reuse (amended work order): `--reuse-cached-range PATH` uses
   exactly the bytes proven by run `P1`-02, whose sha256 is
   `DBLP_REUSED_RANGE_SHA256`. That mode requires the file, verifies the
   sha256, prints `DBLP: reused range sha256=... (no request made)` and never
   builds a DBLP request at all. It is the only permitted way to skip the
   request.
2. No other DBLP URL is contacted. Every DBLP HTML, API and mirror path answers
   an anti-bot challenge and is not implemented here at all.
3. OpenAlex: at most 5 requests, one per fixed ORCID, `per-page=5`.
4. Crossref: at most 25 requests, one per OpenAlex DOI, and only that route.
5. ORCID: at most 5 requests, one per fixed ORCID, `/person`.
6. Total bytes written under `datasets/samples/raw/` by one run <= 400000; no
   single file > 262144. Crossref files are dropped in reverse DOI order when
   the total cap would be exceeded, never below 5.
7. No credentials, no cookies, no authentication, no S3, no AWS.
8. A project-identifying `User-Agent` and a 1-second delay between requests.
9. `json`/`xml` response bodies are stored byte-for-byte as received. Response
   bodies are never re-serialised.

Modes
-----
  (no arguments)   dry run: print every URL, byte cap and target path; fetch
                   nothing, write nothing
  --confirm        perform the acquisition under the safety contract
  --reuse-cached-range PATH
                   perform the acquisition using exactly the proven 1 MiB
                   range stored at PATH (sha256 enforced). Makes NO DBLP
                   request; every other source is contacted normally.
  --check          offline: re-verify every committed file named in
                   datasets/checksums/samples.sha256, and if a cached 1 MiB DBLP
                   range exists at datasets/.cache/dblp-range-0-1048575.gz
                   re-derive the DBLP selection in memory and compare it
                   byte-for-byte with the committed file. With no cache it
                   prints `CHECK: selection N/A (no cached range)` and exits 0.

DBLP extraction rule (deterministic)
------------------------------------
1. Decompress the 1 MiB gzip prefix with `zlib.decompressobj(31)`. A truncated
   stream is expected, so the final incomplete-deflate error is tolerated.
   At least 9000000 decompressed bytes are required; fewer means the range did
   not move as observed and the run stops.
2. Byte-scan only COMPLETE top-level records. Supported element names:
   `article`, `inproceedings`, `incollection`, `book`, `proceedings`,
   `phdthesis`, `mastersthesis`, `www`. A record is complete when its closing
   tag is present inside the prefix; the first incomplete record ends the scan.
3. Keep a record only when it contains at least one `<author ... orcid="...">`.
4. Reject a record containing a named entity reference outside
   {amp, lt, gt, quot, apos}. The Phase 4 parser runs with DTD support disabled,
   so a DTD-declared entity would be rejected as undeclared. This rule is part
   of the selection, not a cleanup step. Numeric character references are not
   named entities and are not rejected by this rule.
5. Count ORCID occurrences over the kept records; rank by (count desc,
   orcid asc). The observed top five must equal the five ORCIDs fixed by the
   amended work order (the POST-FILTER ranking of `decisions.md` Correction 1)
   with the same counts. A difference means the upstream range moved or the
   counting rule changed; the run fails instead of substituting an identifier.
6. Select every kept record whose authors include one of the five ORCIDs,
   ordered by record `key` ascending (raw byte order), then drop records from
   the end until both caps hold: at most 200 records and at most 262144 bytes
   of output. At least 20 records must survive.
7. Write the raw record bytes unchanged inside the exact prolog
   `<?xml version="1.0" encoding="ISO-8859-1"?>` and a `<dblp>` ... `</dblp>`
   wrapper. No `DOCTYPE` is emitted: the sample is DTD-free by construction.
   Layout: prolog, newline, `<dblp>`, newline, then each record followed by a
   newline, then `</dblp>`, newline.

Ordering rule for multi-source acquisition
------------------------------------------
Every response is held in memory and validated BEFORE anything is written, so a
failed run leaves `datasets/` untouched rather than half-written.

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
import zlib
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
DATASETS_ROOT = os.path.dirname(HERE)
RAW_DIR = os.path.join(DATASETS_ROOT, "samples", "raw")
CACHE_DIR = os.path.join(DATASETS_ROOT, ".cache")
CACHE_PATH = os.path.join(CACHE_DIR, "dblp-range-0-1048575.gz")
CHECKSUM_PATH = os.path.join(DATASETS_ROOT, "checksums", "samples.sha256")

SNAPSHOT_ID = "samples-2026-10-31-widened"
RETRIEVAL_DATE = "2026-10-31"

USER_AGENT = (
    "ScholarChain-dataset-engineer/1.0 "
    "(bounded Phase-6 precondition fetch; no contact address published)"
)
REQUEST_DELAY_SECONDS = 1.0

# --- DBLP -------------------------------------------------------------------
DBLP_URL = "https://dblp.org/xml/dblp.xml.gz"
DBLP_RANGE_HEADER = "bytes=0-1048575"
DBLP_RANGE_BYTES = 1048576
DBLP_CONTENT_RANGE_PREFIX = "bytes 0-1048575/"

# The bytes proven by run `P1`-02 for `Range: bytes=0-1048575` (and held by the
# orchestrator at /tmp/dblp-part.gz). `--reuse-cached-range` accepts only these
# exact bytes: a different file is a different observation, not a shortcut.
DBLP_REUSED_RANGE_SHA256 = (
    "7a983a238ea899b9dfdd5ce14222e50d954479cced45af2a37641e9d58e8f9a8"
)

# Response metadata OBSERVED by run `P1`-02 for that range. A reuse run makes no
# request, so it inherits these values and names their source instead of
# inventing or re-measuring them. Source of record:
# docs/agent-runs/phase-06/preconditions/raw/dataset-validation-run-02.log
OBSERVED_RANGE_STATUS = 206
OBSERVED_RANGE_CONTENT_RANGE = "bytes 0-1048575/1116087071"
OBSERVED_RANGE_ETAG = '"4286231f-65f2af465b2a8"'
OBSERVED_RANGE_LAST_MODIFIED = "Sat, 31 Oct 2026 23:05:53 GMT"
OBSERVED_RANGE_SOURCE = "run P1-02"
OBSERVED_RANGE_EVIDENCE = (
    "docs/agent-runs/phase-06/preconditions/raw/dataset-validation-run-02.log"
)
DBLP_MIN_DECOMPRESSED = 9000000
DBLP_OUT_NAME = "dblp-widened-2026-10-31.xml"
DBLP_PROLOG = b'<?xml version="1.0" encoding="ISO-8859-1"?>\n'
DBLP_MAX_RECORDS = 200
DBLP_MIN_RECORDS = 20
DBLP_MAX_BYTES = 262144

RECORD_TAGS = (
    "article",
    "inproceedings",
    "incollection",
    "book",
    "proceedings",
    "phdthesis",
    "mastersthesis",
    "www",
)
RECORD_OPEN_RE = re.compile(
    rb"<(" + b"|".join(tag.encode() for tag in RECORD_TAGS) + rb")(?=[\s/>])"
)
COMMENT_RE = re.compile(rb"<!--.*?-->", re.S)
ORCID_ATTR_RE = re.compile(rb'<author\b[^>]*?\borcid="([^"]+)"')
AUTHOR_OPEN_RE = re.compile(rb"<author[\s>]")
# Diagnostic only. Never used by the selection rule.
EDITOR_ORCID_RE = re.compile(rb'<editor\b[^>]*?\borcid="([^"]+)"')
KEY_ATTR_RE = re.compile(rb'\bkey="([^"]*)"')
NAMED_ENTITY_RE = re.compile(rb"&([A-Za-z][A-Za-z0-9._-]*);")
ALLOWED_ENTITIES = {b"amp", b"lt", b"gt", b"quot", b"apos"}

# --- OpenAlex ---------------------------------------------------------------
OPENALEX_TEMPLATE = (
    "https://api.openalex.org/works"
    "?filter=authorships.author.orcid:{orcid}"
    "&per-page=5"
    "&select=id,doi,title,publication_year,type,authorships"
)
OPENALEX_MAX_REQUESTS = 5

# --- ORCID ------------------------------------------------------------------
ORCID_TEMPLATE = "https://pub.orcid.org/v3.0/{orcid}/person"
ORCID_MAX_REQUESTS = 5

# --- Crossref ---------------------------------------------------------------
CROSSREF_TEMPLATE = "https://api.crossref.org/works/{doi}"
CROSSREF_MAX_REQUESTS = 25
CROSSREF_MAX_KEPT = 10
CROSSREF_MIN_KEPT = 5

# --- Global caps ------------------------------------------------------------
TOTAL_NEW_BYTES_CAP = 400000
FILE_BYTES_CAP = 262144
MAX_RESPONSE_READ = 4 * 1024 * 1024

# The five ORCIDs are FIXED by the amended work order (`decisions.md`
# Correction 1: the POST-filter ranking, after rule 4 drops records carrying a
# named entity outside {amp, lt, gt, quot, apos}). They are not discovered by
# this script; it verifies that the observed ranking and counts still agree.
#
# Run `P1`/run 01 carried the superseded PRE-filter fourth ORCID
# `0000-0001-8202-285X` (raw count 11, post-filter count 0) and correctly
# refused the run instead of substituting identifiers.
EXPECTED_ORCID_COUNTS = (
    ("0000-0002-9669-5067", 14),
    ("0000-0001-9199-2110", 13),
    ("0000-0002-7380-5876", 12),
    ("0000-0001-9649-1358", 10),
    ("0000-0003-2123-8221", 10),
)
FIXED_ORCIDS = tuple(orcid for orcid, _count in EXPECTED_ORCID_COUNTS)

# Selection expectation recorded in `decisions.md` (2026-10-31): 59 records,
# 30458 record bytes, all `incollection`, team sizes 1-6. A different value is
# a signal that the upstream range moved; the run stops and the order is
# amended by a human, never by substituting a number.
EXPECTED_SELECTION_RECORDS = 59
EXPECTED_SELECTION_RECORD_BYTES = 30458
EXPECTED_SELECTION_TYPES = ("incollection",)
EXPECTED_SELECTION_MIN_TEAM = 1
EXPECTED_SELECTION_MAX_TEAM = 6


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


def http_get(url, extra_headers=None, read_limit=MAX_RESPONSE_READ, timeout=120):
    """One GET, no redirects, bounded read. Returns status/headers/body."""
    global _REQUEST_COUNT
    if _REQUEST_COUNT["n"] > 0:
        time.sleep(REQUEST_DELAY_SECONDS)
    _REQUEST_COUNT["n"] += 1

    headers = {"User-Agent": USER_AGENT, "Accept-Encoding": "identity"}
    if extra_headers:
        headers.update(extra_headers)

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
# DBLP extraction
# ---------------------------------------------------------------------------


def sha256_hex(data):
    return hashlib.sha256(data).hexdigest()


def load_reused_range(path):
    """Load and verify the proven 1 MiB range. Makes NO network request.

    The order permits skipping the DBLP request ONLY by reusing the exact bytes
    observed by run `P1`-02. Any missing file, wrong size or wrong sha256 raises
    OrderError: a different blob is a different observation, and falling back to
    a request here would silently convert a reuse run into a fetch run.
    """
    if not os.path.isfile(path):
        raise OrderError(
            "reused range %r does not exist; --reuse-cached-range requires the "
            "exact proven range file and never falls back to a DBLP request"
            % path
        )
    with open(path, "rb") as handle:
        blob = handle.read(DBLP_RANGE_BYTES + 1)
    if len(blob) != DBLP_RANGE_BYTES:
        raise OrderError(
            "reused range %r is %d bytes, expected exactly %d; the proven range "
            "is a fixed 1 MiB prefix" % (path, len(blob), DBLP_RANGE_BYTES)
        )
    digest = sha256_hex(blob)
    if digest != DBLP_REUSED_RANGE_SHA256:
        raise OrderError(
            "reused range %r has sha256 %s, expected the proven range %s; "
            "refusing to measure different bytes" % (path, digest, DBLP_REUSED_RANGE_SHA256)
        )
    print("DBLP: reused range sha256=%s (no request made)" % digest)
    sys.stdout.flush()
    return blob


def gunzip_prefix(blob):
    """Decompress a truncated gzip stream, tolerating the final deflate error."""
    engine = zlib.decompressobj(31)
    try:
        out = engine.decompress(blob)
    except zlib.error as exc:
        raise OrderError("the 1 MiB range is not a decompressible gzip stream: %s" % exc)
    try:
        out += engine.flush()
    except zlib.error:
        # Expected: the gzip member continues past byte 1048575.
        pass
    return out


def _comment_spans(data):
    return [(m.start(), m.end()) for m in COMMENT_RE.finditer(data)]


def _inside(spans, offset):
    for start, end in spans:
        if start <= offset < end:
            return True
        if start > offset:
            break
    return False


def extract_complete_records(data):
    """Return [(tag, record_bytes)] for complete top-level records, in order."""
    spans = _comment_spans(data)
    records = []
    pos = 0
    while True:
        match = RECORD_OPEN_RE.search(data, pos)
        if match is None:
            break
        if _inside(spans, match.start()):
            pos = match.end()
            continue
        tag = match.group(1)
        close = b"</" + tag + b">"
        end = data.find(close, match.end())
        if end < 0:
            # The record runs past the 1 MiB prefix: not complete, stop here.
            break
        records.append((tag, data[match.start() : end + len(close)]))
        pos = end + len(close)
    return records


def record_key(record):
    head = record[:512]
    match = KEY_ATTR_RE.search(head)
    if match is None:
        return b""
    return match.group(1)


def record_orcids(record):
    return [m.group(1) for m in ORCID_ATTR_RE.finditer(record)]


def record_team_size(record):
    """Number of `<author>` elements, i.e. the record's author team size."""
    return len(AUTHOR_OPEN_RE.findall(record))


def has_foreign_named_entity(record):
    for match in NAMED_ENTITY_RE.finditer(record):
        if match.group(1) not in ALLOWED_ENTITIES:
            return True
    return False


def build_dblp_sample(records):
    parts = [DBLP_PROLOG, b"<dblp>\n"]
    for record in records:
        parts.append(record)
        parts.append(b"\n")
    parts.append(b"</dblp>\n")
    return b"".join(parts)


def dblp_measure(decompressed):
    """Measure the range WITHOUT applying the fixed-ORCID gate.

    Every number this returns is printed by the caller before any gate can
    raise, so a stopped run still carries its own measurements. Never writes.
    """
    if len(decompressed) < DBLP_MIN_DECOMPRESSED:
        raise OrderError(
            "decompressed only %d bytes from the 1 MiB range; at least %d are "
            "required, so the upstream range no longer matches the observation"
            % (len(decompressed), DBLP_MIN_DECOMPRESSED)
        )

    complete = extract_complete_records(decompressed)
    type_counts = Counter(tag.decode() for tag, _record in complete)

    kept = []
    rejected_entities = 0
    for tag, record in complete:
        if not ORCID_ATTR_RE.search(record):
            continue
        if has_foreign_named_entity(record):
            rejected_entities += 1
            continue
        kept.append((tag, record))

    counts = Counter()
    for _tag, record in kept:
        for orcid in record_orcids(record):
            counts[orcid.decode("ascii")] += 1

    # Diagnostic only, NOT part of the selection rule: how many occurrences sit
    # on <editor> rather than <author>. It distinguishes "the window moved" from
    # "the earlier measurement counted a wider element set".
    editor_counts = Counter()
    for _tag, record in kept:
        for match in EDITOR_ORCID_RE.finditer(record):
            editor_counts[match.group(1).decode("ascii")] += 1

    ranking = sorted(counts.items(), key=lambda item: (-item[1], item[0]))
    total = sum(counts.values())
    return {
        "decompressed_bytes": len(decompressed),
        "complete_records": len(complete),
        "record_type_counts": type_counts,
        "kept_records": len(kept),
        "rejected_named_entity_records": rejected_entities,
        "orcid_occurrences": total,
        "orcid_distinct": len(counts),
        "orcid_repeated": sum(1 for c in counts.values() if c > 1),
        "orcid_max_count": max(counts.values()) if counts else 0,
        "orcid_ranking": ranking,
        "editor_orcid_counts": editor_counts,
        "kept": kept,
    }


def dblp_selection(measurement):
    """Apply the fixed-ORCID gate and the record/byte caps to a measurement.

    Raises OrderError when a stated requirement is not met. Never writes.
    """
    kept = measurement["kept"]
    ranking = measurement["orcid_ranking"]
    observed_top5 = [orcid for orcid, _count in ranking[:5]]
    if observed_top5 != list(FIXED_ORCIDS):
        raise OrderError(
            "observed ORCID ranking does not match the five ORCIDs fixed by the "
            "amended work order; refusing to substitute identifiers.\n"
            "  expected: %s\n  observed: %s\n  full ranking: %s"
            % (
                ", ".join(FIXED_ORCIDS),
                ", ".join(observed_top5),
                ", ".join("%s(%d)" % (o, c) for o, c in ranking[:12]),
            )
        )

    observed_counts = tuple(ranking[:5])
    if observed_counts != EXPECTED_ORCID_COUNTS:
        raise OrderError(
            "observed ORCID counts do not match the amended post-filter counts; "
            "refusing to substitute identifiers.\n"
            "  expected: %s\n  observed: %s"
            % (
                ", ".join("%s(%d)" % (o, c) for o, c in EXPECTED_ORCID_COUNTS),
                ", ".join("%s(%d)" % (o, c) for o, c in observed_counts),
            )
        )

    fixed = set(FIXED_ORCIDS)
    matched = []
    for tag, record in kept:
        if any(orcid.decode("ascii") in fixed for orcid in record_orcids(record)):
            matched.append((tag, record))
    matched.sort(key=lambda item: record_key(item[1]))

    selected = list(matched)
    while selected and (
        len(selected) > DBLP_MAX_RECORDS
        or len(build_dblp_sample([rec for _t, rec in selected])) > DBLP_MAX_BYTES
    ):
        selected.pop()
    if len(selected) < DBLP_MIN_RECORDS:
        raise OrderError(
            "only %d records survive the sample caps; at least %d are required"
            % (len(selected), DBLP_MIN_RECORDS)
        )

    payload = build_dblp_sample([rec for _t, rec in selected])
    if len(payload) > DBLP_MAX_BYTES:
        raise OrderError(
            "DBLP sample would be %d bytes, above the %d-byte per-file cap"
            % (len(payload), DBLP_MAX_BYTES)
        )

    return {
        "decompressed_bytes": measurement["decompressed_bytes"],
        "complete_records": measurement["complete_records"],
        "kept_records": measurement["kept_records"],
        "rejected_named_entity_records": measurement["rejected_named_entity_records"],
        "orcid_ranking": ranking,
        "matched_records": len(matched),
        "selected_records": len(selected),
        "record_bytes": sum(len(record) for _tag, record in selected),
        "payload": payload,
        "record_tags": sorted({tag.decode("ascii") for tag, _rec in selected}),
        "team_sizes": [record_team_size(record) for _tag, record in selected],
    }


def dblp_expected_gate(selection):
    """Compare the selection against the amended order's expected selection.

    Called AFTER the caller has printed the measured selection, so a stopped
    run still carries its own numbers. Raises OrderError on any difference: the
    expectation is part of the order, so a mismatch is an amendment request,
    never a licence to adjust a constant here.
    """
    sizes = selection["team_sizes"]
    observed_types = ",".join(selection["record_tags"])
    observed = (
        "records=%d record_bytes=%d payload_bytes=%d types=%s team_sizes=%s"
        % (
            selection["selected_records"],
            selection["record_bytes"],
            len(selection["payload"]),
            observed_types,
            "%d-%d" % (min(sizes), max(sizes)) if sizes else "n/a",
        )
    )
    expected = (
        "records=%d record_bytes=%d types=%s team_sizes=%d-%d"
        % (
            EXPECTED_SELECTION_RECORDS,
            EXPECTED_SELECTION_RECORD_BYTES,
            ",".join(EXPECTED_SELECTION_TYPES),
            EXPECTED_SELECTION_MIN_TEAM,
            EXPECTED_SELECTION_MAX_TEAM,
        )
    )
    print("EXPECTED SELECTION (decisions.md Correction 1, amended order):")
    print("  %s" % expected)
    print("OBSERVED SELECTION:")
    print("  %s" % observed)
    sys.stdout.flush()

    problems = []
    if selection["selected_records"] != EXPECTED_SELECTION_RECORDS:
        problems.append(
            "selected_records %d != %d"
            % (selection["selected_records"], EXPECTED_SELECTION_RECORDS)
        )
    if selection["record_bytes"] != EXPECTED_SELECTION_RECORD_BYTES:
        problems.append(
            "record_bytes %d != %d"
            % (selection["record_bytes"], EXPECTED_SELECTION_RECORD_BYTES)
        )
    if tuple(selection["record_tags"]) != EXPECTED_SELECTION_TYPES:
        problems.append(
            "record_types %s != %s"
            % (observed_types, ",".join(EXPECTED_SELECTION_TYPES))
        )
    if sizes and (
        min(sizes) < EXPECTED_SELECTION_MIN_TEAM
        or max(sizes) > EXPECTED_SELECTION_MAX_TEAM
    ):
        problems.append(
            "team_sizes %d-%d outside %d-%d"
            % (
                min(sizes),
                max(sizes),
                EXPECTED_SELECTION_MIN_TEAM,
                EXPECTED_SELECTION_MAX_TEAM,
            )
        )
    if problems:
        raise OrderError(
            "observed selection differs from the amended expectation; stopping "
            "instead of substituting a value or re-interpreting the rule.\n  "
            + "\n  ".join(problems)
        )
    print("EXPECTED: MATCH")
    sys.stdout.flush()


# ---------------------------------------------------------------------------
# Crossref helpers
# ---------------------------------------------------------------------------


def doi_slug(doi):
    slug = doi.lower().replace("/", "_").replace(":", "_")
    return re.sub(r"[^a-z0-9._-]", "", slug)


def openalex_work_id(work):
    raw = str(work.get("id") or "")
    return raw.rsplit("/", 1)[-1] if raw else ""


def openalex_doi(work):
    raw = work.get("doi")
    if not isinstance(raw, str) or not raw.strip():
        return None
    doi = raw.strip()
    lowered = doi.lower()
    for prefix in ("https://doi.org/", "http://doi.org/", "doi:"):
        if lowered.startswith(prefix):
            doi = doi[len(prefix) :]
            break
    doi = doi.strip()
    return doi or None


def crossref_has_author_orcid(body):
    try:
        payload = json.loads(body.decode("utf-8"))
    except (UnicodeDecodeError, ValueError):
        return False
    message = payload.get("message") if isinstance(payload, dict) else None
    if not isinstance(message, dict):
        return False
    authors = message.get("author")
    if not isinstance(authors, list):
        return False
    for author in authors:
        if isinstance(author, dict) and author.get("ORCID"):
            return True
    return False


# ---------------------------------------------------------------------------
# File helpers
# ---------------------------------------------------------------------------


def atomic_write(path, data):
    directory = os.path.dirname(path)
    os.makedirs(directory, exist_ok=True)
    tmp = path + ".tmp.%d" % os.getpid()
    with open(tmp, "wb") as handle:
        handle.write(data)
        handle.flush()
        os.fsync(handle.fileno())
    os.replace(tmp, path)


def rel(path):
    return os.path.relpath(path, DATASETS_ROOT)


# ---------------------------------------------------------------------------
# Modes
# ---------------------------------------------------------------------------


def planned_targets():
    return {
        "dblp": os.path.join(RAW_DIR, DBLP_OUT_NAME),
        "openalex": [
            os.path.join(RAW_DIR, "openalex-widened-%s.json" % orcid)
            for orcid in FIXED_ORCIDS
        ],
        "orcid": [
            os.path.join(RAW_DIR, "orcid-widened-%s.xml" % orcid) for orcid in FIXED_ORCIDS
        ],
    }


def local_openalex_dois():
    """DOIs already discoverable offline from committed OpenAlex files, if any."""
    pairs = []
    for orcid in FIXED_ORCIDS:
        path = os.path.join(RAW_DIR, "openalex-widened-%s.json" % orcid)
        if not os.path.exists(path):
            return None
        try:
            with open(path, "rb") as handle:
                payload = json.loads(handle.read().decode("utf-8"))
        except (UnicodeDecodeError, ValueError, OSError):
            return None
        for work in payload.get("results") or []:
            work_id = openalex_work_id(work)
            doi = openalex_doi(work)
            if work_id and doi:
                pairs.append((work_id, doi))
    return pairs


def run_dry_run():
    targets = planned_targets()
    print("WIDENED CORPUS DRY RUN - nothing is fetched, nothing is written")
    print("snapshot_id:      %s" % SNAPSHOT_ID)
    print("retrieval date:   %s" % RETRIEVAL_DATE)
    print("total byte cap:   %d bytes under datasets/samples/raw/" % TOTAL_NEW_BYTES_CAP)
    print("per-file cap:     %d bytes" % FILE_BYTES_CAP)
    print("user agent:       %s" % USER_AGENT)
    print("delay:            %.0f s between requests" % REQUEST_DELAY_SECONDS)
    print("")

    print("---- DBLP: exactly ONE range request")
    print("url:              %s" % DBLP_URL)
    print("range header:     Range: %s" % DBLP_RANGE_HEADER)
    print("required status:  206 with Content-Range starting %r"
          % DBLP_CONTENT_RANGE_PREFIX)
    print("response bytes:   exactly %d" % DBLP_RANGE_BYTES)
    print("max_bytes:        %d" % DBLP_MAX_BYTES)
    print("records:          <= %d, >= %d" % (DBLP_MAX_RECORDS, DBLP_MIN_RECORDS))
    print("target:           datasets/%s" % rel(targets["dblp"]))
    print("cache (optional): datasets/%s" % os.path.relpath(CACHE_PATH, DATASETS_ROOT))
    print(
        "reuse option:     --reuse-cached-range PATH (sha256 %s; no DBLP request)"
        % DBLP_REUSED_RANGE_SHA256
    )
    print("fixed ORCIDs (post-filter, decisions.md Correction 1):")
    for orcid, count in EXPECTED_ORCID_COUNTS:
        print("                  %s  (%d)" % (orcid, count))
    print(
        "expected selection: %d records, %d record bytes, types=%s, team sizes %d-%d"
        % (
            EXPECTED_SELECTION_RECORDS,
            EXPECTED_SELECTION_RECORD_BYTES,
            ",".join(EXPECTED_SELECTION_TYPES),
            EXPECTED_SELECTION_MIN_TEAM,
            EXPECTED_SELECTION_MAX_TEAM,
        )
    )
    print("")

    print("---- OpenAlex: at most %d requests" % OPENALEX_MAX_REQUESTS)
    for orcid, path in zip(FIXED_ORCIDS, targets["openalex"]):
        print("url:              %s" % OPENALEX_TEMPLATE.format(orcid=orcid))
        print("max_bytes:        %d" % FILE_BYTES_CAP)
        print("target:           datasets/%s" % rel(path))
    print("")

    print("---- ORCID: at most %d requests" % ORCID_MAX_REQUESTS)
    for orcid, path in zip(FIXED_ORCIDS, targets["orcid"]):
        print("url:              %s" % ORCID_TEMPLATE.format(orcid=orcid))
        print("max_bytes:        %d" % FILE_BYTES_CAP)
        print("target:           datasets/%s" % rel(path))
    print("")

    print("---- Crossref: at most %d requests, at most %d files kept"
          % (CROSSREF_MAX_REQUESTS, CROSSREF_MAX_KEPT))
    pairs = local_openalex_dois()
    if pairs is None:
        print("url:              %s" % CROSSREF_TEMPLATE.format(doi="<url-encoded doi>"))
        print("note:             no committed openalex-widened-*.json yet, so the DOI")
        print("                  list is only known after the OpenAlex step")
    else:
        ordered = sorted(pairs, key=lambda item: item[0])
        for _work_id, doi in ordered[:CROSSREF_MAX_REQUESTS]:
            print("url:              %s"
                  % CROSSREF_TEMPLATE.format(doi=urllib.parse.quote(doi, safe="")))
            print("max_bytes:        %d" % FILE_BYTES_CAP)
            print("target:           datasets/samples/raw/crossref-widened-%s.json"
                  % doi_slug(doi))
    print("")
    print("drop rule:        when the total cap would be exceeded, drop Crossref")
    print("                  files in reverse DOI order, never below %d"
          % CROSSREF_MIN_KEPT)
    return 0


def run_confirm(reuse_cached_range=None):
    plan = []          # list of (absolute path, bytes, description)
    report = []        # acquisition log lines

    # 1. DBLP: exactly one range request, or the proven range with NO request.
    #    The reuse branch never constructs an HTTP request, so "no DBLP
    #    request" is structural rather than a promise.
    cache_body = None
    if reuse_cached_range:
        body = load_reused_range(reuse_cached_range)
        report.append(
            "DBLP: source=reused-range path=%s sha256=%s (no request made)"
            % (reuse_cached_range, sha256_hex(body))
        )
        report.append("DBLP: requests_made=0")
        report.append(
            "DBLP: response_metadata=inherited from %s (no DBLP request was made "
            "in this run); evidence=%s"
            % (OBSERVED_RANGE_SOURCE, OBSERVED_RANGE_EVIDENCE)
        )
        report.append("DBLP: observed_status=%d" % OBSERVED_RANGE_STATUS)
        report.append("DBLP: observed_content_range=%s" % OBSERVED_RANGE_CONTENT_RANGE)
        report.append("DBLP: observed_etag=%s" % OBSERVED_RANGE_ETAG)
        report.append("DBLP: observed_last_modified=%s" % OBSERVED_RANGE_LAST_MODIFIED)
        report.append("DBLP: observed_content_length=%d" % DBLP_RANGE_BYTES)
    else:
        response = http_get(
            DBLP_URL,
            extra_headers={"Range": DBLP_RANGE_HEADER, "Accept": "application/gzip"},
            read_limit=DBLP_RANGE_BYTES,
        )
        if response["status"] != 206:
            raise OrderError(
                "DBLP answered HTTP %d, not 206, for Range %s"
                % (response["status"], DBLP_RANGE_HEADER)
            )
        content_range = response["headers"].get("content-range", "")
        if not content_range.startswith(DBLP_CONTENT_RANGE_PREFIX):
            raise OrderError(
                "DBLP Content-Range is %r, expected a value starting %r"
                % (content_range, DBLP_CONTENT_RANGE_PREFIX)
            )
        body = response["body"]
        if len(body) != DBLP_RANGE_BYTES:
            raise OrderError(
                "DBLP range body is %d bytes, expected exactly %d"
                % (len(body), DBLP_RANGE_BYTES)
            )

        # Printed before any later gate can raise: the response's own identity
        # is evidence and must survive a stopped run.
        print("DBLP RESPONSE:")
        print("  status=%d" % response["status"])
        print("  content-range=%s" % content_range)
        print("  etag=%s" % response["headers"].get("etag", "<absent>"))
        print("  last-modified=%s" % response["headers"].get("last-modified", "<absent>"))
        print("  content-length=%s" % response["headers"].get("content-length", "<absent>"))
        print("  gzip_bytes=%d" % len(body))
        print("  gzip_sha256=%s" % sha256_hex(body))
        sys.stdout.flush()

        cache_body = body
        report.append(
            "DBLP: source=range-request url=%s range=%s requests_made=1"
            % (DBLP_URL, DBLP_RANGE_HEADER)
        )
        report.append("DBLP: status=%d" % response["status"])
        report.append("DBLP: content-range=%s" % content_range)
        report.append("DBLP: etag=%s" % response["headers"].get("etag", "<absent>"))
        report.append(
            "DBLP: last-modified=%s"
            % response["headers"].get("last-modified", "<absent>")
        )
        report.append(
            "DBLP: content-length=%s"
            % response["headers"].get("content-length", "<absent>")
        )

    if reuse_cached_range and _REQUEST_COUNT["n"] != 0:
        raise OrderError(
            "reuse mode made %d request(s) before the DBLP stage finished; it "
            "must make none" % _REQUEST_COUNT["n"]
        )

    if cache_body is not None:
        os.makedirs(CACHE_DIR, exist_ok=True)
        atomic_write(CACHE_PATH, cache_body)
    try:

        decompressed = gunzip_prefix(body)
        measurement = dblp_measure(decompressed)

        # Print the measurement BEFORE any gate can raise, so a stopped run
        # still carries the numbers a reviewer needs to diagnose it.
        print("MEASURED (from the single 1 MiB range):")
        print("  decompressed_bytes=%d" % measurement["decompressed_bytes"])
        print("  complete_records=%d" % measurement["complete_records"])
        print(
            "  record_type_counts=%s"
            % ", ".join(
                "%s(%d)" % (t, c)
                for t, c in sorted(measurement["record_type_counts"].items())
            )
        )
        print("  kept_records=%d" % measurement["kept_records"])
        print(
            "  rejected_named_entity_records=%d"
            % measurement["rejected_named_entity_records"]
        )
        print(
            "  author_orcid_occurrences=%d distinct=%d repeated=%d max=%d"
            % (
                measurement["orcid_occurrences"],
                measurement["orcid_distinct"],
                measurement["orcid_repeated"],
                measurement["orcid_max_count"],
            )
        )
        print(
            "  author_orcid_ranking=%s"
            % ", ".join(
                "%s(%d)" % (o, c) for o, c in measurement["orcid_ranking"][:12]
            )
        )
        print(
            "  diagnostic_editor_orcid_occurrences=%d distinct=%d"
            % (
                sum(measurement["editor_orcid_counts"].values()),
                len(measurement["editor_orcid_counts"]),
            )
        )
        sys.stdout.flush()

        selection = dblp_selection(measurement)
        dblp_expected_gate(selection)

        # Prove the selection is reproducible from the same bytes in memory.
        rederived = dblp_selection(dblp_measure(gunzip_prefix(body)))
        if rederived["payload"] != selection["payload"]:
            raise OrderError("DBLP selection is not reproducible from the cached range")

        plan.append((planned_targets()["dblp"], selection["payload"], "dblp"))
        report.append("DBLP: gzip_bytes=%d" % len(body))
        report.append("DBLP: gzip_sha256=%s" % sha256_hex(body))
        report.append("DBLP: decompressed_bytes=%d" % selection["decompressed_bytes"])
        report.append("DBLP: complete_records=%d" % selection["complete_records"])
        report.append("DBLP: kept_records=%d" % selection["kept_records"])
        report.append(
            "DBLP: rejected_named_entity_records=%d"
            % selection["rejected_named_entity_records"]
        )
        report.append(
            "DBLP: orcid_ranking=%s"
            % ", ".join("%s(%d)" % (o, c) for o, c in selection["orcid_ranking"])
        )
        report.append("DBLP: matched_records=%d" % selection["matched_records"])
        report.append("DBLP: selected_records=%d" % selection["selected_records"])
        report.append("DBLP: record_bytes=%d" % selection["record_bytes"])
        report.append(
            "DBLP: record_types=%s" % ", ".join(selection["record_tags"])
        )
        report.append(
            "DBLP: team_sizes=%s"
            % ", ".join(str(size) for size in selection["team_sizes"])
        )
        report.append("DBLP: expected_selection=MATCH")
        report.append(
            "DBLP: sample_bytes=%d sha256=%s"
            % (len(selection["payload"]), sha256_hex(selection["payload"]))
        )
    finally:
        # The cache is optional and would exceed the per-file cap that
        # validate_manifest.py enforces over datasets/**, so it is removed
        # before this process exits. A reuse run never writes it: the proven
        # bytes already live outside the repository.
        if cache_body is not None and os.path.exists(CACHE_PATH):
            os.remove(CACHE_PATH)
        if os.path.isdir(CACHE_DIR) and not os.listdir(CACHE_DIR):
            os.rmdir(CACHE_DIR)

    # 2. OpenAlex: one request per fixed ORCID ------------------------------
    works = []
    for orcid, path in zip(FIXED_ORCIDS, planned_targets()["openalex"]):
        response = http_get(OPENALEX_TEMPLATE.format(orcid=orcid))
        if response["status"] != 200:
            raise OrderError(
                "OpenAlex answered HTTP %d for ORCID %s" % (response["status"], orcid)
            )
        body = response["body"]
        try:
            payload = json.loads(body.decode("utf-8"))
        except (UnicodeDecodeError, ValueError) as exc:
            raise OrderError("OpenAlex body for %s is not JSON: %s" % (orcid, exc))
        results = payload.get("results")
        if not isinstance(results, list):
            raise OrderError("OpenAlex body for %s has no results list" % orcid)
        if len(body) > FILE_BYTES_CAP:
            raise OrderError(
                "OpenAlex body for %s is %d bytes, above the %d-byte per-file cap"
                % (orcid, len(body), FILE_BYTES_CAP)
            )
        plan.append((path, body, "openalex"))
        for work in results:
            works.append((work, orcid))
        report.append(
            "OPENALEX: orcid=%s status=200 bytes=%d sha256=%s works=%d"
            % (orcid, len(body), sha256_hex(body), len(results))
        )

    # 3. ORCID: one request per fixed ORCID ----------------------------------
    for orcid, path in zip(FIXED_ORCIDS, planned_targets()["orcid"]):
        response = http_get(
            ORCID_TEMPLATE.format(orcid=orcid),
            extra_headers={"Accept": "application/xml"},
        )
        if response["status"] != 200:
            raise OrderError(
                "ORCID answered HTTP %d for %s" % (response["status"], orcid)
            )
        body = response["body"]
        if b"<person" not in body[:2048]:
            raise OrderError(
                "ORCID body for %s does not look like a person XML record"
                % orcid
            )
        if len(body) > FILE_BYTES_CAP:
            raise OrderError(
                "ORCID body for %s is %d bytes, above the %d-byte per-file cap"
                % (orcid, len(body), FILE_BYTES_CAP)
            )
        plan.append((path, body, "orcid"))
        report.append(
            "ORCID: orcid=%s status=200 bytes=%d sha256=%s"
            % (orcid, len(body), sha256_hex(body))
        )

    # 4. Crossref: one request per OpenAlex DOI, up to 25 --------------------
    ordered = sorted(
        ((openalex_work_id(work), openalex_doi(work)) for work, _o in works),
        key=lambda item: item[0],
    )
    seen_dois = set()
    crossref_items = []
    requests_made = 0
    for work_id, doi in ordered:
        if doi is None:
            continue
        if doi.lower() in seen_dois:
            continue
        if requests_made >= CROSSREF_MAX_REQUESTS:
            break
        seen_dois.add(doi.lower())
        requests_made += 1
        url = CROSSREF_TEMPLATE.format(doi=urllib.parse.quote(doi, safe=""))
        response = http_get(url)
        if response["status"] == 404:
            # Amended work order: a Crossref 404 means the DOI is not deposited
            # in Crossref. It is recorded and skipped, not fatal. The response
            # body is NOT stored, because there is no record to store.
            print("CROSSREF: doi=%s status=404 skipped" % doi)
            sys.stdout.flush()
            report.append("CROSSREF: doi=%s status=404 skipped" % doi)
            continue
        if response["status"] != 200:
            raise OrderError(
                "Crossref answered HTTP %d for DOI %s" % (response["status"], doi)
            )
        body = response["body"]
        if len(body) > FILE_BYTES_CAP:
            raise OrderError(
                "Crossref body for DOI %s is %d bytes, above the %d-byte per-file cap"
                % (doi, len(body), FILE_BYTES_CAP)
            )
        crossref_items.append(
            {
                "work_id": work_id,
                "doi": doi,
                "path": os.path.join(
                    RAW_DIR, "crossref-widened-%s.json" % doi_slug(doi)
                ),
                "body": body,
                "has_orcid": crossref_has_author_orcid(body),
            }
        )
        report.append(
            "CROSSREF: doi=%s status=200 bytes=%d sha256=%s author_orcid=%s"
            % (doi, len(body), sha256_hex(body), crossref_items[-1]["has_orcid"])
        )

    kept = [item for item in crossref_items if item["has_orcid"]][:CROSSREF_MAX_KEPT]
    if len(kept) < CROSSREF_MAX_KEPT:
        remaining = [item for item in crossref_items if item not in kept]
        kept.extend(remaining[: CROSSREF_MAX_KEPT - len(kept)])

    # 5. Enforce the byte caps before anything else is committed -------------
    def total_bytes():
        return sum(len(data) for _p, data, _k in plan) + sum(
            len(item["body"]) for item in kept
        )

    dropped = 0
    while total_bytes() > TOTAL_NEW_BYTES_CAP and len(kept) > CROSSREF_MIN_KEPT:
        kept.pop()
        dropped += 1
    if total_bytes() > TOTAL_NEW_BYTES_CAP:
        raise OrderError(
            "would write %d bytes under datasets/samples/raw/, above the %d-byte "
            "cap, and Crossref cannot be dropped below %d files"
            % (total_bytes(), TOTAL_NEW_BYTES_CAP, CROSSREF_MIN_KEPT)
        )
    if len(kept) < CROSSREF_MIN_KEPT:
        raise OrderError(
            "only %d Crossref records carry an author ORCID or are available; at "
            "least %d are required" % (len(kept), CROSSREF_MIN_KEPT)
        )
    if dropped:
        report.append("CROSSREF: dropped %d file(s) in reverse DOI order" % dropped)

    for item in kept:
        plan.append((item["path"], item["body"], "crossref"))

    seen_paths = set()
    for path, data, kind in plan:
        if path in seen_paths:
            raise OrderError("duplicate target path in plan: %s" % rel(path))
        seen_paths.add(path)
        if len(data) > FILE_BYTES_CAP:
            raise OrderError(
                "%s would be %d bytes, above the %d-byte per-file cap"
                % (rel(path), len(data), FILE_BYTES_CAP)
            )
        if kind == "crossref":
            report.append(
                "CROSSREF: kept doi=%s path=%s bytes=%d sha256=%s"
                % (
                    next(i["doi"] for i in kept if i["path"] == path),
                    rel(path),
                    len(data),
                    sha256_hex(data),
                )
            )

    # 6. Commit ------------------------------------------------------------
    for path, data, _kind in plan:
        atomic_write(path, data)

    print("ACQUISITION SUMMARY")
    for line in report:
        print(line)
    print("")
    written = 0
    for path, data, kind in plan:
        written += len(data)
        print(
            "WROTE: %-9s %s bytes=%d sha256=%s"
            % (kind, rel(path), len(data), sha256_hex(data))
        )
    print("")
    print("TOTAL: files=%d bytes=%d cap=%d" % (len(plan), written, TOTAL_NEW_BYTES_CAP))
    print("REQUESTS: total=%d" % _REQUEST_COUNT["n"])
    print("ACQUISITION: PASS")
    return 0


def run_check():
    failures = 0
    checked = 0
    print("== fetch_widened_corpus.py --check (offline, no network) ==")
    if not os.path.exists(CHECKSUM_PATH):
        print("FAIL: missing datasets/checksums/samples.sha256")
        return 1
    with open(CHECKSUM_PATH, "r", encoding="utf-8") as handle:
        lines = handle.read().splitlines()

    for line in lines:
        entry = line.strip()
        if not entry or entry.startswith("#"):
            continue
        parts = entry.split()
        if len(parts) != 2:
            print("FAIL: malformed checksum line: %s" % entry)
            failures += 1
            continue
        expected, relative = parts
        checked += 1
        path = os.path.join(DATASETS_ROOT, relative)
        if not os.path.exists(path):
            print("FAIL: absent %s" % relative)
            failures += 1
            continue
        with open(path, "rb") as handle:
            actual = sha256_hex(handle.read())
        if actual == expected:
            print("CHECK: sha256 %s PASS" % relative)
        else:
            print(
                "CHECK: sha256 %s FAIL expected=%s actual=%s"
                % (relative, expected, actual)
            )
            failures += 1

    target = planned_targets()["dblp"]
    if os.path.exists(CACHE_PATH):
        with open(CACHE_PATH, "rb") as handle:
            cached = handle.read()
        selection = dblp_selection(dblp_measure(gunzip_prefix(cached)))
        committed = b""
        if os.path.exists(target):
            with open(target, "rb") as handle:
                committed = handle.read()
        if selection["payload"] == committed:
            print(
                "CHECK: selection MATCH records=%d bytes=%d sha256=%s"
                % (
                    selection["selected_records"],
                    len(committed),
                    sha256_hex(committed),
                )
            )
        else:
            print(
                "CHECK: selection MISMATCH derived_bytes=%d committed_bytes=%d"
                % (len(selection["payload"]), len(committed))
            )
            failures += 1
    else:
        print("CHECK: selection N/A (no cached range)")

    print("CHECK: checked=%d failures=%d" % (checked, failures))
    if failures:
        print("CHECK: FAIL")
        return 1
    print("CHECK: PASS")
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(
        description=(
            "Bounded, provenance-preserving acquisition of the Phase 6 widened "
            "corpus. Dry run by default."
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
        help="offline verification of committed files (no network)",
    )
    parser.add_argument(
        "--reuse-cached-range",
        metavar="PATH",
        default=None,
        help=(
            "perform the acquisition using exactly the proven 1 MiB range at "
            "PATH (sha256 enforced); makes NO DBLP request"
        ),
    )
    args = parser.parse_args(argv)

    if args.check and args.reuse_cached_range:
        print(
            "ORDER VIOLATION: --check is offline and --reuse-cached-range runs "
            "the online acquisition; they cannot be combined",
            file=sys.stderr,
        )
        return 2

    try:
        if args.check:
            return run_check()
        if args.reuse_cached_range:
            return run_confirm(reuse_cached_range=args.reuse_cached_range)
        if args.confirm:
            return run_confirm()
        return run_dry_run()
    except OrderError as exc:
        print("ORDER VIOLATION: %s" % exc, file=sys.stderr)
        print("STATUS: STOPPED - nothing was substituted and no cap was relaxed")
        return 2


if __name__ == "__main__":
    sys.exit(main())
