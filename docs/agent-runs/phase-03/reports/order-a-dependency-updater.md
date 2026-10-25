# Order A — `dependency-updater`

Returned by the specialist; assembled verbatim where stated.

```text
STATUS: COMPLETE
OWNER: dependency-updater
WORK ORDER: Phase 3 Order A
FILES CREATED: none
FILES MODIFIED: project/Dependencies.scala
```

## Change

```diff
@@ -35,6 +35,12 @@ object Dependencies {
   /** uPickle, Compile scope. The single JSON library repo-wide. */
   val upickle: String = "4.4.3"
 
+  /** Typesafe Config, `com.typesafe:config`. The pure-Java HOCON parser consumed by `core`; its
+    * artifact name carries no Scala binary suffix, so one value serves both the Scala 3.3.9 and
+    * Scala 2.12.21 lines. The value is an exact coordinate: no ranges.
+    */
+  val typesafeConfig: String = "1.4.9"
+
   /** Hadoop, Provided, for hadoop-common and hadoop-mapreduce-client-core. */
   val hadoop: String = "3.4.2"
```

## Verification reported

- `bash scripts/build/check.sh` → exit 0 on three consecutive runs.
- `validateModuleGraph`, `validateVersionLedger`, `validateContractConfiguration`,
  all scalafmt checks → `[success]`.
- `project/Dependencies.scala` recompiled as part of the build definition.
- `com.typesafe:config:1.4.9` present in the local coursier cache.
- No other version value changed; `build.sbt` untouched by this order.

## Risks reported

- The ledger does not reject an unused value (`validateVersionLedger` only
  reconciles the `sbt-scalafmt` plugin pin), so `typesafeConfig` would be inert
  if Order B were never executed. Order B was executed.

## Scope note

The specialist's standing procedure asks for a record under `docs/dependencies/**`.
The order restricted it to one file, so the report was returned in-session
instead. This is an orchestrator routing decision; no `docs/dependencies/**`
record was written in Phase 3.
