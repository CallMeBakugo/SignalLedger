package dev.thomasbuilds.spectre.scanner.ble

import java.nio.ByteBuffer
import java.util.UUID

internal object LedgerBeacon {
  val uuid: UUID = UUID.fromString("37de0071-5b28-49f1-962e-f133982f6d61")

  fun matches(bytes: ByteArray?): Boolean {
    if (bytes == null || bytes.size < 23 || bytes[0] != 2.toByte() || bytes[1] != 21.toByte()) return false
    val marker = ByteBuffer.wrap(bytes, 2, 16)
    return marker.long == uuid.mostSignificantBits && marker.long == uuid.leastSignificantBits
  }
}
