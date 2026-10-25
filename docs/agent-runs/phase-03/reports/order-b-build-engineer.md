# Order B — `build-engineer`

```text
STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: Phase 3 Order B
FILES CREATED: none
FILES MODIFIED: build.sbt (only content change; the approved wrapper also re-stamped the two
                 gitignored test markers, which is sanctioned)
```

## Change

```diff
@@ -314,7 +314,15 @@ lazy val core = project
     // Single JSON library repo-wide.
-    libraryDependencies += "com.lihaoyi" %% "upickle" % Dependencies.upickle
+    libraryDependencies += "com.lihaoyi" %% "upickle" % Dependencies.upickle,
+    // Single HOCON parser repo-wide, and `core` is its only owner: `core` owns
+    // the configuration contracts, so the parser lives here and in no other
+    // module. `com.typesafe:config` is a pure-Java artifact whose name carries
+    // no Scala binary suffix, so this one coordinate resolves unchanged on both
+    // the 3.3.9 and 2.12.21 lines -- hence `%`, not `%%`. Dependent modules
+    // consume the configuration types and loader `core` exposes instead of
+    // declaring the parser themselves.
+    libraryDependencies += "com.typesafe" % "config" % Dependencies.typesafeConfig
   )
```

## Verification reported

| Command | Exit |
|---|---|
| `bash scripts/build/check.sh` | 0 |
| `sbt "++2.12.21" "core/update" "core/Compile/compile" "show core/Compile/externalDependencyClasspath"` | 0 |
| `sbt "++3.3.9" "core/update" "core/Compile/compile" "show core/Compile/externalDependencyClasspath"` | 0 |
| `sbt "show Compile/libraryDependencies"` | 0 |
| `bash scripts/build/check.sh` (final) | 0 |

Resolved coordinate on **both** lines:
`com/typesafe/config/1.4.9/config-1.4.9.jar` — no Scala suffix, alongside
`upickle_2.12-4.4.3.jar` and `upickle_3-4.4.3.jar` respectively. Only
`core / Compile / libraryDependencies` declares it; `hadoop`, `entityResolution`,
`storage`, `rag`, `services`, `tests`, `root` do not. `BuildPolicyContractSpec`
includes "build.sbt declares no floating dependency version", which still passes.

## Risks reported

- Because `core` is a `dependsOn` provider, the parser appears transitively on
  dependents' classpaths. That is unavoidable with `dependsOn` and is not a
  second declaration; the policy enforced is "declared in `core` only".
- Compile scope in `core`; any future requirement for a non-transitive
  dependency is a separate build change.
