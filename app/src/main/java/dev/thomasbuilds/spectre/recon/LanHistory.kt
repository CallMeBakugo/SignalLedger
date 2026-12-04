package dev.thomasbuilds.spectre.recon

import java.security.MessageDigest
import java.util.Locale

internal data class ObservedHost(val ip: String, val name: String, val ports: Set<Int>) {
  // A label identifies an observed address/name pair. DHCP can reassign either one.
  val labelKey get() = "$ip/${name.lowercase(Locale.ROOT)}"
}

internal data class LanSnapshot(val time: Long, val hosts: List<ObservedHost>)
internal data class LanHistory(
  val latest: LanSnapshot? = null,
  val previous: LanSnapshot? = null,
  val familiar: Map<String, String> = emptyMap(),
  val pinned: LanSnapshot? = null, val baselineName: String = ""
) {
  fun record(scan: LanSnapshot) = copy(latest = scan, previous = latest)
  fun pin(name: String, expectedTime: Long): LanHistory =
    if (name.isBlank()) copy(pinned = null, baselineName = "")
    else if (latest?.time == expectedTime) copy(pinned = latest, baselineName = name.trim().take(64))
    else this

  fun changes(reference: LanSnapshot? = pinned ?: previous): List<String> {
    val before = reference?.hosts?.associateBy { it.ip } ?: return emptyList()
    val after = latest?.hosts?.associateBy { it.ip } ?: return emptyList()
    return buildList {
      for (ip in (before.keys + after.keys).sortedBy(ReconMerge::ipToLong)) {
        val old = before[ip]
        val new = after[ip]
        val host = new ?: old ?: continue
        val label = familiar[host.labelKey]?.let { "$it ($ip)" } ?: ip
        when {
          old == null -> add("$label appeared in this scan")
          new == null -> add("$label was not observed this time")
          else -> {
            if (old.name != new.name) add("$ip hostname: ${old.name.ifBlank { "unknown" }} → ${new.name.ifBlank { "unknown" }}")
            val opened = (new.ports - old.ports).sorted()
            val missing = (old.ports - new.ports).sorted()
            if (opened.isNotEmpty()) add("$label newly reachable on TCP ${opened.joinToString()}")
            if (missing.isNotEmpty()) add("$label no longer reported TCP ${missing.joinToString()}")
          }
        }
      }
    }
  }
}

internal fun wifiHistoryKey(bssid: String?, ip: String, prefix: Int, gateway: String?): String? {
  val ap = bssid?.lowercase(Locale.ROOT) ?: return null
  if (ap in setOf("02:00:00:00:00:00", "00:00:00:00:00:00") ||
    !ap.matches(Regex("(?:[0-9a-f]{2}:){5}[0-9a-f]{2}")) || prefix !in 1..32) return null
  val network = ReconMerge.ipToLong(ip) ushr (32 - prefix)
  val bytes = "$ap/$network/$prefix/${gateway.orEmpty()}".toByteArray()
  return MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
}
