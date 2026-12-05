package dev.thomasbuilds.spectre.scanner.ble

internal enum class BondPhase(val label: String) {
  NONE("unbonded"), PAIRING("pairing"), BONDED("bonded"), UNKNOWN("unknown")
}

internal enum class ReadOutcome(val label: String) {
  SUCCESS("Read succeeded"), PROTECTED("Security requirement reported"), DENIED("Read denied"),
  ERROR("Read failed"), TIMEOUT("Timed out"), DISCONNECTED("Connection lost"), REJECTED("Request did not start");

  companion object {
    fun fromStatus(status: Int): ReadOutcome = when (status) {
      0 -> SUCCESS
      5, 8, 15 -> PROTECTED // ATT insufficient authentication, authorization or encryption.
      2 -> DENIED // ATT read not permitted.
      else -> ERROR
    }
  }
}

internal data class AccessCheck(val expectPairing: Boolean, val outcome: ReadOutcome, val status: Int?,
  val bonds: List<BondPhase>, val observedTransitions: Boolean, val pairingRequest: Boolean = false) {
  val evidence: String get() = buildString {
    append(outcome.label)
    status?.let { append(" (status $it)") }
    append(" · ").append(bonds.joinToString(" → ") { it.label })
    if (pairingRequest) append(" · system pairing request observed")
    if (!observedTransitions) append(" · bond events unavailable")
  }

  val interpretation: String get() = when {
    outcome == ReadOutcome.PROTECTED -> "The peripheral returned a security requirement for this read."
    outcome != ReadOutcome.SUCCESS -> "This result does not establish the pairing requirement."
    BondPhase.PAIRING in bonds || (bonds.firstOrNull() == BondPhase.NONE && BondPhase.BONDED in bonds) ->
      "The read succeeded during or after an observed pairing transition."
    pairingRequest -> "Android requested pairing during this read."
    bonds.firstOrNull() == BondPhase.BONDED -> "Already bonded when the read started. Access before pairing remains unknown."
    observedTransitions && bonds == listOf(BondPhase.NONE) && expectPairing ->
      "Review this result. You expected pairing, and the read succeeded with no observed bond."
    observedTransitions && bonds == listOf(BondPhase.NONE) ->
      "The read succeeded with no observed bond, consistent with your public-read expectation."
    else -> "The read succeeded. Pairing evidence is incomplete."
  }
}

internal data class AuditCharacteristic(val uuid: String, val properties: List<String>, val check: AccessCheck? = null)
internal data class AuditService(val uuid: String, val characteristics: List<AuditCharacteristic>)
internal data class FirmwareCapture(val id: String, val device: String, val firmware: String, val time: Long,
  val services: List<AuditService>)

internal fun firmwareChanges(before: FirmwareCapture, after: FirmwareCapture): List<String> {
  require(before.device == after.device)
  val old = before.services.groupBy { it.uuid }
  val new = after.services.groupBy { it.uuid }
  return buildList {
    for (uuid in (old.keys + new.keys).sorted()) {
      val a = old[uuid].orEmpty()
      val b = new[uuid].orEmpty()
      val service = KnownGattUuids.serviceName(uuid)?.let { "$it (${shortenUuid(uuid)})" } ?: shortenUuid(uuid)
      if (a.isEmpty() || b.isEmpty()) {
        add("$service · service " + if (a.isEmpty()) "added (${b.size})" else "removed (${a.size})")
        continue
      }
      if (a.size != b.size) add("$service · service instances ${a.size} → ${b.size}")
      if (a.size > 1 || b.size > 1) {
        fun shapes(group: List<AuditService>) = group.map { svc ->
          svc.characteristics.map { it.uuid + "/" + it.properties.sorted().joinToString(",") }.sorted().joinToString("|")
        }.sorted()
        if (shapes(a) != shapes(b)) add("$service · layout of repeated service instances changed")
      }
      val oldChars = a.flatMap { it.characteristics }.groupBy { it.uuid }
      val newChars = b.flatMap { it.characteristics }.groupBy { it.uuid }
      for (key in (oldChars.keys + newChars.keys).sorted()) {
        val left = oldChars[key].orEmpty()
        val right = newChars[key].orEmpty()
        val label = "$service / ${KnownGattUuids.characteristicName(key) ?: shortenUuid(key)}"
        if (left.isEmpty() || right.isEmpty()) {
          add("$label · characteristic " + if (left.isEmpty()) "added (${right.size})" else "removed (${left.size})")
          continue
        }
        fun signatures(chars: List<AuditCharacteristic>) =
          chars.map { it.properties.sorted().joinToString("+").ifEmpty { "none" } }.sorted()
        val previous = signatures(left)
        val current = signatures(right)
        if (previous != current) add("$label · advertised properties ${previous.joinToString()} → ${current.joinToString()}")
        if (left.size != 1 || right.size != 1 || a.size != 1 || b.size != 1) {
          if ((left + right).any { it.check != null }) add("$label · repeated UUIDs prevent matching individual access checks")
          continue
        }
        val first = left.single().check
        val last = right.single().check
        if (first == last) continue
        fun result(check: AccessCheck?) = check?.let {
          (if (it.expectPairing) "Pairing expected" else "Public read expected") + " · " + it.evidence
        } ?: "Unchecked"
        val headline = if (first?.outcome == ReadOutcome.PROTECTED && last?.outcome == ReadOutcome.SUCCESS &&
          last.observedTransitions && !last.pairingRequest && last.bonds == listOf(BondPhase.NONE))
          " · previously returned a security requirement → read succeeded with no observed bond" else ""
        add("$label$headline\n${result(first)}\n→ ${result(last)}")
      }
    }
  }
}
