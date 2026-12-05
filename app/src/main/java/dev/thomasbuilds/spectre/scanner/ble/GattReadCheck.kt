package dev.thomasbuilds.spectre.scanner.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat

/** A single user-selected read. All entry points, including the receiver, run on the main thread. */
@SuppressLint("MissingPermission")
internal class GattReadCheck(private val context: Context, private val handler: Handler,
  private val gatt: BluetoothGatt, private val characteristic: BluetoothGattCharacteristic,
  private val expectPairing: Boolean, private val done: (AccessCheck) -> Unit) {
  private val bonds = mutableListOf<BondPhase>()
  private var listening = false
  private var finished = false
  private var pairingRequest = false
  private val timeout = Runnable { finish(ReadOutcome.TIMEOUT) }
  private val receiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      if (finished) return
      val device = IntentCompat.getParcelableExtra(intent,BluetoothDevice.EXTRA_DEVICE,BluetoothDevice::class.java)
      if (device != gatt.device) return
      when (intent.action) {
        BluetoothDevice.ACTION_BOND_STATE_CHANGED -> observe(intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE,BluetoothDevice.ERROR))
        BluetoothDevice.ACTION_PAIRING_REQUEST -> pairingRequest = true
      }
    }
  }

  private fun observe(state: Int) {
    val phase = when (state) {
      BluetoothDevice.BOND_NONE -> BondPhase.NONE
      BluetoothDevice.BOND_BONDING -> BondPhase.PAIRING
      BluetoothDevice.BOND_BONDED -> BondPhase.BONDED
      else -> BondPhase.UNKNOWN
    }
    if (bonds.lastOrNull() != phase) bonds.add(phase)
  }

  fun start() {
    // The Bluetooth system process sends these protected broadcasts. Only observe the selected peer.
    listening = runCatching {
      val filter = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED).apply { addAction(BluetoothDevice.ACTION_PAIRING_REQUEST) }
      ContextCompat.registerReceiver(context,receiver,filter,
        ContextCompat.RECEIVER_EXPORTED)
    }.isSuccess
    observe(runCatching { gatt.device.bondState }.getOrDefault(BluetoothDevice.ERROR))
    if (runCatching { gatt.readCharacteristic(characteristic) }.getOrDefault(false)) {
      handler.postDelayed(timeout,45_000)
    } else finish(ReadOutcome.REJECTED)
  }

  fun onRead(actual: BluetoothGattCharacteristic, status: Int) {
    if (actual.instanceId == characteristic.instanceId && actual.uuid == characteristic.uuid &&
      actual.service.instanceId == characteristic.service.instanceId && actual.service.uuid == characteristic.service.uuid) {
      finish(ReadOutcome.fromStatus(status),status)
    }
  }

  fun finish(outcome: ReadOutcome, status: Int? = null) {
    if (finished) return
    observe(runCatching { gatt.device.bondState }.getOrDefault(BluetoothDevice.ERROR))
    val result = AccessCheck(expectPairing,outcome,status,bonds.toList(),listening,pairingRequest)
    cancel()
    done(result)
  }

  fun cancel() {
    finished = true
    handler.removeCallbacks(timeout)
    if (listening) context.unregisterReceiver(receiver)
    listening = false
  }
}
