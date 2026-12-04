package dev.thomasbuilds.spectre.recon

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class LanToolsTest {
  private val a = ObservedHost("192.0.2.10", "desk.local", setOf(22, 443))
  private val b = ObservedHost("192.0.2.11", "", setOf(80))

  @Test fun baselineAndChangesDistinguishReachabilityFromIdentity() {
    val initial = LanHistory().record(LanSnapshot(1, listOf(a, b)))
    assertTrue(initial.changes().isEmpty())
    val changed = initial.copy(familiar = mapOf(a.labelKey to "Desk")).record(
      LanSnapshot(2, listOf(a.copy(ports = setOf(22, 8080)), b.copy(ip = "192.0.2.12"))))
    assertEquals(listOf("Desk (192.0.2.10) newly reachable on TCP 8080",
      "Desk (192.0.2.10) no longer reported TCP 443", "192.0.2.11 was not observed this time",
      "192.0.2.12 appeared in this scan"), changed.changes())
    assertTrue(changed.record(changed.latest!!).changes().isEmpty())
  }

  @Test fun pinSurvivesRollingScansAndCanBeRemoved() {
    val first = LanSnapshot(1, listOf(a))
    var history = LanHistory().record(first)
    assertNull(history.pin("outdated", 2).pinned)
    history = history.pin("Home", 1)
    for (time in 2L..5L) history = history.record(LanSnapshot(time,listOf(b)))
    assertEquals(first,history.pinned)
    assertEquals("Home",history.baselineName)
    assertEquals(2,history.changes().size)
    assertTrue(history.changes(history.previous).isEmpty())
    assertTrue(history.pin("",5).changes().isEmpty())
  }

  @Test fun labelsDoNotTransferToANewNameAtTheSameAddress() {
    val replacement = a.copy(name = "other.local")
    assertNotEquals(a.labelKey, replacement.labelKey)
    assertEquals(a.labelKey, a.copy(name = "DESK.local").labelKey)
    val baseline = LanHistory().record(LanSnapshot(1, listOf(a)))
    assertTrue(baseline.record(LanSnapshot(2, listOf(replacement))).changes().single().contains("other.local"))
  }

  @Test fun networkProfilesSurviveClientDhcpButSeparateAccessPointsAndSubnets() {
    fun key(ip: String = a.ip, ap: String? = "02:11:22:33:44:55", gateway: String = "192.0.2.1") =
      wifiHistoryKey(ap, ip, 24, gateway)
    assertEquals(key(), key(ip = b.ip))
    assertNotEquals(key(), key(ip = "198.51.100.7"))
    assertNotEquals(key(), key(gateway = b.ip))
    assertNotEquals(key(), key(ap = "02:11:22:33:44:56"))
    assertNull(key(ap = null)); assertNull(key(ap = "02:00:00:00:00:00"))
  }

  @Test fun acceptsHostnamesAndAddressesAsSingleArguments() {
    for (name in listOf("example.org", "2001:db8::1", a.ip, "localhost")) assertEquals(name, NetworkDiagnostics.host(name))
    for (bad in listOf("-c", "host other", "https://example.org", "999.0.0.1", "foo..local", "2001:::")) {
      assertTrue(bad, runCatching { NetworkDiagnostics.host(bad) }.isFailure)
    }
  }

  @Test fun wakePacketContainsSyncBytesAndSixteenCopiesOfTheMac() {
    val bytes = NetworkDiagnostics.wakePacket("02-A1-B2-C3-D4-E5")
    assertEquals(102, bytes.size)
    assertArrayEquals(ByteArray(6) { -1 }, bytes.copyOfRange(0, 6))
    repeat(16) {
      assertEquals("02a1b2c3d4e5", bytes.copyOfRange(6 + it * 6, 12 + it * 6).toHexString())
    }
    assertTrue(runCatching { NetworkDiagnostics.wakePacket("ff:ff:ff:ff:ff:ff") }.isFailure)
  }

  @Test fun speedTestTransfersTheDeclaredByteCountsAndClosesConnections() = runBlocking {
    val sent = ByteArrayOutputStream()
    val calls = mutableListOf<String>()
    var closed = 0
    val result = NetworkDiagnostics.measureSpeed { url ->
      calls += url.file
      object : HttpURLConnection(url) {
        override fun connect() {}
        override fun disconnect() { closed++ }
        override fun usingProxy() = false
        override fun getResponseCode() = 200
        override fun getInputStream() = ByteArray(4 * 1024 * 1024).inputStream()
        override fun getOutputStream() = sent
      }
    }
    assertEquals(listOf("/__down?bytes=4194304", "/__up"), calls)
    assertEquals(1024 * 1024, sent.size())
    assertEquals(2, closed)
    assertTrue(result.contains("Download") && result.contains("Upload"))
  }

  @Test fun incompleteDownloadDoesNotProduceSpeedOrStartUpload() = runBlocking {
    var attempts = 0
    val failure = runCatching {
      NetworkDiagnostics.measureSpeed { url: URL ->
        attempts++
        object : HttpURLConnection(url) {
          override fun connect() {}
          override fun disconnect() {}
          override fun usingProxy() = false
          override fun getResponseCode() = 200
          override fun getInputStream() = ByteArray(20).inputStream()
        }
      }
    }
    assertTrue(failure.isFailure)
    assertEquals(1, attempts)
  }
}
