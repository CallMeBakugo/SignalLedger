package dev.thomasbuilds.spectre.drive

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

private fun wrapLongitude(degrees: Double): Double = ((degrees % 360 + 540) % 360) - 180

/** Times are Android scan timestamps in microseconds, relative to boot. */
internal data class TripExtent(val first: Long, val last: Long, val anchor: Double,
  val west: Double, val east: Double, val south: Double, val north: Double) {
  fun longitude(lon: Double) = anchor + wrapLongitude(lon - anchor)

  fun point(x: Float, y: Float) = Point(
    (north - y * (north - south)).coerceIn(-90.0, 90.0),
    wrapLongitude(west + x * (east - west))
  )

  fun cell(point: Point): Int {
    val x = ((longitude(point.lon) - west) / (east - west) * 100).toInt().coerceIn(0, 99)
    val y = ((north - point.lat) / (north - south) * 65).toInt().coerceIn(0, 64)
    return y * 100 + x
  }
}

internal data class ShareSelection(val from: Long, val until: Long, val removeInterval: Boolean = false,
  val area: HomeZone? = null) {
  fun includes(tick: Long, point: Point): Boolean {
    val inInterval = tick in from..until
    val keepTime = if (removeInterval) !inInterval else inInterval
    return keepTime && (area == null || point.metres(area.point) > area.radius)
  }
}

internal data class ReviewCounts(val included: Int, val unique: Int, val total: Int,
  val kept: Set<Int>, val skipped: Set<Int>)

internal class TripReview(private val store: DriveStore, private val id: Long) {
  private fun visit(db: SQLiteDatabase, action: (Long, String, Point, String) -> Unit) {
    check(store.active != id)
    val sql = "SELECT tick, mac, row FROM sight WHERE trip=? ORDER BY tick"
    db.rawQuery(sql, arrayOf(id.toString())).use { cursor ->
      while (cursor.moveToNext()) {
        val row = cursor.getString(2)
        // Locate the fixed numeric columns from the right. Even v0.5 SSIDs can contain
        // quoted commas, line breaks and double quotes in the fields to their left.
        val parts = row.split(',')
        val point = Point(parts[parts.size - 7].toDouble(), parts[parts.size - 6].toDouble())
        action(cursor.getLong(0), cursor.getString(1), point, row)
      }
    }
  }

  fun extent(): TripExtent {
    var first = -1L
    var last = 0L
    var anchor = 0.0
    var west = Double.POSITIVE_INFINITY
    var east = Double.NEGATIVE_INFINITY
    var south = 90.0
    var north = -90.0
    visit(store.readableDatabase) { tick, _, point, _ ->
      if (first < 0) {
        first = tick
        anchor = point.lon
      }
      last = tick
      val lon = anchor + wrapLongitude(point.lon - anchor)
      west = min(west, lon)
      east = max(east, lon)
      south = min(south, point.lat)
      north = max(north, point.lat)
    }
    check(first >= 0) { "No observations available." }
    val cosLat = cos(Math.toRadians((north + south) / 2)).coerceAtLeast(0.01)
    val height = maxOf(north - south, (east - west) * cosLat * 0.65, 0.001) * 1.12
    val width = height / 0.65 / cosLat
    return TripExtent(first, last, anchor, (west + east - width) / 2, (west + east + width) / 2,
      (south + north - height) / 2, (south + north + height) / 2)
  }

  fun preview(extent: TripExtent, selection: ShareSelection): ReviewCounts {
    var total = 0
    var included = 0
    val macs = HashSet<String>()
    val kept = HashSet<Int>()
    val skipped = HashSet<Int>()
    visit(store.readableDatabase) { tick, mac, point, _ ->
      total++
      val cell = extent.cell(point)
      if (selection.includes(tick, point)) {
        included++
        macs.add(mac.uppercase())
        kept.add(cell)
      } else {
        skipped.add(cell)
      }
    }
    return ReviewCounts(included, macs.size, total, kept, skipped)
  }

  fun saveCopy(selection: ShareSelection): Long {
    val db = store.writableDatabase
    var copy = 0L
    db.transaction {
      val time = rawQuery("SELECT time FROM trip WHERE id=?", arrayOf(id.toString())).use {
        check(it.moveToFirst()) { "Trip no longer exists." }
        it.getLong(0)
      }
      copy = insertOrThrow("trip", null, ContentValues().apply {
        put("time", time)
        put("source", id)
      })
      var kept = 0
      visit(this) { tick, mac, point, row ->
        if (selection.includes(tick, point)) {
          insertOrThrow("sight", null, ContentValues().apply {
            put("trip", copy)
            put("mac", mac)
            put("tick", tick)
            put("row", row)
          })
          kept++
        }
      }
      check(kept > 0) { "Select at least one observation." }
    }
    store.changed()
    return copy
  }
}
