package dev.thomasbuilds.spectre.service

import androidx.core.content.edit
import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.SystemClock
import dev.thomasbuilds.spectre.analysis.*
import dev.thomasbuilds.spectre.hasPermission
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import java.security.MessageDigest
import java.util.UUID

internal data class WatchAlert(val key: String, val time: Long, val kind: WatchKind, val evidence: String)
internal data class WatchState(val glasses: Boolean = false, val patterns: Boolean = false,
  val alerts: List<WatchAlert> = emptyList(), val muted: Set<String> = emptySet(), val recentFix: Boolean = false,
  val sessionMuted: Set<String> = emptySet(), val tripId: Long? = null, val tripMuted: Set<String> = emptySet()) {
  val active get() = glasses || patterns
}

internal class BackgroundWatch(private val context: Context, private val notify: (WatchAlert) -> Unit) {
  private val prefs = context.getSharedPreferences("background_watch", Context.MODE_PRIVATE)
  private val lm = context.getSystemService(LocationManager::class.java)
  private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
  private val salt = prefs.getString("salt", null) ?: UUID.randomUUID().toString().also {
    prefs.edit { putString("salt", it) }
  }
  private val detector = CompanionPatterns()
  private val keys = LinkedHashMap<String, String>(32, .75f, true)
  private var bonded = emptySet<String>()
  private var bondedAt = -1L
  private var started = Long.MAX_VALUE
  @Volatile private var fix: WatchFix? = null
  private val listener = LocationListener { loc: Location ->
    synchronized(this) {
      val time = loc.elapsedRealtimeNanos / 1_000_000
      if (state.value.patterns && loc.hasAccuracy() && loc.accuracy in 0f..75f && time >= started &&
        SystemClock.elapsedRealtime() - time in 0..2 * MINUTE) {
        fix = WatchFix(loc.latitude, loc.longitude, loc.accuracy, time)
        if (!state.value.recentFix) state.value = state.value.copy(recentFix = true)
      }
    }
  }
  val state = MutableStateFlow(WatchState(alerts = readAlerts(), muted = prefs.getStringSet("muted", emptySet()).orEmpty().toSet()))

  init { persistAlerts(state.value.alerts) }

  @Synchronized fun maintain() {
    detector.expire(SystemClock.elapsedRealtime())
    val now = System.currentTimeMillis()
    if (state.value.recentFix && fix?.let { SystemClock.elapsedRealtime() - it.time > 2 * MINUTE } != false)
      state.value = state.value.copy(recentFix = false)
    val current = state.value
    val fresh = current.alerts.filter { now - it.time in 0..7 * DAY }
    if (fresh.size != current.alerts.size) {
      persistAlerts(fresh)
      state.value = current.copy(alerts = fresh)
    }
  }

  @Synchronized fun interrupt() {
    detector.clear()
    fix = null
    state.value = state.value.copy(recentFix = false)
  }

  private fun readAlerts(): List<WatchAlert> = runCatching {
    val rows = JSONArray(prefs.getString("alerts", "[]"))
    List(rows.length()) { i ->
      val row = rows.getJSONArray(i)
      WatchAlert(row.getString(0), row.getLong(1), WatchKind.valueOf(row.getString(2)), row.getString(3))
    }
  }.getOrDefault(emptyList()).filter { System.currentTimeMillis() - it.time in 0..7 * DAY }

  private fun persistAlerts(list: List<WatchAlert>) {
    val rows = JSONArray()
    list.forEach { rows.put(JSONArray().put(it.key).put(it.time).put(it.kind.name).put(it.evidence)) }
    prefs.edit { putString("alerts", rows.toString()) }
  }

  @SuppressLint("MissingPermission")
  @Synchronized fun configure(glasses: Boolean, patterns: Boolean) {
    runCatching { lm.removeUpdates(listener) }
    fix = null
    detector.clear()
    keys.clear()
    bondedAt = -1
    started = SystemClock.elapsedRealtime()
    state.value = state.value.copy(glasses = glasses, patterns = patterns, recentFix = false,
      sessionMuted = if (glasses || patterns) state.value.sessionMuted else emptySet(),
      tripMuted = if (glasses || patterns) state.value.tripMuted else emptySet())
    if (patterns) {
      for (provider in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
        runCatching { lm.requestLocationUpdates(provider, MINUTE, 75f, listener, android.os.Looper.getMainLooper()) }
      }
    }
  }

  @Synchronized fun clear() {
    detector.clear()
    persistAlerts(emptyList())
    state.value = state.value.copy(alerts = emptyList())
  }

  @Synchronized fun mute(key: String?) {
    val muted = if (key == null) emptySet() else (state.value.muted + key).toList().takeLast(256).toSet()
    prefs.edit { putStringSet("muted", muted) }
    state.value = state.value.copy(muted = muted,
      sessionMuted = if (key == null) emptySet() else state.value.sessionMuted - key,
      tripMuted = if (key == null) emptySet() else state.value.tripMuted - key)
  }

  @Synchronized fun setTrip(id: Long?) {
    if (id != state.value.tripId) state.value = state.value.copy(tripId = id, tripMuted = emptySet())
  }

  @Synchronized fun muteForTrip(key: String, id: Long) {
    val current = state.value
    if (current.active && current.tripId == id) state.value = current.copy(tripMuted = current.tripMuted + key)
  }

  @Synchronized fun muteForWatch(key: String) {
    if (state.value.active) state.value = state.value.copy(sessionMuted = state.value.sessionMuted + key)
  }

  @Synchronized fun unmute(key: String) {
    val current = state.value
    val muted = current.muted - key
    prefs.edit { putStringSet("muted", muted) }
    state.value = current.copy(muted = muted, sessionMuted = current.sessionMuted - key, tripMuted = current.tripMuted - key)
  }

  private fun token(address: String): String = keys.getOrPut(address) {
    MessageDigest.getInstance("SHA-256").digest((salt + address).toByteArray()).take(12).toByteArray().toHexString()
  }.also { if (keys.size > 512) keys.remove(keys.keys.first()) }

  @SuppressLint("MissingPermission")
  @Synchronized fun observe(address: String, time: Long, glasses: GlassesMatch?) {
    val mode = state.value
    if (!mode.active || time < started || SystemClock.elapsedRealtime() - time !in 0..30_000L) return
    val key = token(address)
    if (key in mode.muted || key in mode.sessionMuted || key in mode.tripMuted) return
    if (mode.glasses && glasses?.alertEligible == true) record(key, WatchFinding(WatchKind.GLASSES, glasses.evidence))
    if (!mode.patterns || !context.hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) return
    if (bondedAt < 0 || time - bondedAt >= MINUTE) {
      bonded = runCatching { adapter?.bondedDevices?.map { it.address }?.toSet() }.getOrNull() ?: return
      bondedAt = time
    }
    if (address !in bonded) detector.observe(address, time, fix).forEach { record(key, it) }
  }

  private fun record(key: String, finding: WatchFinding) {
    val now = System.currentTimeMillis()
    val old = state.value
    if (old.alerts.any { it.key == key && it.kind == finding.kind && now - it.time in 0 until DAY }) return
    val wallOffset = now - SystemClock.elapsedRealtime()
    val format = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
    val evidence = buildString {
      append(finding.evidence)
      for ((label, elapsed) in finding.checkpoints) {
        append("\n").append(format.format(java.util.Date(wallOffset + elapsed))).append(" · ").append(label)
      }
    }
    val alert = WatchAlert(key, now, finding.kind, evidence)
    val list = (listOf(alert) + old.alerts.filter { now - it.time in 0..7 * DAY }).take(100)
    persistAlerts(list)
    state.value = old.copy(alerts = list)
    notify(alert)
  }
}
