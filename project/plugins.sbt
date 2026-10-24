// ScholarChain sbt plugins.
//
// sbt evaluates this file before it compiles project/*.scala, so a plugin version
// CANNOT be read from project/Dependencies.scala here (verified: "not found:
// value Dependencies"). The plugin version is therefore repeated below as the
// only compiler-forced duplication in the ledger, and `validateVersionLedger`
// fails `sbt check` when it diverges from Dependencies.sbtScalafmt.
//
// The scalafmt binary version itself is pinned in .scalafmt.conf (build-owned),
// because it is formatter behaviour rather than a build-classpath dependency.

val sbtScalafmtVersion = "2.6.2"

addSbtPlugin("org.scalameta" % "sbt-scalafmt" % sbtScalafmtVersion)
