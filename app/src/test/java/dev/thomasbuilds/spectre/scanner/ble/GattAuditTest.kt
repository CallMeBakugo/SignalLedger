package dev.thomasbuilds.spectre.scanner.ble

import org.junit.Assert.*
import org.junit.Test

class GattAuditTest {
  private val service = "0000180f-0000-1000-8000-00805f9b34fb"
  private val field = "00002a19-0000-1000-8000-00805f9b34fb"
  private val open = AccessCheck(true,ReadOutcome.SUCCESS,0,listOf(BondPhase.NONE),true)
  private fun characteristic(vararg properties: String, check: AccessCheck? = null) =
    AuditCharacteristic(field,properties.toList(),check)
  private fun capture(vararg chars: AuditCharacteristic) =
    FirmwareCapture("a","Sensor","v1",1,listOf(AuditService(service,chars.toList())))

  @Test fun pairingEvidenceSeparatesExistingNewAndUnobservedBonds() {
    assertTrue(open.interpretation.contains("Review"))
    assertTrue(open.copy(bonds = listOf(BondPhase.BONDED)).interpretation.contains("Already bonded"))
    assertTrue(open.copy(bonds = listOf(BondPhase.NONE,BondPhase.PAIRING,BondPhase.BONDED)).interpretation.contains("transition"))
    assertTrue(open.copy(pairingRequest = true).evidence.contains("system pairing request"))
    assertTrue(open.copy(observedTransitions = false).interpretation.contains("incomplete"))
  }

  @Test fun transportFailuresAreInconclusiveAndAttDenialsArePreserved() {
    for (code in listOf(5,8,15)) assertEquals(ReadOutcome.PROTECTED,ReadOutcome.fromStatus(code))
    assertEquals(ReadOutcome.DENIED,ReadOutcome.fromStatus(2))
    assertEquals(ReadOutcome.ERROR,ReadOutcome.fromStatus(133))
    for (outcome in listOf(ReadOutcome.ERROR,ReadOutcome.TIMEOUT,ReadOutcome.DISCONNECTED,ReadOutcome.REJECTED)) {
      assertTrue(open.copy(outcome = outcome).interpretation.contains("does not establish"))
    }
  }

  @Test fun changesReportAddedRemovedPropertiesAndObservedAccess() {
    val a = capture(characteristic("read",check = open.copy(outcome = ReadOutcome.PROTECTED,status = 5)))
    val b = capture(characteristic("notify","read",check = open))
    val diff = firmwareChanges(a,b)
    assertTrue(diff.any { it.contains("advertised properties read → notify+read") })
    assertTrue(diff.any { it.contains("previously returned a security requirement") })
    assertTrue(firmwareChanges(a,a.copy(services = emptyList())).single().contains("service removed"))
    assertTrue(firmwareChanges(capture(),a).single().contains("characteristic added"))
    assertTrue(firmwareChanges(capture(characteristic("read")),b).any { it.contains("Unchecked") })
  }

  @Test fun repeatedUuidsAndDifferentDeviceLabelsCannotCreateAccessClaims() {
    val a = capture(characteristic("read",check = open),characteristic("notify"))
    val b = capture(characteristic("notify"),characteristic("read",check = open))
    val diff = firmwareChanges(a,b)
    assertTrue(diff.single().contains("prevent matching"))
    assertThrows(IllegalArgumentException::class.java) { firmwareChanges(a,b.copy(device = "Other")) }
    assertTrue(firmwareChanges(capture(characteristic("read","notify")),
      capture(characteristic("notify","read"))).isEmpty())
  }
}
