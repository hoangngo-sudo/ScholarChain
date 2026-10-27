# Order C — `test-engineer`

```text
STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: Phase 4 Order C
FILES CREATED: tests/src/test/scala/dev/scholarchain/tests/hadoop/*.scala
```

## Delivered

Six adversarial suites (53 tests) against the hadoop public pure API:

| Suite | Tests | Coverage |
|---|---|---|
| `AdversarialXmlSpec` | 14 | truncated, unclosed, mismatched, duplicate attributes, billion-laughs DOCTYPE, external DTD, CDATA containing a close tag, 20,000-character attribute, CRLF, UTF-8 BOM, ISO-8859-1, random binary bytes |
| `AdversarialUnicodeSpec` | 12 | NFC/NFD, combining diacritics, CJK, emoji, ZWJ/ZWNJ, RTL, case folding, punctuation-only names, Turkish-locale independence, non-ASCII identifiers |
| `AdversarialMissingFieldSpec` | 9 | no author, title, year or key; blank fields; malformed years; empty venue and missing `ee` accepted; mixed document keeps valid records |
| `AdversarialDuplicateIdSpec` | 5 | duplicate DBLP keys both surface; one DOI in three spellings; two works with the same DOI share a work id; one ORCID with two names keeps one researcher id; duplicate mention ids keep the self-pair and consolidate |
| `AdversarialCommonNameSpec` | 6 | 5,000 identical names, cap 100: 60 buckets, largest 97, deterministic, every member assigned once |
| `AdversarialGiantTeamSpec` | 7 | 1/2/3/5/100/500 authors → 0/1/3/10/4,950/124,750 pairs, canonical and order-invariant; seeded synthetic corpus has 6 articles and a 150-author team |

## Findings reported to the owner

- `DBLP_UNDECLARED_ENTITY` was declared but unreachable; repaired by `hadoop-engineer` (now
  classified for entity failures with no DTD event).
- `DBLP_DUPLICATE_KEY` was claimed to be job-layer-reachable; the code now documents it as
  reserved for a later dedup stage, and this suite's comments were corrected to match.

## Verification

- `sbt "tests/scalafmtAll" "tests/Test/scalafmt"` → exit 0.
- `bash scripts/build/check.sh` → exit 0; `tests/Test` 53 passed, 0 failed.
- Full gate at the end of Phase 4: 539 tests across six projects, 0 failed.
- A concurrent `check.sh` consumed the Scala 2.12 evidence file once; the failure
  (`markTestRun: no Scala 2.12 suite evidence`) is retained as honest negative evidence and the
  clean rerun passed.
