package dev.thomasbuilds.spectre.drive

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.*

internal data class Point(val lat: Double, val lon: Double) {
  fun valid() = lat in -90.0..90.0 && lon in -180.0..180.0
  fun metres(other: Point): Double {
    val latDelta = Math.toRadians(other.lat - lat)
    val lonDelta = Math.toRadians(other.lon - lon)
    val h = sin(latDelta / 2).pow(2) + cos(Math.toRadians(lat)) *
      cos(Math.toRadians(other.lat)) * sin(lonDelta / 2).pow(2)
    return 12_742_000 * asin(sqrt(h.coerceIn(0.0, 1.0)))
  }
}

internal data class DriveFix(val point: Point, val time: Long, val accuracy: Float, val altitude: Double?)
internal data class HomeZone(val point: Point, val radius: Int)
internal object DriveFormat {
  fun csvFilename() = "${UUID.randomUUID()}.csv"

  const val columns = "MAC,SSID,AuthMode,FirstSeen,Channel,Frequency,RSSI,CurrentLatitude,CurrentLongitude,AltitudeMeters,AccuracyMeters,RCOIs,MfgrId,Type"
  private val sqlTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT).withZone(ZoneOffset.UTC)
  fun timestamp(ms: Long): String = sqlTime.format(Instant.ofEpochMilli(ms))
  fun newFilename(): String = "${UUID.randomUUID()}.csv"
  fun csv(fields: List<String>) = fields.joinToString(",") {
    if (it.any { c -> c in ",\"\r\n" }) "\"" + it.replace("\"", "\"\"") + "\"" else it
  }
  fun usable(start: Long, scan: Long, now: Long, fix: DriveFix?, zone: HomeZone?): Boolean {
    if (fix == null || !fix.point.valid() || !fix.accuracy.isFinite() || fix.accuracy !in 0f..50f ||
      scan < start || fix.time < start || scan <= 0 || now - scan !in 0..15_000 || now - fix.time !in 0..15_000) return false
    val offset = abs(fix.time - scan)
    if (offset > 5_000) return false
    return zone == null || fix.point.metres(zone.point) > zone.radius + fix.accuracy + offset * 0.06
  }
}
