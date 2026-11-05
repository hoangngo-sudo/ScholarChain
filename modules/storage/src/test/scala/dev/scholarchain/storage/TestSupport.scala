package dev.scholarchain.storage

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** Shared helpers for storage tests.
  *
  * sbt runs a subproject's tests with the **module directory** as the working directory, so a test
  * that needs a repository-relative path must anchor on `build.sbt` by walking upwards rather than
  * trusting `Paths.get(".")`. That anchoring is what stopped a whole Phase 6 suite from silently
  * skipping.
  */
object TestSupport {

  /** The repository root, found by walking up to the directory that contains `build.sbt`. */
  def repoRoot: Option[Path] = {
    var current = Paths.get("").toAbsolutePath
    var found: Option[Path] = None
    while (current != null && found.isEmpty) {
      if (Files.exists(current.resolve("build.sbt"))) found = Some(current)
      else current = current.getParent
    }
    found
  }

  /** Run `f` with a fresh temporary directory, removing it afterwards. */
  def withTempDir[A](f: Path => A): A = {
    val dir = Files.createTempDirectory("scholarchain-storage-test-")
    try f(dir)
    finally deleteRecursively(dir)
  }

  /** Write `content` to `dir/fileName` and return the path. */
  def write(dir: Path, fileName: String, content: String): Path = {
    val target = dir.resolve(fileName)
    Files.write(target, content.getBytes(java.nio.charset.StandardCharsets.UTF_8))
    target
  }

  private def deleteRecursively(dir: Path): Unit = {
    if (Files.exists(dir)) {
      val stream = Files.walk(dir)
      try {
        stream
          .sorted(java.util.Comparator.reverseOrder())
          .forEach { path =>
            Files.deleteIfExists(path)
            ()
          }
      } finally stream.close()
    }
  }
}
