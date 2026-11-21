#!/usr/bin/env python3
"""Cut a deterministic prefix slice of publication records from a DBLP XML dump.

Phase 12 real-data slices (supervisor ruling 1: roughly 10.5k and 50k DBLP works).

Selection rule (deterministic, no randomness):
  stream dblp.xml.gz in file order and keep the first N records whose element is
  `article` or `inproceedings`. Every other record type (www/person pages,
  proceedings, book, incollection, phdthesis, mastersthesis, data) is skipped.
  A prefix is NOT a random sample; the selection bias is declared in the manifest.

Transformation, declared because it changes bytes:
  1. The dump is ISO-8859-1 with named character entities defined in dblp.dtd
     (for example `&ouml;`). The ScholarChain DBLP parser deliberately disables
     DTD processing (hadoop/xml/SecureXml.scala) and rejects undeclared
     entities, so every record containing one would be rejected. Each entity
     declared in dblp.dtd as `<!ENTITY name "&#NNN;">` is therefore rewritten to
     its numeric character reference, which needs no DTD. The five XML
     predefined entities (amp, lt, gt, quot, apos) are left untouched.
  2. The output is written as UTF-8 and declares `encoding="UTF-8"`.
  No record is otherwise edited, reordered, or filtered on content.

Usage:
  slice_dblp_dump.py --dump dblp.xml.gz --dtd dblp.dtd --count 10500 --out slice.xml

Prints one greppable SLICE line with counts and the output sha256.
"""

import argparse
import gzip
import hashlib
import re
import sys

KEEP = ("article", "inproceedings")
PREDEFINED = {"amp", "lt", "gt", "quot", "apos"}
ENTITY_DECL = re.compile(r'<!ENTITY\s+([A-Za-z][A-Za-z0-9]*)\s+"(&#[0-9]+;)"\s*>')
ENTITY_REF = re.compile(r"&([A-Za-z][A-Za-z0-9]*);")
START = re.compile(r"<(article|inproceedings|proceedings|book|incollection|phdthesis|mastersthesis|www|data)[\s>]")


def load_entities(dtd_path):
    with open(dtd_path, "r", encoding="ISO-8859-1") as handle:
        table = dict(ENTITY_DECL.findall(handle.read()))
    if not table:
        sys.exit("ERROR: no character entities found in %s" % dtd_path)
    return table


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--dump", required=True)
    parser.add_argument("--dtd", required=True)
    parser.add_argument("--count", required=True, type=int)
    parser.add_argument("--out", required=True)
    args = parser.parse_args()
    if args.count <= 0:
        sys.exit("ERROR: --count must be positive")

    entities = load_entities(args.dtd)
    unknown = {}

    def replace(match):
        name = match.group(1)
        if name in PREDEFINED:
            return match.group(0)
        value = entities.get(name)
        if value is None:
            unknown[name] = unknown.get(name, 0) + 1
            return match.group(0)
        return value

    kept = 0
    skipped = {}
    replaced_refs = 0
    digest = hashlib.sha256()
    chunk_chars = 1 << 20

    # Records are top-level children of <dblp> and never nest, but the dump
    # often puts one record's end tag and the next record's start tag on the
    # same line, so records are found by tag position, not by line.
    with gzip.open(args.dump, "rt", encoding="ISO-8859-1", newline="") as source, open(
        args.out, "w", encoding="UTF-8", newline="\n"
    ) as sink:

        def emit(text):
            sink.write(text)
            digest.update(text.encode("UTF-8"))

        emit('<?xml version="1.0" encoding="UTF-8"?>\n<dblp>\n')
        pending = ""
        pos = 0
        exhausted = False
        while kept < args.count:
            match = START.search(pending, pos)
            close = match and pending.find("</%s>" % match.group(1), match.end())
            if not match or close == -1:
                if exhausted:
                    break
                more = source.read(chunk_chars)
                if not more:
                    exhausted = True
                pending = pending[pos:] + more
                pos = 0
                continue
            tag = match.group(1)
            stop = close + len("</%s>" % tag)
            record = pending[match.start():stop]
            pos = stop
            if tag in KEEP:
                replaced_refs += sum(
                    1 for m in ENTITY_REF.finditer(record) if m.group(1) not in PREDEFINED
                )
                emit(ENTITY_REF.sub(replace, record) + "\n")
                kept += 1
            else:
                skipped[tag] = skipped.get(tag, 0) + 1
        emit("</dblp>\n")

    if kept < args.count:
        sys.exit("ERROR: dump ended after %d kept records, fewer than --count %d" % (kept, args.count))
    if unknown:
        sys.exit("ERROR: undeclared entities left unresolved: %s" % sorted(unknown.items())[:20])

    print(
        "SLICE out=%s kept=%d types=%s skipped=%s entity_refs_rewritten=%d dtd_entities=%d sha256=%s"
        % (
            args.out,
            kept,
            "+".join(KEEP),
            ",".join("%s:%d" % kv for kv in sorted(skipped.items())),
            replaced_refs,
            len(entities),
            digest.hexdigest(),
        )
    )


if __name__ == "__main__":
    main()
