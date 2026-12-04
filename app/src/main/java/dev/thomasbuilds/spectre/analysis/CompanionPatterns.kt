package dev.thomasbuilds.spectre.analysis

import kotlin.math.*

internal const val MINUTE = 60_000L
internal const val DAY = 24 * 60 * MINUTE

internal data class WatchFix(val lat: Double, val lon: Double, val accuracy: Float, val time: Long) {
  fun distance(other: WatchFix): Double {
    val dy = Math.toRadians(other.lat - lat)
    val dx = Math.toRadians(other.lon - lon)
    val a = sin(dy / 2).pow(2) + cos(Math.toRadians(lat)) * cos(Math.toRadians(other.lat)) * sin(dx / 2).pow(2)
    return 12_742_000 * asin(sqrt(a.coerceIn(0.0, 1.0)))
  }
}

internal enum class WatchKind(val title: String) {
  GLASSES("Possible smart glasses"), NEAR("Device stayed nearby"),
  RETURN("Device returned repeatedly"), TRAVEL("Device seen travelling with you")
}

internal data class WatchFinding(val kind: WatchKind, val evidence: String, val checkpoints: List<Pair<String, Long>> = emptyList())

/** One address per track. Never join rotating addresses by name, signal or manufacturer. */
internal class CompanionPatterns {
  private class Track {
    var last = -1L
    var start = 0L
    var lastSample = -1L
    var samples = 0
    var episode = 0L
    val encounters = ArrayDeque<Long>()
    val places = mutableListOf<WatchFix>()
    val reported = mutableMapOf<WatchKind, Long>()
  }

  private val placeholders = setOf("00:00:00:00:00:00", "02:00:00:00:00:00", "FF:FF:FF:FF:FF:FF")
  private val tracks = LinkedHashMap<String, Track>(32, .75f, true)

  fun clear() = tracks.clear()

  fun expire(now: Long) { tracks.entries.removeAll { now - it.value.last > DAY } }

  fun observe(address: String, time: Long, fix: WatchFix?): List<WatchFinding> {
    if (address in placeholders) return emptyList()
    val t = tracks.getOrPut(address) { Track() }
    if (tracks.size > 512) tracks.remove(tracks.keys.first())
    if (time <= t.last) return emptyList()
    val gap = time - t.last
    if (t.last < 0 || gap > 5 * MINUTE) {
      t.start = time
      t.lastSample = -1
      t.samples = 0
      t.places.clear()
    }
    if (t.last < 0 || gap >= 30 * MINUTE) t.episode = time
    t.last = time
    if (t.lastSample >= 0 && time - t.lastSample < MINUTE) return emptyList()
    t.lastSample = time
    t.samples++
    while (t.encounters.isNotEmpty() && time - t.encounters.first() > DAY) t.encounters.removeFirst()
    if (time - t.episode in MINUTE..DAY && t.encounters.lastOrNull() != t.episode) t.encounters.addLast(t.episode)

    // Require fresh fixes at distinct sites. Subtract both error radii from every separation.
    if (fix != null && fix.accuracy in 0f..75f && time - fix.time in 0..2 * MINUTE &&
      t.places.size < 3 && t.places.all { it.distance(fix) - it.accuracy - fix.accuracy >= 200 }) t.places.add(fix)
    val minutes = (time - t.start) / MINUTE
    return buildList {
      fun report(kind: WatchKind, evidence: String) {
        if (t.reported[kind]?.let { time - it < DAY } == true) return
        t.reported[kind] = time
        val checkpoints = when (kind) {
          WatchKind.NEAR -> listOf("First heard" to t.start, "Last sampled" to time)
          WatchKind.TRAVEL -> t.places.mapIndexed { index, place -> "Location ${index + 1} fix" to place.time }
          WatchKind.RETURN -> t.encounters.takeLast(3).map { "Encounter began" to it }
          WatchKind.GLASSES -> emptyList()
        }
        add(WatchFinding(kind, evidence, checkpoints))
      }
      if (minutes >= 20 && t.samples >= 12 && t.places.size >= 3)
        report(WatchKind.TRAVEL, "Same address across three locations at least 200 m apart over ${minutes} min. People sharing a journey can produce this pattern.")
      else if (minutes >= 45 && t.samples >= 24 && (t.reported[WatchKind.TRAVEL] ?: -1L) < t.start)
        report(WatchKind.NEAR, "Same address nearby for ${minutes} min, sampled ${t.samples} times. A stationary device can qualify.")
      if (t.encounters.size >= 3) report(WatchKind.RETURN,
        "Same address in ${t.encounters.size} encounters within 24 hours, with at least 30 min between sightings in consecutive encounters.")
    }
  }
}
