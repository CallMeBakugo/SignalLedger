package dev.thomasbuilds.spectre.drive

import androidx.core.content.edit
import android.content.ContentValues
import androidx.core.database.sqlite.transaction
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.location.Location
import android.net.wifi.ScanResult
import android.os.Build
import android.os.SystemClock
import dev.thomasbuilds.spectre.scanner.wifi.WifiChannels
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.OutputStream

internal data class DriveHealth(val fresh: Long = 0, val saved: Long = 0, val stale: Long = 0, val poor: Long = 0, val excluded: Long = 0, val duplicates: Long = 0, val unsupported: Long = 0)
internal enum class UploadSite(val title: String, val column: String) { WIGLE("WiGLE", "wigle"), WARDRIFT("Wardrift", "wardrift") }
internal data class DriveTrip(val id: Long, val time: Long, val rows: Int, val wigle: String, val wardrift: String, val source: Long?) {
  fun status(site: UploadSite) = if (site == UploadSite.WIGLE) wigle else wardrift
}
internal class DriveStore private constructor(context: Context) : SQLiteOpenHelper(context,"wardriving.db",null,2) {
  companion object {
    @Volatile private var instance: DriveStore? = null
    fun get(context: Context): DriveStore = instance ?: synchronized(this) {
      instance ?: DriveStore(context.applicationContext).also { instance = it }
    }
  }
  private val appVersion = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
  private val prefs = context.getSharedPreferences("drive_zone", Context.MODE_PRIVATE)
  val health = MutableStateFlow(DriveHealth())
  val changes = MutableStateFlow(0L)
  val message = MutableStateFlow("")
  @Volatile var active: Long? = null
    private set
  private var started = 0L
  fun zone(): HomeZone? {
    val lat = prefs.getString("lat", null)?.toDouble() ?: return null
    return HomeZone(Point(lat, prefs.getString("lon", null)!!.toDouble()), prefs.getInt("radius", 300))
  }
  @Synchronized fun setZone(z: HomeZone?) {
    check(active == null)
    require(z == null || z.point.valid() && z.radius in 50..10000)
    prefs.edit {
      clear()
      if (z != null) putString("lat",z.point.lat.toString()).putString("lon",z.point.lon.toString()).putInt("radius",z.radius)
    }
    changed()
  }
  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL("CREATE TABLE trip(id INTEGER PRIMARY KEY AUTOINCREMENT,time INTEGER NOT NULL,source INTEGER,wigle TEXT NOT NULL DEFAULT 'Ready',wardrift TEXT NOT NULL DEFAULT 'Ready')")
    db.execSQL("CREATE TABLE sight(trip INTEGER NOT NULL,mac TEXT NOT NULL,tick INTEGER NOT NULL,row TEXT NOT NULL, PRIMARY KEY(trip,mac,tick), FOREIGN KEY(trip) REFERENCES trip(id) ON DELETE CASCADE)")
  }
  override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
  override fun onOpen(db: SQLiteDatabase) {
    for (s in UploadSite.entries) db.execSQL("UPDATE trip SET ${s.column}='Outcome unknown' WHERE ${s.column}='Sending'")
  }
  override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
    if (old < 2) db.execSQL("ALTER TABLE trip ADD COLUMN source INTEGER")
  }
  internal fun changed() { changes.update { it + 1 } }

  @Synchronized fun start() {
    check(active == null)
    health.value = DriveHealth()
    started = SystemClock.elapsedRealtime()
    active = writableDatabase.insertOrThrow("trip",null,ContentValues().apply { put("time", System.currentTimeMillis()) })
    message.value = "Waiting for a fresh Wi-Fi scan and an accurate GPS fix outside the exclusion zone."
    changed()
  }
  @Synchronized fun stop() { active = null; changed() }

  @Suppress("DEPRECATION")
  @Synchronized fun observe(results: List<ScanResult>, location: Location?) {
    val id = active ?: return
    val fix = location?.takeIf { it.hasAccuracy() }?.let { loc -> DriveFix(Point(loc.latitude,loc.longitude),loc.elapsedRealtimeNanos / 1_000_000,
      loc.accuracy,loc.altitude.takeIf { loc.hasAltitude() }) }
    val now = SystemClock.elapsedRealtime()
    val wall = System.currentTimeMillis()
    val zone = zone()
    var saved = 0
    val old = health.value
    var stale = old.stale
    var poor = old.poor
    var excluded = old.excluded
    var duplicates = old.duplicates
    var unsupported = old.unsupported
    var fresh = old.fresh
    try {
      val db = writableDatabase
      db.transaction {
        for (sr in results) {
          val t = sr.timestamp / 1000
          val mac = sr.BSSID
          if (t < started || t <= 0 || now - t !in 0..15_000) { stale++;continue }
          fresh = maxOf(t,fresh)
          if (fix == null || !DriveFormat.usable(started,t,now,fix,null)) { poor++;continue }
          if (!DriveFormat.usable(started,t,now,fix,zone)) { excluded++;continue }
          if (mac == null || !android.bluetooth.BluetoothAdapter.checkBluetoothAddress(mac.uppercase()) ||
            mac.uppercase() in setOf("00:00:00:00:00:00","02:00:00:00:00:00","FF:FF:FF:FF:FF:FF") || sr.level !in -127..-1) { unsupported++; continue }
          val channel = WifiChannels.channelNumber(sr.frequency)
          if (channel == null) { unsupported++; continue }
          val line = DriveFormat.csv(listOf(mac,sr.SSID.orEmpty().takeUnless { it == "<unknown ssid>" }.orEmpty(),
            sr.capabilities.orEmpty(),DriveFormat.timestamp(wall - (now - t)),channel.toString(),sr.frequency.toString(),
            sr.level.toString(),fix.point.lat.toString(),fix.point.lon.toString(),fix.altitude?.toInt()?.toString().orEmpty(),
            fix.accuracy.toString(),"","","WIFI"))
          val values = ContentValues().apply { put("trip",id);put("mac",mac);put("tick",sr.timestamp);put("row",line) }
          if (db.insertWithOnConflict("sight",null,values,SQLiteDatabase.CONFLICT_IGNORE) != -1L) saved++ else duplicates++
        }
      }
      health.value = DriveHealth(fresh,if (saved > 0) now else old.saved,stale,poor,excluded,duplicates,unsupported)
      message.value = if (saved > 0) "Latest scan saved $saved observations." else "Waiting for new observations outside the exclusion zone."
    } catch (e: android.database.SQLException) {
      active = null
      message.value = "Recording stopped because local storage failed. Earlier batches are available."
    }
    changed()
  }
  fun trips(): List<DriveTrip> = readableDatabase.rawQuery("SELECT id,time,(SELECT count(*) FROM sight WHERE trip=id),wigle,wardrift,source FROM trip ORDER BY id DESC",null).use {
    buildList { while (it.moveToNext()) add(DriveTrip(it.getLong(0),it.getLong(1),it.getInt(2),it.getString(3),it.getString(4),if(it.isNull(5)) null else it.getLong(5))) }
  }
  fun export(id: Long, out: OutputStream) {
    check(active != id)
    val w = out.bufferedWriter(Charsets.UTF_8)
    val metadata = listOf("WigleWifi-1.6","appRelease=SignalLedger-$appVersion","model="+Build.MODEL,"release="+Build.VERSION.RELEASE,
      "device="+Build.DEVICE,"display="+Build.DISPLAY,"board="+Build.BOARD,"brand="+Build.BRAND,"star=Sol","body=3","subBody=0")
    w.write(DriveFormat.csv(metadata)+"\r\n"+DriveFormat.columns+"\r\n")
    readableDatabase.rawQuery("SELECT row FROM sight WHERE trip=? ORDER BY tick,mac",arrayOf(id.toString())).use {
      check(it.moveToFirst()) { "Trip has no observations." }
      do { w.write(it.getString(0));w.write("\r\n") } while (it.moveToNext())
    }
    w.flush()
  }
  @Synchronized fun delete(id: Long) {
    check(active != id)
    check(writableDatabase.delete("trip","id=? AND wigle!='Sending' AND wardrift!='Sending'",arrayOf(id.toString()))==1)
    changed()
  }
  @Synchronized fun claim(id: Long, site: UploadSite) {
    check(active != id)
    val values = ContentValues().apply { put(site.column,"Sending") }
    check(writableDatabase.update("trip",values,"id=? AND ${site.column} NOT IN ('Accepted','Sending')",arrayOf(id.toString()))==1) { "This trip was already sent or is being sent." }
    changed()
  }
  fun finish(id: Long, site: UploadSite, status: String) {
    writableDatabase.update("trip",ContentValues().apply { put(site.column,status) },"id=?",arrayOf(id.toString()))
    changed()
  }
}
