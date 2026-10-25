#!/bin/sh
# datasets/scripts/fetch_sample.sh
#
# Bounded, idempotent sample fetcher for the ScholarChain dataset portfolio.
#
# Safety contract (enforced by this script, not by convention):
#   1. DRY RUN BY DEFAULT. With no arguments nothing is fetched and nothing is
#      written. The script prints the exact URL, byte cap, target path and the
#      expected sha256 that would be checked.
#   2. A real fetch requires BOTH --confirm AND --max-bytes N.
#   3. --max-bytes may never exceed 262144 (256 KiB). The planning default is
#      65536 bytes.
#   4. Only endpoints in the ALLOWLIST below can be fetched. There is no --url
#      option, so a caller cannot introduce an arbitrary URL.
#   5. Every allowlisted URL is re-checked against a DENYLIST at runtime. The
#      denylist rejects archive/compressed corpus patterns (dblp.xml.gz,
#      *.tar.gz, *.zip, ...), s3:// URLs, and API pages requesting more than 5
#      rows. A full-corpus URL is unreachable from this script even if someone
#      edits the allowlist.
#   6. sha256 is verified after the fetch. A mismatch removes the temporary
#      file, leaves the committed sample untouched and exits non-zero.
#   7. Writes are atomic: fetch to a temporary file in the target directory,
#      verify, then rename.
#   8. --verify-only re-checks committed samples against
#      datasets/checksums/samples.sha256 and never touches the network.
#
# Environment: none. No credentials are read, requested or forwarded.

set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
DATASETS_ROOT=$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)
CHECKSUM_FILE="$DATASETS_ROOT/checksums/samples.sha256"

# Planning default = 65536 bytes. Hard ceiling = 262144 bytes (256 KiB).
DEFAULT_MAX_BYTES=65536
HARD_MAX_BYTES=262144

DRY_RUN=1
CONFIRM=0
MAX_BYTES=""
ONLY=""
VERIFY_ONLY=0

usage() {
  cat <<'USAGE'
Usage: fetch_sample.sh [--dry-run] [--confirm --max-bytes N] [--only NAME] [--verify-only]

  (no arguments)        Dry run. Prints the plan and fetches nothing.
  --dry-run             Same as no arguments.
  --confirm             Required for a real fetch. Refused on its own.
  --max-bytes N         Required with --confirm. 1..262144. Never above 262144.
  --only NAME           Restrict to one allowlist entry (see --dry-run output).
  --verify-only         Offline sha256 verification of committed samples.
  --help                This text.

Examples:
  sh datasets/scripts/fetch_sample.sh
  sh datasets/scripts/fetch_sample.sh --confirm --max-bytes 65536 --only crossref_work
  sh datasets/scripts/fetch_sample.sh --verify-only
USAGE
}

# ---------------------------------------------------------------------------
# ALLOWLIST. Format: name|url|planning_cap|target_path_relative_to_datasets
# Only these URLs are reachable. No user-supplied URL is accepted.
# ---------------------------------------------------------------------------
allowlisted_endpoints() {
  cat <<'ENDPOINTS'
dblp_readme|https://dblp.org/xml/README.txt|65536|samples/raw/dblp-xml-readme.txt
dblp_dtd|https://dblp.org/xml/dblp.dtd|65536|schemas/dblp.dtd
dblp_snapshot_md5|https://dblp.org/xml/dblp.xml.gz.md5|1024|samples/raw/dblp.xml.gz.md5
crossref_work|https://api.crossref.org/works?rows=1&sort=is-referenced-by-count&order=desc&select=DOI,title,type,issued,author|65536|samples/raw/crossref-work.json
openalex_work|https://api.openalex.org/works/doi:10.1016/s0021-9258(19)52451-6?select=id,doi,title,publication_year,type,authorships|131072|samples/raw/openalex-work.json
orcid_person|https://pub.orcid.org/v3.0/0000-0002-6814-660X/person|65536|samples/raw/orcid-person.xml
opencitations_meta|https://opencitations.net/meta/api/v1/metadata/doi:10.1016/s0021-9258(19)52451-6|65536|samples/raw/opencitations-meta.json
ENDPOINTS
}

log() { printf '%s\n' "$*"; }
die() { printf 'REFUSED: %s\n' "$*" >&2; exit 2; }
fail() { printf 'FAIL: %s\n' "$*" >&2; }

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | cut -d' ' -f1
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1" | cut -d' ' -f1
  else
    printf 'ERROR: neither sha256sum nor shasum is available\n' >&2
    return 1
  fi
}

byte_size_of() {
  wc -c <"$1" | tr -d ' '
}

# Expected sha256 for a committed sample, if recorded. Empty when unknown.
expected_sha() {
  [ -f "$CHECKSUM_FILE" ] || return 0
  awk -v p="$1" '$2 == p { print $1; exit }' "$CHECKSUM_FILE"
}

# Return 0 (denied) when the URL matches a full-corpus or unsafe pattern.
url_is_denied() {
  _u=$1
  _lower=$(printf '%s' "$_u" | tr 'A-Z' 'a-z')

  case "$_u" in
    https://*) : ;;
    *) return 0 ;;
  esac

  # Compressed corpus / archive shapes. A bare .md5 sidecar stays allowed.
  case "$_lower" in
    *.tar.gz | *.tar.bz2 | *.tar | *.tgz | *.zip) return 0 ;;
    *.xml.gz | *.jsonl.gz | *.json.gz | *.csv.gz | *.tsv.gz) return 0 ;;
    *dblp.xml) return 0 ;;
    *dblp.xml.gz) return 0 ;;
  esac

  # Cloud object stores and bulk-sync flags.
  case "$_lower" in
    *s3://*) return 0 ;;
    *s3.amazonaws.com*) return 0 ;;
    *no-sign-request*) return 0 ;;
    *openalex-snapshot*) return 0 ;;
    */snapshot/data/*) return 0 ;;
  esac

  # API pagination guards: rows=/per-page= must not exceed 5.
  for _param in rows per-page; do
    _val=$(printf '%s' "$_u" | grep -o "${_param}=[0-9][0-9]*" | head -n 1 | cut -d'=' -f2 || true)
    if [ -n "${_val:-}" ] && [ "$_val" -gt 5 ]; then
      return 0
    fi
  done

  return 1
}

check_allowlist_safety() {
  _fail=0
  _ep=$1
  while IFS='|' read -r _name _url _plan_cap _target; do
    [ -n "${_name:-}" ] || continue
    if url_is_denied "$_url"; then
      fail "allowlist entry $_name resolves to a denied URL: $_url"
      _fail=1
    fi
    case "$_plan_cap" in
      '' | *[!0-9]*) fail "allowlist entry $_name has a non-numeric cap"; _fail=1 ;;
      *)
        if [ "$_plan_cap" -gt "$HARD_MAX_BYTES" ]; then
          fail "allowlist entry $_name cap $_plan_cap exceeds hard cap $HARD_MAX_BYTES"
          _fail=1
        fi
        ;;
    esac
    case "$_target" in
      samples/* | schemas/*) : ;;
      *) fail "allowlist entry $_name has an out-of-tree target: $_target"; _fail=1 ;;
    esac
  done <"$_ep"
  return "$_fail"
}

verify_only() {
  log "== verify-only (offline, no network) =="
  if [ ! -f "$CHECKSUM_FILE" ]; then
    fail "missing checksum file: datasets/checksums/samples.sha256"
    return 1
  fi
  _fail=0
  _checked=0
  while read -r _hash _path; do
    [ -n "${_hash:-}" ] || continue
    case "$_hash" in \#*) continue ;; esac
    [ -n "${_path:-}" ] || continue
    _abs="$DATASETS_ROOT/$_path"
    _checked=$((_checked + 1))
    if [ ! -f "$_abs" ]; then
      fail "absent $_path"
      _fail=$((_fail + 1))
      continue
    fi
    _actual=$(sha256_of "$_abs")
    if [ "$_actual" = "$_hash" ]; then
      log "PASS sha256 $_path"
    else
      fail "sha256 $_path expected=$_hash actual=$_actual"
      _fail=$((_fail + 1))
    fi
  done <"$CHECKSUM_FILE"

  # Any committed payload file without a recorded checksum is a failure.
  for _f in "$DATASETS_ROOT"/samples/raw/* "$DATASETS_ROOT"/samples/generated/*; do
    [ -f "$_f" ] || continue
    _rel=${_f#"$DATASETS_ROOT"/}
    if ! awk -v p="$_rel" '$2 == p { found = 1 } END { exit(found ? 0 : 1) }' "$CHECKSUM_FILE"; then
      fail "no checksum recorded for $_rel"
      _fail=$((_fail + 1))
    fi
  done

  log "checked=$_checked failures=$_fail"
  if [ "$_fail" -ne 0 ]; then
    return 1
  fi
  log "PASS verify-only"
  return 0
}

do_fetch() {
  _name=$1
  _url=$2
  _cap=$3
  _target="$DATASETS_ROOT/$4"

  case "$_url" in
    https://*) : ;;
    *) die "non-https URL for $_name: $_url" ;;
  esac
  if url_is_denied "$_url"; then
    die "URL for $_name is on the full-corpus/unsafe denylist: $_url"
  fi
  case "$_target" in
    "$DATASETS_ROOT"/samples/?* | "$DATASETS_ROOT"/schemas/?*) : ;;
    *) die "target escapes the datasets tree: $_target" ;;
  esac
  if [ "$_cap" -lt 1 ] || [ "$_cap" -gt "$HARD_MAX_BYTES" ]; then
    die "cap $_cap for $_name is outside 1..$HARD_MAX_BYTES"
  fi

  _expected=$(expected_sha "$4")

  log "---- $_name"
  log "url:             $_url"
  log "max_bytes:       $_cap"
  log "target:          datasets/$4"
  log "expected_sha256: ${_expected:-<unrecorded>}"

  if [ "$DRY_RUN" -eq 1 ]; then
    log "would fetch:     NO (dry run; needs --confirm --max-bytes N)"
    return 0
  fi

  _dir=$(dirname -- "$_target")
  mkdir -p "$_dir"
  _tmp=$(mktemp "$_dir/.fetch.XXXXXX") || die "cannot create a temp file in $_dir"
  # shellcheck disable=SC2064
  trap "rm -f '$_tmp'" EXIT INT TERM HUP

  log "fetching:        yes (bounded to $_cap bytes)"
  if ! curl -fsSL --proto '=https' --tlsv1.2 --max-time 60 \
      --max-filesize "$_cap" -o "$_tmp" "$_url"; then
    fail "curl failed or exceeded $_cap bytes for $_name"
    return 3
  fi

  _size=$(byte_size_of "$_tmp")
  if [ "$_size" -gt "$_cap" ]; then
    fail "downloaded $_size bytes, cap was $_cap, for $_name"
    return 3
  fi

  _actual=$(sha256_of "$_tmp")
  log "bytes:           $_size"
  log "sha256:          $_actual"

  if [ -n "$_expected" ] && [ "$_actual" != "$_expected" ]; then
    fail "sha256 mismatch for $_name (expected=$_expected actual=$_actual)"
    return 4
  fi

  mv -f "$_tmp" "$_target"
  trap - EXIT INT TERM HUP

  if [ -z "$_expected" ]; then
    log "note:            no recorded checksum yet; record this line in checksums/samples.sha256:"
    log "                 $_actual  $4"
  else
    log "checksum:        verified against checksums/samples.sha256"
  fi
  log "wrote:           datasets/$4"
  return 0
}

main() {
  while [ "$#" -gt 0 ]; do
    case "$1" in
      --dry-run) DRY_RUN=1 ;;
      --confirm) CONFIRM=1; DRY_RUN=0 ;;
      --max-bytes)
        [ "$#" -ge 2 ] || die "--max-bytes needs a value"
        MAX_BYTES=$2
        shift
        ;;
      --max-bytes=*) MAX_BYTES=${1#--max-bytes=} ;;
      --only)
        [ "$#" -ge 2 ] || die "--only needs a value"
        ONLY=$2
        shift
        ;;
      --only=*) ONLY=${1#--only=} ;;
      --verify-only) VERIFY_ONLY=1 ;;
      --help | -h) usage; return 0 ;;
      *) die "unknown argument: $1 (see --help)" ;;
    esac
    shift
  done

  if [ "$VERIFY_ONLY" -eq 1 ]; then
    verify_only
    return $?
  fi

  if [ "$CONFIRM" -eq 1 ]; then
    [ -n "$MAX_BYTES" ] || die "--confirm requires an explicit --max-bytes N"
    case "$MAX_BYTES" in
      '' | *[!0-9]*) die "--max-bytes must be an integer" ;;
    esac
    if [ "$MAX_BYTES" -gt "$HARD_MAX_BYTES" ]; then
      die "--max-bytes $MAX_BYTES exceeds hard cap $HARD_MAX_BYTES (256 KiB)"
    fi
    if [ "$MAX_BYTES" -lt 1 ]; then
      die "--max-bytes must be at least 1"
    fi
  elif [ -n "$MAX_BYTES" ]; then
    die "--max-bytes requires --confirm"
  fi

  _ep_file=$(mktemp "${TMPDIR:-/tmp}/scholarchain-endpoints.XXXXXX")
  # shellcheck disable=SC2064
  trap "rm -f '$_ep_file'" EXIT INT TERM HUP
  allowlisted_endpoints >"$_ep_file"

  log "== ScholarChain bounded sample fetch =="
  if [ "$CONFIRM" -eq 1 ]; then
    log "mode:            REAL FETCH (confirmed, cap $MAX_BYTES bytes)"
  else
    log "mode:            dry run (nothing is fetched or written)"
    log "planning cap:    $DEFAULT_MAX_BYTES bytes (hard cap $HARD_MAX_BYTES)"
  fi
  log "checksum file:   datasets/checksums/samples.sha256"
  log ""

  if ! check_allowlist_safety "$_ep_file"; then
    rm -f "$_ep_file"
    trap - EXIT INT TERM HUP
    fail "allowlist safety check failed; refusing to continue"
    return 2
  fi

  _seen=0
  _rc=0
  while IFS='|' read -r _name _url _plan_cap _target; do
    [ -n "${_name:-}" ] || continue
    if [ -n "$ONLY" ] && [ "$ONLY" != "$_name" ]; then
      continue
    fi
    _seen=$((_seen + 1))
    if [ "$CONFIRM" -eq 1 ]; then
      _cap=$MAX_BYTES
    else
      _cap=$_plan_cap
    fi
    if ! do_fetch "$_name" "$_url" "$_cap" "$_target"; then
      _rc=1
    fi
    log ""
  done <"$_ep_file"

  rm -f "$_ep_file"
  trap - EXIT INT TERM HUP

  if [ "$_seen" -eq 0 ]; then
    die "--only ${ONLY:-<none>} matched no allowlisted endpoint"
  fi

  if [ "$CONFIRM" -eq 0 ]; then
    log "dry run complete: 0 bytes fetched, 0 files written."
    log "to fetch one bounded sample:"
    log "  sh datasets/scripts/fetch_sample.sh --confirm --max-bytes 65536 --only crossref_work"
  fi

  return "$_rc"
}

main "$@"
