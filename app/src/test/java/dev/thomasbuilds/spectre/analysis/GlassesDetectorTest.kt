package dev.thomasbuilds.spectre.analysis

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class GlassesDetectorTest {
  private val service = UUID.fromString("0000fd5f-0000-1000-8000-00805f9b34fb")
  private val weak = requireNotNull(GlassesDetector.match("", listOf(0x01AB), listOf(service)))
  private val strong = requireNotNull(GlassesDetector.match("", listOf(0x0D53), listOf(service)))

  @Test fun vendorAndServiceIndividuallyDoNotIdentifyGlasses() {
    listOf(0x01AB, 0x058E, 0x0D53).forEach {
      assertNull(GlassesDetector.match("", listOf(it), emptyList()))
    }
    assertNull(GlassesDetector.match("", emptyList(), listOf(service)))
    assertNull(GlassesDetector.match("Meta Quest 3", listOf(0x01AB), listOf(service)))
    assertNull(GlassesDetector.match("Ray-Banjo", emptyList(), emptyList()))
    assertNull(GlassesDetector.match("", listOf(0x0D53), listOf(UUID(0L, 0xFD5F))))
  }

  @Test fun fieldReportedAmbiguousCombinationIsTimelineOnly() {
    assertFalse(weak.alertEligible)
    assertTrue(weak.evidence.contains("0x01AB"))
    assertTrue(weak.evidence.contains("0xFD5F"))
    assertTrue(strong.alertEligible)
  }

  @Test fun advertisedNamesNeedCorroborationForNotifications() {
    assertFalse(GlassesDetector.match("Ray-Ban Meta", emptyList(), emptyList())!!.alertEligible)
    assertTrue(GlassesDetector.match("oakley meta", listOf(0x058E), emptyList())!!.alertEligible)
    assertNull(GlassesDetector.match("My Ray-Ban playlist", listOf(0x058E), emptyList()))
  }

  @Test fun sightingUpdatesAndPromotesOnceWithoutLosingEvidence() {
    val journal = TrafficJournal()
    fun hear(t: Long, match: GlassesMatch?) =
      journal.observe(t, "test", AdvertFields(), null, -60, glasses = match)
    assertNull(hear(1, weak))
    assertNull(hear(2, null))
    assertNotNull(hear(3, strong))
    assertNull(hear(4, strong))
    assertNull(hear(5, weak))
    val event = journal.snapshot().events.single { it.kind == TrafficKind.GLASSES }
    assertEquals(4, event.reports)
    assertEquals(1L, event.time)
    assertEquals(5L, event.lastSeen)
    assertEquals(strong.evidence, event.evidence)
    assertTrue(event.corroborated)
    journal.clear(100)
    assertNull(hear(99, strong))
    assertTrue(journal.snapshot().events.isEmpty())
    assertNotNull(hear(101, strong))
  }

  @Test fun resumedCoverageStartsANewSighting() {
    val journal = TrafficJournal()
    journal.observe(10, "A", AdvertFields(), null, -60, glasses = strong)
    journal.interrupt(1000)
    journal.observe(1200, "A", AdvertFields(), null, -61, glasses = strong)
    assertEquals(2, journal.snapshot().events.count { it.kind == TrafficKind.GLASSES })
  }
}
