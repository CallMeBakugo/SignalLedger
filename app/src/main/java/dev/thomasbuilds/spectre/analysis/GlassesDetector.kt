package dev.thomasbuilds.spectre.analysis

import java.util.UUID

data class GlassesMatch(val evidence: String, val alertEligible: Boolean)

/** Each decision uses fields from one scan record, never a cached device name or another address. */
object GlassesDetector {
  private val metaService = UUID.fromString("0000fd5f-0000-1000-8000-00805f9b34fb")
  private val eyewearName = Regex("""^(?:ray[- ]?ban|oakley[ -]+meta)\b""", RegexOption.IGNORE_CASE)
  private val headsetName = Regex("""\b(?:quest|oculus)\b""", RegexOption.IGNORE_CASE)

  fun match(name: String, companies: List<Int>, services: Collection<UUID>): GlassesMatch? {
    if (headsetName.containsMatchIn(name)) return null
    val named = eyewearName.containsMatchIn(name.trim())
    val luxottica = 0x0D53 in companies
    val meta = 0x01AB in companies
    val hasService = metaService in services
    if (!named && !(hasService && (luxottica || meta))) return null

    val fields = buildList {
      if (named) add("Advertised name “${name.take(80)}”")
      if (luxottica) add("Luxottica manufacturer 0x0D53")
      if (meta) add("Meta manufacturer 0x01AB")
      if (0x058E in companies) add("Meta Technologies manufacturer 0x058E")
      if (hasService) add("service 0xFD5F")
    }
    val corroborated = luxottica && hasService ||
      named && (luxottica || meta || 0x058E in companies || hasService)
    val reason = when {
      corroborated -> "Multiple eyewear clues in one report."
      named -> "Product name only."
      else -> "This combination has been observed on Ray-Ban Meta glasses and may also occur on other Meta devices."
    }
    return GlassesMatch(fields.joinToString(" · ") + ". " + reason, corroborated)
  }
}
