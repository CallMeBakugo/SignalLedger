package dev.thomasbuilds.spectre.viewmodel

import android.Manifest
import android.app.Application
import dev.thomasbuilds.spectre.hasPermission
import dev.thomasbuilds.spectre.analysis.TrafficSnapshot
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.location.LocationManager
import android.os.IBinder
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.thomasbuilds.spectre.model.ScanState
import dev.thomasbuilds.spectre.model.ScannerStatus
import dev.thomasbuilds.spectre.service.RFMonitorService
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

@OptIn(ExperimentalCoroutinesApi::class)
class SpectreViewModel(
  application: Application
) : AndroidViewModel(application) {
  private val lm = application.getSystemService(Context.LOCATION_SERVICE) as LocationManager
  private val boundService = MutableStateFlow<RFMonitorService?>(null)
  private var isBound = false

  val locationEnabled: StateFlow<Boolean> =
    callbackFlow {
      trySend(lm.isLocationEnabled)
      val receiver =
        object : BroadcastReceiver() {
          override fun onReceive(
            context: Context?,
            intent: Intent?
          ) {
            trySend(lm.isLocationEnabled)
          }
        }
      ContextCompat.registerReceiver(
        application,
        receiver,
        IntentFilter(LocationManager.MODE_CHANGED_ACTION),
        ContextCompat.RECEIVER_NOT_EXPORTED
      )
      awaitClose {
        runCatching { application.unregisterReceiver(receiver) }
      }
    }.distinctUntilChanged()
      .stateIn(viewModelScope, SharingStarted.Eagerly, lm.isLocationEnabled)

  private val preciseLocation = MutableStateFlow(application.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION))

  private val locationOffState =
    ScanState(
      cellularStatus = ScannerStatus.LOCATION_OFF,
      wifiStatus = ScannerStatus.LOCATION_OFF,
      bluetoothStatus = ScannerStatus.LOCATION_OFF,
      gnssStatus = ScannerStatus.LOCATION_OFF,
      cellularReady = false,
      wifiReady = false,
      bluetoothReady = false,
      gnssReady = false
    )

  private val permissionMissingState = ScanState.Loading.copy(
    cellularStatus = ScannerStatus.NO_PERMISSION,
    wifiStatus = ScannerStatus.NO_PERMISSION,
    bluetoothStatus = ScannerStatus.NO_PERMISSION,
    gnssStatus = ScannerStatus.NO_PERMISSION
  )

  private val serviceState: Flow<ScanState> =
    boundService.flatMapLatest { it?.state ?: flowOf(ScanState.Loading) }

  val state: StateFlow<ScanState> =
    combine(locationEnabled, preciseLocation, serviceState) { locOn, permitted, srvState ->
      when {
        !locOn -> locationOffState
        !permitted -> permissionMissingState
        else -> srvState
      }
    }.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = if (lm.isLocationEnabled) ScanState.Loading else locationOffState
    )

  private val connection =
    object : ServiceConnection {
      override fun onServiceConnected(
        name: ComponentName?,
        binder: IBinder?
      ) {
        boundService.value = (binder as? RFMonitorService.LocalBinder)?.service()
      }

      override fun onServiceDisconnected(name: ComponentName?) {
        boundService.value = null
      }
    }

  val traffic = boundService.flatMapLatest { it?.traffic ?: flowOf(TrafficSnapshot()) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TrafficSnapshot())

  internal val watchState = boundService.flatMapLatest { it?.watch?.state ?: flowOf(dev.thomasbuilds.spectre.service.WatchState()) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), dev.thomasbuilds.spectre.service.WatchState())

  fun setWatch(glasses: Boolean, patterns: Boolean): Boolean {
    val service = boundService.value ?: return false
    val ok = service.setWatch(glasses, patterns)
    // Deliver the new restart policy to Android with a new start command while the activity is visible.
    if (ok) ensureServiceRunning()
    return ok
  }
  fun unmuteWatch(key: String) { boundService.value?.watch?.unmute(key) }
  fun muteForTrip(key: String, id: Long) { boundService.value?.watch?.muteForTrip(key, id) }
  fun muteForWatch(key: String) { boundService.value?.watch?.muteForWatch(key) }
  fun muteWatch(key: String?) { boundService.value?.watch?.mute(key) }
  internal val driveStore = dev.thomasbuilds.spectre.drive.DriveStore.get(application)
  internal val driveFeedback = MutableStateFlow("")
  internal fun driveTask(action: suspend () -> String) {
    viewModelScope.launch(Dispatchers.IO) {
      driveFeedback.value = try { action() } catch (e: Exception) { e.localizedMessage ?: "Operation failed." }
    }
  }

  internal fun toggleDrive(start: Boolean) {
    val srv = boundService.value ?: error("Waiting for the radio service. Check that Location is enabled.")
    srv.toggleDrive(start)
  }
  internal fun currentFix() = boundService.value?.currentFix()
  fun clearWatch() { boundService.value?.clearWatchHistory() }

  val glassesAlerts = boundService.flatMapLatest { it?.glassesAlertsEnabled ?: flowOf(false) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

  fun setGlassesAlerts(enabled: Boolean) = boundService.value?.setGlassesAlerts(enabled) == true

  fun clearTraffic() = boundService.value?.clearTraffic()

  fun bleRemoteDevice(mac: String): BluetoothDevice? = boundService.value?.bleRemoteDevice(mac)

  fun ensureServiceRunning() {
    val ctx = getApplication<Application>()
    val intent = Intent(ctx, RFMonitorService::class.java)
    preciseLocation.value = ctx.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
    if (lm.isLocationEnabled && preciseLocation.value) runCatching { ctx.startForegroundService(intent) }
    if (!isBound) {
      isBound = ctx.bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }
  }

  override fun onCleared() {
    if (isBound) {
      runCatching { getApplication<Application>().unbindService(connection) }
      isBound = false
    }
    boundService.value = null
  }
}
