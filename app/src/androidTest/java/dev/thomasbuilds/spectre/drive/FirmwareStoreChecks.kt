package dev.thomasbuilds.spectre.drive

import android.content.Context
import dev.thomasbuilds.spectre.scanner.ble.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

internal fun verifyFirmwareStore(context: Context) = runBlocking {
  val store = FirmwareStore(context)
  val check = AccessCheck(true,ReadOutcome.SUCCESS,0,listOf(BondPhase.NONE,BondPhase.PAIRING,BondPhase.BONDED),true,true)
  val services = listOf(AuditService("fixture-service",listOf(
    AuditCharacteristic("fixture-field",listOf("read"),check),
    AuditCharacteristic("fixture-field",listOf("read"),check.copy(outcome = ReadOutcome.TIMEOUT,status = null)))))
  val first = store.save("Ledger fixture","1",services)
  try {
    val restored = FirmwareStore(context).captures.first().single { it.id == first }
    check(restored.services == services)
    val second = store.save("Ledger fixture","2",services + AuditService("new-service",emptyList()))
    try {
      val newer = store.captures.first().single { it.id == second }
      check(firmwareChanges(restored,newer).any { it.contains("new-service · service added") })
    } finally { store.delete(second) }
  } finally { store.delete(first) }
  check(store.captures.first().none { it.id == first })
}
