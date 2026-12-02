package dev.thomasbuilds.spectre.recon

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.HttpURLConnection
import java.net.IDN
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URL
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.EmptyCoroutineContext
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.random.Random

internal object NetworkDiagnostics {
  /** Accept a single host. Explicitly reject command-line options, URLs and whitespace. */
  fun host(input: String): String {
    val raw = input.trim()
    require(raw.isNotEmpty() && raw.length <= 253) { "Enter a hostname or IP address." }
    if (':' in raw) {
      require(raw.matches(Regex("[A-Fa-f0-9:.]+")) && runCatching { InetAddress.getByName(raw) }.isSuccess) {
        "Enter a valid IPv6 address."
      }
      return raw
    }
    val name = IDN.toASCII(raw.removeSuffix("."), IDN.USE_STD3_ASCII_RULES)
    require(name.isNotBlank() && name.split('.').all { it.isNotEmpty() && it.length <= 63 }) { "Enter a valid hostname." }
    if (name.all { it.isDigit() || it == '.' }) {
      require(name.split('.').let { it.size == 4 && it.all { n -> n.toIntOrNull() in 0..255 } }) { "Enter a valid IPv4 address." }
    }
    return name
  }

  fun lookup(network: Network, target: String): String {
    val name = host(target)
    if (':' in name || name.all { it.isDigit() || it == '.' }) {
      val address = InetAddress.getByName(name)
      val reverse = address.canonicalHostName
      return if (reverse == address.hostAddress) "No reverse DNS name returned." else reverse
    }
    return network.getAllByName(name).mapNotNull { it.hostAddress }.distinct().joinToString("\n")
  }

  suspend fun ping(network: Network, target: String): String = runInterruptible(Dispatchers.IO) {
    val ip = network.getAllByName(host(target)).firstOrNull() ?: error("No IP address returned.")
    val binary = if (ip is Inet6Address) "/system/bin/ping6" else "/system/bin/ping"
    val proc = ProcessBuilder(binary, "-n", "-c", "3", "-W", "2", "-w", "7", ip.hostAddress)
      .redirectErrorStream(true).start()
    try {
      if (!proc.waitFor(9, TimeUnit.SECONDS)) error("Ping timed out.")
      val output = proc.inputStream.bufferedReader().use { it.readText() }.trim()
      output.ifBlank { "No ping reply." }
    } finally {
      proc.destroyForcibly()
    }
  }

  fun checkPort(network: Network, target: String, portText: String): String {
    val port = portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: error("Enter a port from 1 to 65535.")
    val address = network.getAllByName(host(target)).firstOrNull() ?: error("No address returned.")
    val start = System.nanoTime()
    network.socketFactory.createSocket().use { it.connect(InetSocketAddress(address, port), 3000) }
    return "TCP $port responded at ${address.hostAddress} in ${(System.nanoTime() - start) / 1_000_000} ms."
  }

  fun wakePacket(raw: String): ByteArray {
    val mac = raw.trim().replace('-', ':')
    require(mac.matches(Regex("(?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}"))) { "Enter a six-byte MAC address." }
    val bytes = mac.split(':').map { it.toInt(16).toByte() }
    require(bytes.first().toInt() and 1 == 0 && bytes.any { it.toInt() != 0 }) { "Enter an individual device MAC address." }
    return ByteArray(102) { if (it < 6) 0xFF.toByte() else bytes[(it - 6) % 6] }
  }

  fun wake(lan: LanConnection, mac: String): String {
    val data = wakePacket(mac)
    require(lan.subnet.prefixLength in 1..30) { "This subnet has no usable broadcast address." }
    val ip = ReconMerge.ipToLong(lan.subnet.localIp)
    val broadcast = ip or ((1L shl (32 - lan.subnet.prefixLength)) - 1)
    val address = InetAddress.getByAddress(ByteArray(4) { (broadcast ushr (24 - it * 8)).toByte() })
    DatagramSocket().use {
      lan.network.bindSocket(it)
      it.broadcast = true
      it.send(DatagramPacket(data, data.size, address, 9))
    }
    return "Wake packet sent on the local network. Use Ping to check whether the device responds."
  }

  suspend fun speed(network: Network): String = measureSpeed { url -> network.openConnection(url) as HttpURLConnection }

  internal suspend fun measureSpeed(open: (URL) -> HttpURLConnection): String {
    val down = 4 * 1024 * 1024
    val up = 1024 * 1024
    suspend fun transfer(path: String, body: ByteArray?, expectedBytes: Int): Double {
      val conn = open(URL("https://speed.cloudflare.com/$path"))
      return withTimeoutOrNull(25_000) {
        suspendCancellableCoroutine { continuation ->
          continuation.invokeOnCancellation {
            Dispatchers.IO.dispatch(EmptyCoroutineContext) { conn.disconnect() }
          }
          Dispatchers.IO.dispatch(EmptyCoroutineContext) {
            if (continuation.isActive) continuation.resumeWith(runCatching { exchange(conn, body, expectedBytes) })
          }
        }
      } ?: error("Speed test timed out.")
    }
    val download = transfer("__down?bytes=$down", null, down)
    val upload = transfer("__up", Random.nextBytes(up), up)
    return String.format(Locale.getDefault(), "Download %.1f Mbps\nUpload %.1f Mbps", download, upload)
  }

  private fun exchange(conn: HttpURLConnection, body: ByteArray?, expectedBytes: Int): Double {
    conn.connectTimeout = 6_000
    conn.readTimeout = 8_000
    conn.useCaches = false
    conn.instanceFollowRedirects = false
    conn.setRequestProperty("Accept-Encoding", "identity")
    val start = System.nanoTime()
    try {
      if (body != null) {
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        conn.setFixedLengthStreamingMode(body.size)
        conn.outputStream.use { it.write(body) }
      }
      check(conn.responseCode in 200..299) { "Speed server returned HTTP ${conn.responseCode}." }
      if (body == null) conn.inputStream.use { stream ->
        val buffer = ByteArray(32 * 1024)
        var count = 0
        while (count < expectedBytes) {
          val n = stream.read(buffer, 0, minOf(buffer.size, expectedBytes - count))
          if (n < 0) break
          count += n
        }
        check(count == expectedBytes) { "Incomplete test download." }
      }
      return expectedBytes * 8000.0 / (System.nanoTime() - start).coerceAtLeast(1)
    } finally { conn.disconnect() }
  }
}
