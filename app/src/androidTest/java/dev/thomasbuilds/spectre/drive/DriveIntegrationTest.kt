package dev.thomasbuilds.spectre.drive

import android.app.Activity
import android.app.Instrumentation
import android.location.Location
import android.net.wifi.ScanResult
import android.os.Bundle
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Exercises Android SQLite, receipts and wire formats using a disposable synthetic trip. */
class DriveIntegrationTest : Instrumentation() {
  override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
  override fun onStart() {
    val result = runCatching { verify() }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
      Bundle().apply { putString("drive",result.exceptionOrNull()?.stackTraceToString() ?: "PASS") })
  }
  @Suppress("DEPRECATION")
  private fun verify() {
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
      store.stop()
      check(store.trips().single { it.id==id }.rows==1)
      val csv = ByteArrayOutputStream().also { store.export(id,it) }.toString("UTF-8")
      check(csv.contains("\"Fixture, \"\"Lab\"\"\"") && csv.contains(",0.0,0.1,") && csv.lines()[1]==DriveFormat.columns)
      for (site in UploadSite.entries) {
        val wigle = site==UploadSite.WIGLE
        val conn = FixtureConnection(if(wigle) """{"success":true}""" else """{"accepted":true}""")
        store.claim(id,site)
        check(runCatching { store.claim(id,site) }.isFailure)
        val status = DriveUpload.send(site,"trip.csv","user","fixture",{store.export(id,it)}) { url ->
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
      val rejected = DriveUpload.send(UploadSite.WARDRIFT,"trip.csv","","fixture",{store.export(id,it)}) { FixtureConnection("""{"accepted":false}""") }
      check(rejected!="Accepted")
    } finally {
      store.stop()
      for(site in UploadSite.entries) store.finish(id,site,"Test ended")
      store.delete(id);store.setZone(oldZone)
    }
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
