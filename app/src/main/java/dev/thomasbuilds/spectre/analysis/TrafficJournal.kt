package dev.thomasbuilds.spectre.analysis

import java.util.LinkedHashMap

data class AdvertFields(
  val name: String = "",
  val companies: String = "",
  val services: String = ""
) {
  fun changesFrom(old: AdvertFields): String {
    fun change(label: String, a: String, b: String) =
      if (a == b) null else "$label ${a.ifEmpty { "absent" }} → ${b.ifEmpty { "absent" }}"
    return listOfNotNull(
      change("Name", old.name, name),
      change("Manufacturer", old.companies, companies),
      change("Services", old.services, services)
    ).joinToString(" · ")
  }
}

enum class TrafficKind(val label: String) {
  FIRST("First seen"), QUIET("Went quiet"), RETURN("Heard again"),
  PROFILE("Advertisement changed"), SIGNAL("Signal shifted"), BURST("Repeated advertisement"),
  GLASSES("Possible smart glasses")
}

data class TrafficEvent(
  val id: Long, val time: Long, val kind: TrafficKind, val address: String,
  val label: String, val evidence: String, val reports: Int = 1, val lastSeen: Long = time,
  val corroborated: Boolean = false
)

data class Reading(val time: Long, val dbm: Int)

data class TrafficSnapshot(
  val events: List<TrafficEvent> = emptyList(),
  val traces: Map<String, List<Reading>> = emptyMap(),
  val lastTestBeacon: Long = -1,
  val summary: RadioSummary = RadioSummary()
)

/** All times are elapsed-realtime milliseconds from the radio, independent of wall-clock changes. */
class TrafficJournal {
  private class Track(var fields: AdvertFields, var last: Long) {
    var glassesId: Long? = null
    var announced = false
    var quiet = false
    var candidate: AdvertFields? = null
    var referenceDbm: Int? = null
    val readings = ArrayDeque<Reading>()
  }

  private class Repeats {
    val lastByAddress = LinkedHashMap<String, Long>()
    var lastReport = Long.MIN_VALUE
  }

  private val vendorsSeen = linkedSetOf<Int>()
  private val servicesSeen = linkedSetOf<String>()
  private var limited = false
  private var burstCount = 0
  private var reportCount = 0L
  private val tracks = LinkedHashMap<String, Track>(32, 0.75f, true)
  private val repeats = LinkedHashMap<String, Repeats>(32, 0.75f, true)
  private val events = LinkedHashMap<Long, TrafficEvent>()
  private var nextId = 0L
  private var newest = -1L
  private var lastTestBeacon = -1L
  private var acceptAfter = 0L

  // Preserve collected evidence, but begin a fresh baseline after a coverage gap.
  @Synchronized fun interrupt(time: Long) {
    tracks.clear()
    repeats.clear()
    newest = -1L
    lastTestBeacon = -1L
    acceptAfter = maxOf(acceptAfter, time)
  }

  @Synchronized fun clear(time: Long) {
    interrupt(time)
    events.clear()
    vendorsSeen.clear()
    servicesSeen.clear()
    limited = false
    burstCount = 0
    reportCount = 0
  }

  @Synchronized fun observe(
    time: Long, address: String, fields: AdvertFields, payloadKey: String?, dbm: Int, testBeacon: Boolean = false,
    glasses: GlassesMatch? = null, companyIds: Collection<Int> = emptyList(), serviceIds: Collection<String> = emptyList()
  ): TrafficEvent? {
    if (time < acceptAfter || time < newest - 10_000) return null
    if (newest >= 0 && time - newest >= QUIET_MS) interrupt(time)
    newest = maxOf(time, newest)
    if (testBeacon) lastTestBeacon = maxOf(time, lastTestBeacon)
    var track = tracks[address]
    if (track == null) {
      track = Track(fields, time)
      tracks[address] = track
      if (tracks.size > 256) tracks.remove(tracks.keys.first())
      record(time, TrafficKind.FIRST, address, fields, "First observation of this address in the current baseline.")
    } else {
      if (time < track.last) return null
      if (track.quiet || time - track.last >= QUIET_MS) {
        record(time, TrafficKind.RETURN, address, fields, "Heard again after ${(time - track.last) / 1000} seconds.")
        track.quiet = false
        track.glassesId = null
        track.announced = false
      }
      // Alternating advertisement and scan-response formats are common. Confirm a change twice.
      if (fields == track.fields) {
        track.candidate = null
      } else if (track.candidate == fields) {
        record(time, TrafficKind.PROFILE, address, fields, fields.changesFrom(track.fields))
        track.fields = fields
        track.candidate = null
      } else {
        track.candidate = fields
      }
    }
    reportCount++
    for (id in companyIds) if (vendorsSeen.size < 512 || id in vendorsSeen) vendorsSeen.add(id) else limited = true
    for (id in serviceIds) if (servicesSeen.size < 512 || id in servicesSeen) servicesSeen.add(id) else limited = true
    track.last = time
    if (track.readings.lastOrNull()?.time?.div(1000) != time / 1000) {
      track.readings.addLast(Reading(time, dbm))
      if (track.readings.size > 60) track.readings.removeFirst()
      checkSignal(track, time, address, fields)
    }
    if (payloadKey != null) countRepeats(time, address, fields, payloadKey)
    if (glasses == null) return null
    val previous = events[track.glassesId]
    val sighting = if (previous == null) {
      record(time, TrafficKind.GLASSES, address, fields, glasses.evidence).copy(corroborated = glasses.alertEligible)
    } else {
      val keepEvidence = previous.corroborated && !glasses.alertEligible
      previous.copy(
        label = fields.name.ifBlank { previous.label },
        evidence = if (keepEvidence) previous.evidence else glasses.evidence,
        reports = previous.reports + 1, lastSeen = time,
        corroborated = previous.corroborated || glasses.alertEligible
      )
    }
    events[sighting.id] = sighting
    track.glassesId = sighting.id
    if (track.announced || !glasses.alertEligible) return null
    track.announced = true
    return sighting
  }

  private fun checkSignal(track: Track, time: Long, address: String, fields: AdvertFields) {
    if (track.readings.size < 3) return
    val latest = track.readings.takeLast(3)
    val median = latest.map { it.dbm }.sorted()[1]
    val reference = track.referenceDbm
    if (reference == null || latest.last().time - latest.first().time > 8_000) {
      track.referenceDbm = median
      return
    }
    if (latest.all { it.dbm >= reference + 12 } || latest.all { it.dbm <= reference - 12 }) {
      record(time, TrafficKind.SIGNAL, address, fields,
        "Three readings shifted from a ${reference} dBm baseline to a median of ${median} dBm.")
      track.referenceDbm = median
    }
  }

  private fun countRepeats(time: Long, address: String, fields: AdvertFields, key: String) {
    val group = repeats.getOrPut(key) { Repeats() }
    if (repeats.size > 256) repeats.remove(repeats.keys.first())
    val cutoff = newest - 10_000
    group.lastByAddress.entries.removeAll { it.value < cutoff }
    group.lastByAddress[address] = time
    if (group.lastByAddress.size > 32) group.lastByAddress.remove(group.lastByAddress.keys.first())
    if (group.lastByAddress.size < 5 || (group.lastReport != Long.MIN_VALUE && time - group.lastReport < 60_000)) return
    group.lastReport = time
    burstCount++
    record(time, TrafficKind.BURST, address, fields,
      "Identical advertisement bytes from ${group.lastByAddress.size} addresses within 10 s. " +
        "Matching examples: ${group.lastByAddress.keys.take(3).joinToString()}. " +
        "Shared beacons and rotating addresses can also produce this pattern.")
  }


  private fun record(time: Long, kind: TrafficKind, address: String, fields: AdvertFields, evidence: String): TrafficEvent {
    val event = TrafficEvent(++nextId, time, kind, address, fields.name.ifEmpty { address }, evidence)
    events[event.id] = event
    if (events.size > 240) events.remove(events.keys.first())
    return event
  }

  @Synchronized fun snapshot(): TrafficSnapshot {
    // Another advertisement is positive evidence that scanning continued while this address was silent.
    tracks.forEach { (address, track) ->
      if (!track.quiet && newest - track.last >= QUIET_MS) {
        record(newest, TrafficKind.QUIET, address, track.fields,
          "No report for ${(newest - track.last) / 1000} s while other advertisements were received.")
        track.quiet = true
      }
    }
    return TrafficSnapshot(events.values.sortedWith(compareByDescending<TrafficEvent> { it.time }.thenByDescending { it.id }),
      tracks.mapValues { it.value.readings.toList() }, lastTestBeacon,
      RadioSummary(vendorsSeen.toSet(), servicesSeen.toSet(), burstCount, reportCount, limited))
  }

  companion object {
    private const val QUIET_MS = 30_000L
  }
}
