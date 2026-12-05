package dev.thomasbuilds.spectre.scanner.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Immutable
import dev.thomasbuilds.spectre.hasPermission

@Immutable
data class GattCharacteristicInfo(
  val uuid: String,
  val label: String?,
  val properties: List<String>,
  val readValue: String? = null
)

@Immutable
data class GattServiceInfo(
  val uuid: String,
  val label: String?,
  val characteristics: List<GattCharacteristicInfo>
)

@Immutable
sealed class GattInspection {
  data object Idle : GattInspection()

  data object Connecting : GattInspection()

  data object DiscoveringServices : GattInspection()

  data class ReadingValues(
    val done: Int,
    val total: Int
  ) : GattInspection()

  data class Done(
    val services: List<GattServiceInfo>
  ) : GattInspection()

  data class Failed(
    val reason: String
  ) : GattInspection()
}

class GattInspector(
  private val context: Context
) {
  private val manager: BluetoothManager? =
    context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
  private val adapter: BluetoothAdapter? get() = manager?.adapter

  // GATT callbacks arrive on binder threads and only one operation may be in flight at once, so
  // the connect/read/write state machine is serialized onto the main thread through this handler.
  private val mainHandler = Handler(Looper.getMainLooper())

  @Volatile private var gatt: BluetoothGatt? = null

  @Volatile private var session: Session? = null

  @Volatile private var pendingWrite: ((Boolean, String) -> Unit)? = null

  private var readCheck: GattReadCheck? = null

  fun hasPermission(): Boolean = context.hasPermission(Manifest.permission.BLUETOOTH_CONNECT)

  @SuppressLint("MissingPermission")
  fun inspect(
    mac: String,
    liveDevice: BluetoothDevice?,
    discoveryOnly: Boolean = false,
    onLinkClosed: () -> Unit = {},
    callback: (GattInspection) -> Unit
  ) {
    if (!hasPermission()) {
      callback(GattInspection.Failed("BLUETOOTH_CONNECT not granted"))
      return
    }
    val a = adapter
    if (a == null || !a.isEnabled) {
      callback(GattInspection.Failed("Bluetooth is off"))
      return
    }
    if (!BluetoothAdapter.checkBluetoothAddress(mac)) {
      callback(GattInspection.Failed("Invalid MAC"))
      return
    }

    cancel()

    callback(GattInspection.Connecting)
    val s = Session(mac, discoveryOnly, onLinkClosed, callback)
    session = s

    val cb =
      object : BluetoothGattCallback() {
        override fun onConnectionStateChange(
          g: BluetoothGatt,
          status: Int,
          newState: Int
        ) {
          when (newState) {
            BluetoothProfile.STATE_CONNECTED -> {
              mainHandler.post {
                if (s.completed || s.cancelled || gatt !== g) {
                  runCatching { g.close() }
                  if (gatt == g) gatt = null
                  return@post
                }
                s.connected = true
                s.disarmConnectTimeout()
                s.armConnectTimeout()
                s.deliver(GattInspection.DiscoveringServices)
                if (!runCatching { g.discoverServices() }.getOrDefault(false))
                  s.finishWithError(g, "Service discovery did not start")
              }
            }

            BluetoothProfile.STATE_DISCONNECTED -> {
              mainHandler.post {
                if (s.cancelled || session !== s || gatt !== g) {
                  runCatching { g.close() }
                  return@post
                }
                when {
                  s.completed -> {
                    readCheck?.finish(ReadOutcome.DISCONNECTED)
                    val write = pendingWrite
                    pendingWrite = null
                    write?.invoke(false, "Disconnected before write confirmation")
                    s.onLinkClosed()
                    runCatching { g.close() }
                    if (gatt == g) gatt = null
                  }

                  !s.connected &&
                    status != BluetoothGatt.GATT_SUCCESS &&
                    s.connectRetries < MAX_CONNECT_RETRIES -> {
                    s.connectRetries++
                    runCatching { g.close() }
                    if (gatt == g) gatt = null
                    mainHandler.postDelayed({ connect(s) }, RETRY_DELAY_MS)
                  }

                  status != BluetoothGatt.GATT_SUCCESS -> {
                    s.finishWithError(g, "Disconnected (status $status)")
                  }

                  else -> {
                    s.finishWithError(g, "Disconnected before inspection finished")
                  }
                }
              }
            }
          }
        }

        override fun onServicesDiscovered(
          g: BluetoothGatt,
          status: Int
        ) {
          mainHandler.post {
            if (s.completed || s.cancelled || gatt !== g) return@post
            if (status != BluetoothGatt.GATT_SUCCESS) {
              s.finishWithError(g, "Service discovery failed (status $status)")
              return@post
            }
            s.bind(g.services)
            s.disarmConnectTimeout()
            if (s.discoveryOnly) s.deliverDone() else s.startReading()
          }
        }

        override fun onCharacteristicRead(
          g: BluetoothGatt,
          characteristic: BluetoothGattCharacteristic,
          value: ByteArray,
          status: Int
        ) {
          mainHandler.post {
            if (!s.cancelled && gatt === g) {
              if (s.discoveryOnly) readCheck?.onRead(characteristic,status) else s.onRead(characteristic,value,status)
            }
          }
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicRead(
          g: BluetoothGatt,
          characteristic: BluetoothGattCharacteristic,
          status: Int
        ) {
          val value = characteristic.value ?: ByteArray(0)
          mainHandler.post {
            if (!s.cancelled && gatt === g) {
              if (s.discoveryOnly) readCheck?.onRead(characteristic,status) else s.onRead(characteristic,value,status)
            }
          }
        }

        override fun onServiceChanged(gatt: BluetoothGatt) {
          mainHandler.post {
            if (!s.cancelled && this@GattInspector.gatt === gatt) {
              readCheck?.finish(ReadOutcome.DISCONNECTED)
              val write = pendingWrite
              cancel()
              write?.invoke(false, "Service table changed before write confirmation")
              callback(GattInspection.Failed("Service table changed. Discover services again."))
              onLinkClosed()
            }
          }
        }

        override fun onCharacteristicWrite(
          g: BluetoothGatt,
          characteristic: BluetoothGattCharacteristic,
          status: Int
        ) {
          val uuid = characteristic.uuid
          mainHandler.post {
            if (s.cancelled || gatt !== g) return@post
            val cb = pendingWrite
            pendingWrite = null
            val ok = status == BluetoothGatt.GATT_SUCCESS
            val msg = if (ok) "Wrote $uuid" else "Write failed (status $status)"
            cb?.invoke(ok, msg)
          }
        }
      }

    s.callbackObj = cb

    // Prefer the scan's live device: it carries the peer's real LE address type, so random
    // MACs connect instead of 133-ing (getRemoteDevice would assume a public address).
    val target = liveDevice ?: runCatching { a.getRemoteDevice(mac) }.getOrNull()
    if (target == null) {
      s.finishWithError(null, "Invalid MAC")
      return
    }
    s.target = target
    s.autoConnect = liveDevice == null
    s.armConnectTimeout()
    mainHandler.post { connect(s) }
  }

  @SuppressLint("MissingPermission")
  @Suppress("DEPRECATION")
  private fun connect(s: Session) {
    if (s.cancelled || s.completed) return
    val g =
      runCatching {
        s.target.connectGatt(
          context,
          s.autoConnect,
          s.callbackObj,
          BluetoothDevice.TRANSPORT_LE
        )
      }.getOrNull()
    if (g == null) {
      s.finishWithError(null, "connectGatt returned null")
      return
    }
    gatt = g
  }

  @SuppressLint("MissingPermission")
  fun cancel() {
    readCheck?.cancel()
    readCheck = null
    session?.cancelled = true
    pendingWrite = null
    mainHandler.removeCallbacksAndMessages(null)
    runCatching {
      gatt?.disconnect()
      gatt?.close()
    }
    gatt = null
    session = null
  }

  internal fun checkAccess(serviceIndex: Int, characteristicIndex: Int, expectPairing: Boolean,
    result: (AccessCheck) -> Unit) {
    val s = session
    val link = gatt
    val selected = s?.characteristic(serviceIndex,characteristicIndex)
    if (link == null || selected == null || !s.discoveryOnly || !s.completed || !hasPermission() ||
      readCheck != null || selected.properties and BluetoothGattCharacteristic.PROPERTY_READ == 0) {
      result(AccessCheck(expectPairing,ReadOutcome.REJECTED,null,listOf(BondPhase.UNKNOWN),false))
      return
    }
    val check = GattReadCheck(context,mainHandler,link,selected,expectPairing) { observation ->
      readCheck = null
      if (observation.outcome == ReadOutcome.TIMEOUT) {
        // Android may still deliver the original response. Use a fresh connection for the next check.
        cancel()
        s.onLinkClosed()
      }
      result(observation)
    }
    readCheck = check
    check.start()
  }

  @SuppressLint("MissingPermission")
  fun write(
    serviceUuid: String,
    charUuid: String,
    value: ByteArray,
    withResponse: Boolean,
    onResult: (Boolean, String) -> Unit
  ) {
    if (!hasPermission()) {
      onResult(false, "BLUETOOTH_CONNECT not granted")
      return
    }
    val g = gatt
    if (g == null) {
      onResult(false, "Not connected. Inspect GATT first.")
      return
    }
    if (pendingWrite != null) {
      onResult(false, "Waiting for the previous write")
      return
    }
    val matches = g.services.filter { it.uuid.toString().equals(serviceUuid, ignoreCase = true) }
      .flatMap { it.characteristics }.filter { it.uuid.toString().equals(charUuid, ignoreCase = true) }
    val characteristic = matches.singleOrNull()
    if (characteristic == null) {
      onResult(false, if (matches.isEmpty()) "Characteristic not found" else "Multiple characteristics share this UUID")
      return
    }
    val writeType =
      if (withResponse) {
        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
      } else {
        BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
      }
    pendingWrite = onResult
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val code =
        runCatching { g.writeCharacteristic(characteristic, value, writeType) }
          .getOrElse {
            pendingWrite = null
            onResult(false, "Write threw: ${it.message}")
            return
          }
      if (code != BluetoothStatusCodes.SUCCESS) {
        pendingWrite = null
        onResult(false, "Write rejected (code $code)")
        return
      }
    } else {
      @Suppress("DEPRECATION")
      val ok =
        runCatching {
          characteristic.writeType = writeType
          characteristic.value = value
          g.writeCharacteristic(characteristic)
        }.getOrElse {
          pendingWrite = null
          onResult(false, "Write threw: ${it.message}")
          return
        }
      if (!ok) {
        pendingWrite = null
        onResult(false, "Write rejected")
        return
      }
    }
    mainHandler.postDelayed({
      if (pendingWrite === onResult) {
        pendingWrite = null
        val previous = session
        cancel()
        previous?.onLinkClosed()
        onResult(false, "Write unconfirmed. Re-inspect to reconnect.")
      }
    }, WRITE_TIMEOUT_MS)
  }

  private inner class Session(
    val mac: String,
    val discoveryOnly: Boolean,
    val onLinkClosed: () -> Unit,
    val callback: (GattInspection) -> Unit
  ) {
    @Volatile var completed: Boolean = false

    @Volatile var cancelled: Boolean = false

    @Volatile var connected: Boolean = false
    var connectRetries: Int = 0
    var autoConnect: Boolean = false
    lateinit var target: BluetoothDevice
    lateinit var callbackObj: BluetoothGattCallback
    private var connectTimeoutToken: Runnable? = null
    private var services: List<BluetoothGattService> = emptyList()
    private val queue = ArrayDeque<BluetoothGattCharacteristic>()

    // Keyed by instance (identity), so same-UUID characteristics keep distinct values.
    private val values = mutableMapOf<BluetoothGattCharacteristic, String>()
    private var totalReads = 0
    private val doneReads get() = totalReads - queue.size
    private var timeoutToken: Runnable? = null

    fun bind(svcs: List<BluetoothGattService>) {
      services = svcs.toList()
      if (discoveryOnly) return
      svcs.forEach { svc ->
        svc.characteristics.forEach { ch ->
          if (ch.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) {
            queue.addLast(ch)
          }
        }
      }
      totalReads = queue.size
    }

    fun characteristic(serviceIndex: Int, charIndex: Int) =
      services.getOrNull(serviceIndex)?.characteristics?.getOrNull(charIndex)

    fun startReading() {
      deliver(GattInspection.ReadingValues(0, totalReads))
      readNext()
    }

    @SuppressLint("MissingPermission")
    private fun readNext() {
      if (cancelled || completed) return
      val next = queue.firstOrNull()
      val g = gatt
      if (next == null || g == null) {
        deliverDone()
        return
      }
      val ok = runCatching { g.readCharacteristic(next) }.getOrDefault(false)
      if (!ok) {
        queue.removeFirst()
        mainHandler.post { readNext() }
        return
      }
      armTimeout(next)
    }

    fun onRead(
      characteristic: BluetoothGattCharacteristic,
      value: ByteArray,
      status: Int
    ) {
      if (cancelled || completed) return
      val expected = queue.firstOrNull() ?: return
      // A late response for an already-timed-out read must not disarm the in-flight read's timeout.
      if (expected !== characteristic && (expected.uuid != characteristic.uuid ||
          expected.instanceId != characteristic.instanceId || expected.service.uuid != characteristic.service.uuid ||
          expected.service.instanceId != characteristic.service.instanceId)) return
      disarmTimeout()
      queue.removeFirst()
      if (status == BluetoothGatt.GATT_SUCCESS) {
        values[expected] =
          runCatching { GattValueDecoder.decode(characteristic.uuid.toString(), value) }
            .getOrElse { bytesToHex(value) }
      }
      deliver(GattInspection.ReadingValues(doneReads, totalReads))
      mainHandler.post { readNext() }
    }

    private fun armTimeout(characteristic: BluetoothGattCharacteristic) {
      disarmTimeout()
      val token =
        Runnable {
          if (completed || cancelled) return@Runnable
          if (queue.firstOrNull() === characteristic) {
            queue.removeFirst()
            deliver(GattInspection.ReadingValues(doneReads, totalReads))
            readNext()
          }
        }
      timeoutToken = token
      mainHandler.postDelayed(token, READ_TIMEOUT_MS)
    }

    private fun disarmTimeout() {
      timeoutToken?.let { mainHandler.removeCallbacks(it) }
      timeoutToken = null
    }

    fun armConnectTimeout() {
      val token =
        Runnable {
          if (completed || cancelled) return@Runnable
          finishWithError(gatt, if (connected) "Service discovery timed out" else "Connect timed out")
        }
      connectTimeoutToken = token
      mainHandler.postDelayed(token, CONNECT_TIMEOUT_MS)
    }

    fun disarmConnectTimeout() {
      connectTimeoutToken?.let { mainHandler.removeCallbacks(it) }
      connectTimeoutToken = null
    }

    fun deliverDone() {
      if (completed) return
      completed = true
      disarmTimeout()
      disarmConnectTimeout()
      val infos = services.map { it.toInfo(values) }
      deliver(GattInspection.Done(infos))
    }

    fun finishWithError(
      g: BluetoothGatt?,
      reason: String
    ) {
      if (completed) return
      completed = true
      disarmTimeout()
      disarmConnectTimeout()
      deliver(GattInspection.Failed(reason))
      detach(g)
    }

    @SuppressLint("MissingPermission")
    private fun detach(g: BluetoothGatt?) {
      runCatching {
        g?.disconnect()
        g?.close()
      }
      if (gatt == g) gatt = null
      if (session === this) session = null
    }

    fun deliver(state: GattInspection) {
      if (Looper.myLooper() == Looper.getMainLooper()) {
        callback(state)
      } else {
        mainHandler.post { callback(state) }
      }
    }
  }

  private fun BluetoothGattService.toInfo(values: Map<BluetoothGattCharacteristic, String>): GattServiceInfo =
    GattServiceInfo(
      uuid = uuid.toString(),
      label = KnownGattUuids.serviceName(uuid.toString()),
      characteristics = characteristics.map { it.toInfo(values) }
    )

  private fun BluetoothGattCharacteristic.toInfo(values: Map<BluetoothGattCharacteristic, String>): GattCharacteristicInfo {
    val props =
      buildList {
        val p = properties
        if (p and BluetoothGattCharacteristic.PROPERTY_BROADCAST != 0) add("broadcast")
        if (p and BluetoothGattCharacteristic.PROPERTY_READ != 0) add("read")
        if (p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) add("write-no-resp")
        if (p and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) add("write")
        if (p and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) add("notify")
        if (p and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) add("indicate")
        if (p and BluetoothGattCharacteristic.PROPERTY_SIGNED_WRITE != 0) add("signed-write")
        if (p and BluetoothGattCharacteristic.PROPERTY_EXTENDED_PROPS != 0) add("extended")
      }
    return GattCharacteristicInfo(
      uuid = uuid.toString(),
      label = KnownGattUuids.characteristicName(uuid.toString()),
      properties = props,
      readValue = values[this]
    )
  }

  private companion object {
    const val READ_TIMEOUT_MS = 3_000L
    const val WRITE_TIMEOUT_MS = 4_000L
    const val CONNECT_TIMEOUT_MS = 12_000L
    const val RETRY_DELAY_MS = 600L
    const val MAX_CONNECT_RETRIES = 2
  }
}
