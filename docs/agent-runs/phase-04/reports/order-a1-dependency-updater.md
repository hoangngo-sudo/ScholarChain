# Order A1 — `dependency-updater`

```text
STATUS: COMPLETE
OWNER: dependency-updater
WORK ORDER: Phase 4 Order A1
FILES MODIFIED: project/Dependencies.scala
```

## Change

Added one Test-scope version value:

```diff
+  /** JUnit 4, Test scope only. A pure-Java helper (no Scala binary suffix) required because
+    * `MiniYARNCluster` calls `GenericTestUtils`, which uses `org.junit.Assert`, and
+    * `hadoop-minicluster` does not bring JUnit transitively. It is never a production dependency.
+    * The value is an exact coordinate: no ranges.
+    */
+  val junit: String = "4.13.2"
```

No other version changed; no dependency coordinate was added here.

## Verification

| Command | Exit | Result |
|---|---|---|
| `bash scripts/build/check.sh` (first run) | 1 | only `scalafmtSbtCheck` failed: the new docstring needed formatting |
| `sbt "scalafmtSbt"` | 0 | reformatted exactly `project/Dependencies.scala` |
| `bash scripts/build/check.sh` (final) | 0 | `PASS (sbt exit 0, recorded_at=2026-10-25T20:57:15.137Z)` |

`validateVersionLedger` passes; JUnit resolution itself is proven in Order A2, which is the
first order that consumes the value.
