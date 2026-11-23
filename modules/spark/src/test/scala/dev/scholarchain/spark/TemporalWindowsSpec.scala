package dev.scholarchain.spark

import dev.scholarchain.spark.cli.SparkAnalyticsMain
import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.temporal.TemporalWindows

/** The `--temporal-windows` job argument: periods come from arguments, never from code (SPARK-09).
  * Every expected window list below is written out by hand.
  */
class TemporalWindowsSpec extends munit.FunSuite {

  private val run = GraphWindow(2000, 2009)

  private def resolved(spec: String, window: GraphWindow = run): Vector[GraphWindow] =
    TemporalWindows.resolve(spec, window) match {
      case Right(windows) => windows
      case Left(problem) => fail("expected windows for '" + spec + "', got: " + problem)
    }

  test("halves is the default and splits at start + (end - start) / 2") {
    val expected = Vector(GraphWindow(2000, 2004), GraphWindow(2005, 2009))
    assertEquals(resolved("halves"), expected)
    assertEquals(resolved(""), expected)
    assertEquals(resolved(TemporalWindows.Default), expected)
  }

  test("yearly gives one window per year of the run window") {
    assertEquals(
      resolved("yearly", GraphWindow(2001, 2003)),
      Vector(
        GraphWindow(2001, 2001),
        GraphWindow(2002, 2002),
        GraphWindow(2003, 2003)
      )
    )
  }

  test("every:N gives consecutive N-year windows, the last one clipped to the end year") {
    assertEquals(
      resolved("every:4"),
      Vector(
        GraphWindow(2000, 2003),
        GraphWindow(2004, 2007),
        GraphWindow(2008, 2009)
      )
    )
    assertEquals(resolved("every:10"), Vector(GraphWindow(2000, 2009)))
  }

  test("an explicit list is used exactly as given") {
    assertEquals(
      resolved("2000-2001, 2005-2009"),
      Vector(GraphWindow(2000, 2001), GraphWindow(2005, 2009))
    )
  }

  test("unusable specs are refused with a reason, never replaced by a default") {
    val bad = Vector(
      "every:0",
      "every:x",
      "decades",
      "2000-2005,2004-2009", // overlap
      "2005-2009,2000-2004", // not ascending
      "1999-2003", // outside the run window
      "2003-2001" // reversed
    )
    bad.foreach { spec =>
      assert(TemporalWindows.resolve(spec, run).isLeft, "'" + spec + "' must be refused")
    }
    assert(TemporalWindows.resolve("yearly", GraphWindow(1700, 2026)).isLeft, "too many windows")
  }

  private val base = Array(
    "--export",
    "/in/export",
    "--decisions",
    "/in/decisions",
    "--out",
    "/out",
    "--run-id",
    "r1",
    "--start-year",
    "2000",
    "--end-year",
    "2009"
  )

  test("the CLI reads --temporal-windows and --per-window-analytics, with safe defaults") {
    val defaults = SparkAnalyticsMain.parse(base)
    assertEquals(defaults.temporalWindowSpec, TemporalWindows.Default)
    assertEquals(defaults.perWindowAnalytics, false)

    val given = SparkAnalyticsMain.parse(
      base ++ Array("--temporal-windows", "every:5", "--per-window-analytics", "true")
    )
    assertEquals(
      given.temporalWindows,
      Right(Vector(GraphWindow(2000, 2004), GraphWindow(2005, 2009)))
    )
    assertEquals(given.perWindowAnalytics, true)
  }

  test("the CLI refuses a bad window spec before any Spark work") {
    intercept[RuntimeException](
      SparkAnalyticsMain.parse(base ++ Array("--temporal-windows", "every:0"))
    )
    intercept[RuntimeException](
      SparkAnalyticsMain.parse(base ++ Array("--per-window-analytics", "yes"))
    )
  }

  test("each per-window rerun gets its own window, output root and run id") {
    val args = SparkAnalyticsMain.parse(base ++ Array("--per-window-analytics", "true"))
    val perWindow = SparkAnalyticsMain.windowArgs(args, GraphWindow(2005, 2009))
    assertEquals(perWindow.window, GraphWindow(2005, 2009))
    assertEquals(perWindow.outputRoot, "/out/windows/w2005-2009")
    assertEquals(perWindow.runId, "r1-w2005-2009")
    assertEquals(perWindow.perWindowAnalytics, false, "a window rerun never recurses")
    assertEquals(perWindow.exportDirectory, args.exportDirectory)
  }
}
