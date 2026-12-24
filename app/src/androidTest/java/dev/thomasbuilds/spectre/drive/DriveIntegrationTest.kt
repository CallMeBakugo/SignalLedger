package dev.thomasbuilds.spectre.drive

import android.app.Activity
import android.app.Instrumentation
import android.location.Location
import android.net.wifi.ScanResult
import android.os.Bundle
import android.os.SystemClock
import dev.thomasbuilds.spectre.ui.components.gattClip
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Exercises Android SQLite, receipts and wire formats using a disposable synthetic trip. */
class DriveIntegrationTest : Instrumentation() {
  override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
  override fun onStart() {
    val result = runCatching { verify(); verifyFirmwareStore(targetContext) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
      Bundle().apply { putString("drive",result.exceptionOrNull()?.stackTraceToString() ?: "PASS") })
  }
  @Suppress("DEPRECATION")
  private fun verify() {
    val clip = gattClip("fixture")
    check(clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true)
    val store = DriveStore.get(targetContext)
    val oldZone = store.zone()
    check(store.active == null)
    store.setZone(HomeZone(Point(0.0,0.0),300))
    store.start()
    val id = checkNotNull(store.active)
    try {
      val now = SystemClock.elapsedRealtimeNanos()
      val scan = ScanResult().apply {
        BSSID="02:50:00:00:00:01";SSID="Fixture, \"Lab\"";frequency=2412;level=-50;timestamp=now/1000
        capabilities="[ESS]"
      }
      val fix = Location("gps").apply { latitude=0.0;longitude=0.0;accuracy=3f;elapsedRealtimeNanos=now }
      store.observe(listOf(scan),fix)
      check(store.trips().single { it.id==id }.rows==0)
      fix.longitude=0.1
      repeat(2) { store.observe(listOf(scan),fix) }
      check(store.health.value.duplicates == 1L && store.health.value.excluded == 1L && store.health.value.saved > 0)
      SystemClock.sleep(10)
      scan.timestamp = SystemClock.elapsedRealtimeNanos()/1000
      scan.BSSID = "02:50:00:00:00:02"
      scan.SSID = "Excluded fixture"
      fix.longitude = 0.2
      store.observe(listOf(scan),fix)
      store.stop()
      check(store.trips().single { it.id==id }.rows==2)
      verifyReview(store,id)
      val csv = ByteArrayOutputStream().also { store.export(id,it) }.toString("UTF-8")
      val version = targetContext.packageManager.getPackageInfo(targetContext.packageName, 0).versionName
      check(csv.lineSequence().first() == "WigleWifi-1.6,appRelease=SignalLedger-$version," +
        "model=unknown,release=unknown,device=unknown,display=unknown,board=unknown,brand=unknown,star=Sol,body=3,subBody=0")
      check(csv.contains("\"Fixture, \"\"Lab\"\"\"") && csv.contains(",0.0,0.1,") && csv.lines()[1]==DriveFormat.columns)
      for (site in UploadSite.entries) {
        val wigle = site==UploadSite.WIGLE
        val conn = FixtureConnection(if(wigle) """{"success":true}""" else """{"accepted":true}""")
        store.claim(id,site)
        check(runCatching { store.claim(id,site) }.isFailure)
        val status = DriveUpload.send(site,"user","fixture",{store.export(id,it)}) { url ->
          check(url.host == if (wigle) "api.wigle.net" else "wardrift.net")
          conn
        }
        check(status=="Accepted" && !conn.instanceFollowRedirects && conn.requestMethod=="POST")
        val body = conn.sent.toString("UTF-8")
        if(wigle) check(body.contains("name=\"file\"") && body.contains(csv) && conn.getRequestProperty("Authorization").startsWith("Basic "))
        else check(body==csv && conn.getRequestProperty("X-API-Key")=="fixture")
        store.finish(id,site,status)
        check(runCatching { store.claim(id,site) }.isFailure)
      }
      val rejected = DriveUpload.send(UploadSite.WARDRIFT,"","fixture",{store.export(id,it)}) { FixtureConnection("""{"accepted":false}""") }
      check(rejected!="Accepted")
    } finally {
      store.stop()
      for(site in UploadSite.entries) store.finish(id,site,"Test ended")
      store.delete(id);store.setZone(oldZone)
    }
  }

  private fun verifyReview(store: DriveStore, id: Long) {
    val review = TripReview(store,id)
    val bounds = review.extent()
    val all = ShareSelection(bounds.first,bounds.last)
    val area = all.copy(area = HomeZone(Point(0.0,0.2),100))
    check(review.preview(bounds,all).unique == 2)
    check(review.preview(bounds,area).included == 1)
    check(review.preview(bounds,all.copy(from = bounds.last,removeInterval = true)) == review.preview(bounds,area))
    val before = store.trips().size
    check(runCatching { review.saveCopy(all.copy(removeInterval = true)) }.isFailure)
    check(store.trips().size == before)
    val copy = review.saveCopy(area)
    try {
      val trip = store.trips().single { it.id == copy }
      check(trip.source == id && trip.rows == 1 && trip.wigle == "Ready")
      val csv = ByteArrayOutputStream().also { store.export(copy,it) }.toString("UTF-8")
      check(csv.contains("Fixture,") && !csv.contains("Excluded fixture") && !csv.contains(",0.0,0.2,"))
      val filenames = mutableSetOf<String>()
      for (site in UploadSite.entries) {
        val conn = FixtureConnection(if (site == UploadSite.WIGLE) """{"success":true}""" else """{"accepted":true}""")
        check(DriveUpload.send(site,"user","fixture",{ store.export(copy,it) }) { conn } == "Accepted")
        val body = conn.sent.toString("UTF-8")
        check(csv in body && "Excluded fixture" !in body)
        val filename = if (site == UploadSite.WIGLE) {
          body.substringAfter("filename=\"").substringBefore('"')
        } else {
          conn.getRequestProperty("X-File-Name")
        }
        val basename = filename.removeSuffix(".csv")
        val uuid = UUID.fromString(basename)
        check(uuid.version() == 4 && filename == "$uuid.csv" && filenames.add(filename))
        check(trip.time.toString() !in filename && copy.toString() !in basename.split('-'))
      }
      check(store.trips().single { it.id == id }.rows == 2)
    } finally { store.delete(copy) }
  }

  private class FixtureConnection(private val reply: String): HttpURLConnection(URL("https://example.invalid")) {
    val sent = ByteArrayOutputStream()
    override fun connect() {}
    override fun disconnect() {}
    override fun usingProxy() = false
    override fun getOutputStream() = sent
    override fun getInputStream() = reply.byteInputStream()
    override fun getResponseCode() = 200
  }
}
