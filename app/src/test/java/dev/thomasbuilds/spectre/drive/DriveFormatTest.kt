package dev.thomasbuilds.spectre.drive

import org.junit.Assert.*
import org.junit.Test

class DriveFormatTest {
  private val fix = DriveFix(Point(0.0,0.0),15_000,20f,null)
  @Test fun requireFreshFixAndObservationFromThisTrip() {
    assertTrue(DriveFormat.usable(8000,14000,16000,fix,null))
    assertFalse(DriveFormat.usable(15000,14000,16000,fix,null))
    assertFalse(DriveFormat.usable(8000,9000,16000,fix,null))
    assertFalse(DriveFormat.usable(8000,14000,40000,fix,null))
    assertFalse(DriveFormat.usable(8000,14000,16000,fix.copy(accuracy=51f),null))
    assertFalse(DriveFormat.usable(8000,14000,16000,null,null))
  }
  @Test fun rejectCachedLocationFromBeforeRecording() {
    assertFalse(DriveFormat.usable(15_001, 15_002, 16_000, fix, null))
    assertTrue(DriveFormat.usable(15_000, 15_002, 16_000, fix, null))
  }
  @Test fun sharedFilenamesAreIndependentRandomIds() {
    val first = DriveFormat.newFilename()
    val id = java.util.UUID.fromString(first.removeSuffix(".csv"))
    assertEquals(4, id.version())
    assertEquals("$id.csv", first)
    assertNotEquals(first, DriveFormat.newFilename())
  }
  @Test fun exclusionIncludesUncertaintyAndTimeDifference() {
    val zone = HomeZone(Point(0.0,0.0),300)
    assertFalse(DriveFormat.usable(0,14000,16000,fix,zone))
    assertFalse(DriveFormat.usable(0,14000,16000,fix.copy(point=Point(0.0,0.0033)),zone))
    assertTrue(DriveFormat.usable(0,14000,16000,fix.copy(point=Point(0.0,0.02)),zone))
  }
  @Test fun csvNamesAreFreshAndContainOnlyARandomIdentifier() {
    val names = List(2) { DriveFormat.csvFilename() }
    assertNotEquals(names.first(), names.last())
    for (name in names) {
      val id = java.util.UUID.fromString(name.removeSuffix(".csv"))
      assertEquals(4, id.version())
      assertEquals("$id.csv", name)
    }
  }
  @Test fun quotesAndUtcArePortable() {
    assertEquals("simple,\"a,\"\"b\n\"",DriveFormat.csv(listOf("simple","a,\"b\n")))
    assertEquals("1970-01-01 00:00:00",DriveFormat.timestamp(0))
  }
}
