package dev.thomasbuilds.spectre.analysis

import dev.thomasbuilds.spectre.scanner.ble.LedgerBeacon
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class TrafficJournalTest {
  @Test fun sessionSummariesSurviveScanGapsUntilExplicitlyCleared() {
    val journal = TrafficJournal()
    repeat(5) { i -> journal.observe(1000L+i,"fixture-$i",AdvertFields(),"shared",-60,
      companyIds = listOf(76), serviceIds = listOf("0x180F")) }
    journal.interrupt(5000)
    journal.observe(5100,"other",AdvertFields(),null,-60, companyIds = listOf(76,123))
    assertEquals(RadioSummary(setOf(76,123),setOf("0x180F"),1,6),journal.snapshot().summary)
    journal.clear(5200)
    assertEquals(RadioSummary(),journal.snapshot().summary)
  }

  private val journal = TrafficJournal()
  private fun hear(t: Long, address: String = "A", label: String = "Tag", key: String = "data", dbm: Int = -60) {
    journal.observe(t, address, AdvertFields(label), key, dbm)
  }
  private fun events(kind: TrafficKind) = journal.snapshot().events.filter { it.kind == kind }

  @Test fun quietNeedsOtherTrafficAndReturnIsRecordedOnce() {
    hear(0); hear(15_000, "B"); hear(30_001, "B")
    assertEquals("A", events(TrafficKind.QUIET).single().address)
    hear(34_000); hear(35_000)
    assertEquals(1, events(TrafficKind.RETURN).size)
    assertEquals(1, events(TrafficKind.QUIET).size)
  }

  @Test fun silenceAndPermissionInterruptionsStartNewBaselines() {
    hear(100); hear(90_000, "B")
    assertTrue(events(TrafficKind.QUIET).isEmpty())
    journal.interrupt(95_000); hear(94_000, "late"); hear(100_000, "B")
    assertEquals(3, events(TrafficKind.FIRST).size)
    assertTrue(events(TrafficKind.RETURN).isEmpty())
  }

  @Test fun transientProfileAndOutOfOrderReadingsAreIgnored() {
    hear(0); hear(100, label = "Other"); hear(200); hear(300, label = "Other")
    assertTrue(events(TrafficKind.PROFILE).isEmpty())
    hear(600, label = "Other"); hear(580, label = "Old")
    assertEquals("Name Tag → Other", events(TrafficKind.PROFILE).single().evidence)
  }

  @Test fun signalShiftNeedsThreeDistinctSustainedSamples() {
    for (s in 0..2) hear(s * 1000L)
    hear(3100, dbm = -38); hear(3200, dbm = -38); hear(4000)
    assertTrue(events(TrafficKind.SIGNAL).isEmpty())
    for (s in 5..8) hear(s * 1000L, dbm = -45)
    assertEquals(1, events(TrafficKind.SIGNAL).size)
  }

  @Test fun exactPayloadBurstCountsDistinctAddressesAndHasCooldown() {
    repeat(90) { hear(it * 10L) }
    repeat(4) { hear(1000L + it, "B$it", key = "other") }
    assertTrue(events(TrafficKind.BURST).isEmpty())
    repeat(6) { hear(2000L + it, "C$it") }
    val e = events(TrafficKind.BURST).single()
    assertTrue(e.evidence.contains("5 addresses"))
    assertTrue(e.evidence.contains("Matching examples"))
  }

  @Test fun expiredMatchesDoNotTriggerAndWindowsAreBounded() {
    repeat(4) { hear(it * 1000L, "A$it") }; hear(15_000L, "B")
    assertTrue(events(TrafficKind.BURST).isEmpty())
    repeat(300) { hear(20_000L + it, "address$it", key = "data$it") }
    assertEquals(256, journal.snapshot().traces.size)
    assertEquals(240, journal.snapshot().events.size)
    repeat(90) { hear(25_000L + it * 1000, "C") }
    assertEquals(60, journal.snapshot().traces.getValue("C").size)
  }

  @Test fun clearingRejectsPendingReportsAndErasesSignalTraces() {
    hear(100); journal.clear(200); hear(180)
    assertEquals(TrafficSnapshot(), journal.snapshot())
    hear(220); assertEquals(1, events(TrafficKind.FIRST).size)
  }

  @Test fun testReceiverRecognizesOnlyTheDedicatedIBeaconUuid() {
    val uuid = LedgerBeacon.uuid
    val packet = ByteBuffer.allocate(23).put(2).put(21).putLong(uuid.mostSignificantBits)
      .putLong(uuid.leastSignificantBits).array()
    assertTrue(LedgerBeacon.matches(packet))
    packet[5] = packet[5].inc()
    assertFalse(LedgerBeacon.matches(packet))
    assertFalse(LedgerBeacon.matches(ByteArray(3)))
    journal.observe(100, "Test", AdvertFields(), "marker", -65, true)
    assertEquals(100, journal.snapshot().lastTestBeacon)
    journal.clear(200)
    assertEquals(-1, journal.snapshot().lastTestBeacon)
  }
}
