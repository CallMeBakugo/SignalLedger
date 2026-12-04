package dev.thomasbuilds.spectre.analysis

import org.junit.Assert.*
import org.junit.Test

class CompanionPatternsTest {
  private val a = "fixture-A"
  private val base = 10 * MINUTE
  private fun fix(minutes: Int, site: Int, error: Float = 10f, age: Long = 0) =
    WatchFix(0.0, site * 0.003, error, base + minutes * MINUTE - age)

  @Test fun stationaryPresenceNeedsRealElapsedTimeAndEvidence() {
    val d = CompanionPatterns()
    repeat(600) { assertTrue(d.observe(a, base + it, null).isEmpty()) }
    val alerts = (1..65).flatMap { d.observe(a, base + it * MINUTE, fix(it, 0)) }
    assertEquals(listOf(WatchKind.NEAR), alerts.map { it.kind })
  }

  @Test fun movingAcrossThreePlacesTriggersTravelOnlyOnce() {
    val d = CompanionPatterns()
    val findings = (0..60).flatMap { d.observe(a, base + it * MINUTE, fix(it, it / 8)) }
    assertEquals(listOf(WatchKind.TRAVEL), findings.map { it.kind })
    assertEquals(listOf(0, 8, 16).map { base + it * MINUTE }, findings.single().checkpoints.map { it.second })
  }

  @Test fun lowAccuracyStaleFixesAndNearbySitesCannotProveTravel() {
    for (mode in 0..2) {
      val d = CompanionPatterns()
      val findings = (0..35).flatMap {
        val f = when(mode) {
          0 -> fix(it, it / 6, error = 80f)
          1 -> fix(it, it / 6, age = 3 * MINUTE)
          else -> fix(it, 0).copy(lon = it % 3 * .0004)
        }
        d.observe(a, base + it * MINUTE, f)
      }
      assertTrue(findings.isEmpty())
    }
  }

  @Test fun threeSeparateEncountersWithinOneDay() {
    val d = CompanionPatterns()
    val alerts = listOf(0, 1, 35, 36, 75, 76).flatMap { d.observe(a, base + it * MINUTE, null) }
    assertEquals(listOf(WatchKind.RETURN), alerts.map { it.kind })
    assertEquals(listOf(0, 35, 75).map { base + it * MINUTE }, alerts.single().checkpoints.map { it.second })
  }

  @Test fun missedSamplesDoNotJoinSeparateVisitsOrAddresses() {
    val d = CompanionPatterns()
    val findings = (0..29).flatMap { d.observe(a, base + it * MINUTE, null) } +
      (40..69).flatMap { d.observe(a, base + it * MINUTE, null) } +
      (0..35).flatMap { d.observe("other", base + it * MINUTE, null) }
    assertTrue(findings.isEmpty())
    d.clear()
    assertTrue(d.observe(a, base + 80 * MINUTE, null).isEmpty())
  }

  @Test fun androidPlaceholdersCannotProduceDevicePatterns() {
    for (address in listOf("00:00:00:00:00:00", "02:00:00:00:00:00", "FF:FF:FF:FF:FF:FF")) {
      val d = CompanionPatterns()
      assertTrue((0..80).flatMap { d.observe(address, base + it * MINUTE, fix(it, it / 8)) }.isEmpty())
    }
  }

  @Test fun laterStationaryEncounterIsIndependentOfPreviousTravel() {
    val d = CompanionPatterns()
    (0..20).forEach { d.observe(a, base + it * MINUTE, fix(it, it / 6)) }
    val next = (100..146).flatMap { d.observe(a, base + it * MINUTE, null) }
    assertEquals(listOf(WatchKind.NEAR), next.map { it.kind })
  }

  @Test fun expiredAndMomentaryEncountersCannotTriggerReturns() {
    for (times in listOf(listOf(0,1,40,41,1500,1501), listOf(0,40,80,81))) {
      val d = CompanionPatterns()
      assertTrue(times.flatMap { d.observe(a, base + it * MINUTE, null) }.isEmpty())
    }
  }
}
