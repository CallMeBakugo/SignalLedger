package dev.thomasbuilds.spectre.drive

import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.UUID
import org.json.JSONObject

internal object DriveUpload {
  fun send(site: UploadSite, user: String, key: String, writeCsv: (OutputStream) -> Unit,
           open: (URL) -> HttpURLConnection): String {
    require(key.isNotBlank() && key.none { it.isISOControl() })
    val wigle = site == UploadSite.WIGLE
    require(!wigle || user.isNotBlank() && ':' !in user && user.none { it.isISOControl() })
    val url = if (wigle) "https://api.wigle.net/api/v2/file/upload" else "https://wardrift.net/v1/ingest/signals"
    val filename = "${UUID.randomUUID()}.csv"
    val boundary = UUID.randomUUID().toString()
    val prefix = if (wigle) "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$filename\"\r\nContent-Type: text/csv\r\n\r\n" else ""
    val suffix = if (wigle) "\r\n--$boundary--\r\n" else ""
    var size = 0L
    writeCsv(object : OutputStream() {
      override fun write(b: Int) { size++ }
      override fun write(b: ByteArray, off: Int, len: Int) { size += len }
    })
    val conn = open(URL(url))
    try {
      conn.instanceFollowRedirects = false
      conn.connectTimeout = 15_000
      conn.readTimeout = 40_000
      conn.requestMethod = "POST"
      conn.doOutput = true
      if (wigle) {
        val auth = Base64.getEncoder().encodeToString("$user:$key".toByteArray())
        conn.setRequestProperty("Authorization","Basic $auth")
        conn.setRequestProperty("Content-Type","multipart/form-data; boundary=$boundary")
      } else {
        conn.setRequestProperty("X-API-Key",key)
        conn.setRequestProperty("X-File-Name",filename)
        conn.setRequestProperty("Content-Type","text/csv")
      }
      conn.setFixedLengthStreamingMode(size + prefix.length + suffix.length)
      conn.outputStream.use { out ->
        out.write(prefix.toByteArray())
        writeCsv(out)
        out.write(suffix.toByteArray())
      }
      val code = conn.responseCode
      if (code !in 200..299) return if (code in 400..499) "HTTP $code" else "Outcome unknown (HTTP $code)"
      val receipt = conn.inputStream.bufferedReader().use { reader ->
        val chars = CharArray(8192)
        val body = StringBuilder()
        while (body.length <= 65536) {
          val n = reader.read(chars)
          if (n < 0) break
          body.append(chars,0,n)
        }
        check(body.length <= 65536)
        JSONObject(body.toString())
      }
      val accepted = if (wigle) receipt.optBoolean("success") else receipt.optBoolean("accepted") || receipt.optBoolean("duplicate")
      return if (accepted) "Accepted" else "No acceptance receipt"
    } finally { conn.disconnect() }
  }
}
