# Order A2 — `build-engineer`

```text
STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: Phase 4 Order A2
FILES MODIFIED: build.sbt (hadoop project only)
```

## Change

Added Test-scope Hadoop runtime, mini-cluster, HDFS and JUnit coordinates to the `hadoop`
project, all reading ledger values, and appended four JDK 17 `--add-opens` options to the
hadoop `Test / javaOptions` (the inherited `-Dscholarchain.scala.version` option is preserved):

```diff
+    libraryDependencies ++= Seq(
+      "org.apache.hadoop" % "hadoop-minicluster" % Dependencies.hadoop % Test,
+      "org.apache.hadoop" % "hadoop-mapreduce-client-jobclient" % Dependencies.hadoop % Test,
+      "org.apache.hadoop" % "hadoop-hdfs" % Dependencies.hadoop % Test,
+      "junit" % "junit" % Dependencies.junit % Test
+    ),
+    Test / javaOptions ++= Seq(
+      "--add-opens=java.base/java.lang=ALL-UNNAMED",
+      "--add-opens=java.base/java.util=ALL-UNNAMED",
+      "--add-opens=java.base/java.nio=ALL-UNNAMED",
+      "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED"
+    )
```

`hadoop-common` and `hadoop-mapreduce-client-core` remain `Provided`; sbt places them on the
Test classpath, so no duplicate Test coordinate was needed. No other project changed.

## Verification

| Command | Exit | Result |
|---|---|---|
| `sbt "hadoop/update" "show hadoop/Test/dependencyClasspath"` | 0 | all four Test artifacts plus the two Provided artifacts resolved |
| `sbt "show hadoop/Test/javaOptions"` | 0 | inherited option plus the four new opens |
| `bash scripts/build/check.sh` | 0 | `PASS (sbt exit 0, recorded_at=2026-10-25T21:00:09.402Z)` |

The JVM opens and JUnit presence were later proven necessary by the mini-cluster probe and by
`MiniClusterIntegrationSpec` (Order B3).
