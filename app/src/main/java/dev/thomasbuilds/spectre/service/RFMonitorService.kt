package dev.thomasbuilds.spectre.service

import androidx.core.content.edit
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import dev.thomasbuilds.spectre.analysis.TrafficEvent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.thomasbuilds.spectre.MainActivity
import dev.thomasbuilds.spectre.R
import dev.thomasbuilds.spectre.analysis.ExposureCalculator
import dev.thomasbuilds.spectre.model.ScanState
import dev.thomasbuilds.spectre.scanner.OuiLookup
import dev.thomasbuilds.spectre.scanner.ble.BluetoothScanner
import dev.thomasbuilds.spectre.scanner.ble.CompanyIdLookup
import dev.thomasbuilds.spectre.scanner.cellular.CellularScanner
import dev.thomasbuilds.spectre.scanner.gnss.GnssScanner
import dev.thomasbuilds.spectre.scanner.wifi.WifiScanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

class RFMonitorService : Service() {
  inner class LocalBinder : Binder() {
    fun service(): RFMonitorService = this@RFMonitorService
  }

  private val binder = LocalBinder()
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  private lateinit var cellularScanner: CellularScanner
  private lateinit var wifiScanner: WifiScanner
  private lateinit var bluetoothScanner: BluetoothScanner
  private lateinit var gnssScanner: GnssScanner

  private val drives by lazy { dev.thomasbuilds.spectre.drive.DriveStore.get(this) }
  internal fun toggleDrive(start: Boolean) {
    if (start) {
      check(startedForeground && wifiScanner.status() == dev.thomasbuilds.spectre.model.ScannerStatus.OK &&
        monitoringNotifications().allowsTrip) { "Enable Wi-Fi, precise location, and RF environment monitor notifications, then try again." }
      drives.start()
    } else drives.stop()
    watch.setTrip(drives.active)
    updateSurveyMode()
    refreshNotification()
  }
  internal fun currentFix() = gnssScanner.currentFix()
  internal lateinit var watch: BackgroundWatch
    private set
  private val watchPrefs by lazy { getSharedPreferences("watch_mode", MODE_PRIVATE) }
  private val cellular = ScanSession()
  private val bluetooth = ScanSession()
  private val tripSensors = ScanSession()
  private var lastWatchNotice = -120_000L

  private fun monitoringNotifications(): MonitoringNotifications {
    val manager = notifications
    return MonitoringNotifications(
      manager.areNotificationsEnabled(),
      manager.getNotificationChannel(CHANNEL_ID_VISIBLE)?.importance,
      manager.getNotificationChannel(WATCH_CHANNEL)?.importance
    )
  }

  private fun canWatch(): Boolean =
    startedForeground && bluetoothScanner.status() == dev.thomasbuilds.spectre.model.ScannerStatus.OK &&
      monitoringNotifications().allowsWatch

  private fun checkActiveNotifications() {
    if (!watch.state.value.active && drives.active == null) return
    val allowed = monitoringNotifications()
    if (watch.state.value.active && !allowed.allowsWatch) setWatch(false, false)
    if (drives.active != null && !allowed.allowsTrip) {
      toggleDrive(false)
      drives.message.value = "Recording stopped because ongoing notifications are disabled."
    }
  }

  private val notificationSettingsReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      checkActiveNotifications()
    }
  }

  internal fun setWatch(glasses: Boolean, patterns: Boolean): Boolean {
    if ((glasses || patterns) && !canWatch()) return false
    watch.configure(glasses, patterns)
    watchPrefs.edit { putBoolean("glasses", glasses).putBoolean("patterns", patterns) }
    if (!watch.state.value.active) notifications.cancel(WATCH_ALERT_ID)
    if (glasses) notifications.cancel(GLASSES_NOTIFICATION)
    updateSurveyMode()
    refreshNotification()
    return true
  }

  internal fun clearWatchHistory() {
    watch.clear()
    notifications.cancel(WATCH_ALERT_ID)
  }

  private fun screenIntent(action: String, request: Int) = PendingIntent.getActivity(this, request,
    Intent(this, MainActivity::class.java).setAction(action)
      .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)

  private fun notifyWatch(alert: WatchAlert) {
    val now = SystemClock.elapsedRealtime()
    val quiet = now - lastWatchNotice < 120_000
    val n = NotificationCompat.Builder(this, WATCH_CHANNEL)
      .setSmallIcon(R.drawable.ic_notification).setContentTitle(alert.kind.title)
      .setContentText("Tap to review the observations in Background watch.")
      .setAutoCancel(true).setSilent(quiet).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setContentIntent(screenIntent(ACTION_SHOW_WATCH, 3)).build()
    try { notifications.notify(WATCH_ALERT_ID, n); if (!quiet) lastWatchNotice = now } catch (_: SecurityException) {}
  }

  val glassesAlertsEnabled = MutableStateFlow(false)
  private var lastGlassesAlert: Long? = null
  private val notifications get() = getSystemService(NotificationManager::class.java)

  @Synchronized fun setGlassesAlerts(enabled: Boolean): Boolean {
    if (enabled && (!notifications.areNotificationsEnabled() ||
        notifications.getNotificationChannel(GLASSES_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE)) return false
    glassesAlertsEnabled.value = enabled
    if (!enabled) notifications.cancel(GLASSES_NOTIFICATION)
    return true
  }

  @Synchronized private fun notifyGlasses(event: TrafficEvent) {
    if (!glassesAlertsEnabled.value || watch.state.value.glasses) return
    val now = SystemClock.elapsedRealtime()
    if (now - event.lastSeen > 10_000 || lastGlassesAlert?.let { now - it < 60_000 } == true) return
    val intent = Intent(this, MainActivity::class.java).setAction(ACTION_SHOW_GLASSES)
      .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    val notification = NotificationCompat.Builder(this, GLASSES_CHANNEL)
      .setSmallIcon(R.drawable.ic_notification)
      .setContentTitle("Possible smart glasses")
      .setContentText("Nearby Bluetooth evidence matched. Tap to review the sighting.")
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setAutoCancel(true)
      .setContentIntent(PendingIntent.getActivity(this, 2, intent, PendingIntent.FLAG_IMMUTABLE))
      .build()
    try {
      notifications.notify(GLASSES_NOTIFICATION, notification)
      lastGlassesAlert = now
    } catch (_: SecurityException) {
      glassesAlertsEnabled.value = false
    }
  }

  val traffic get() = bluetoothScanner.traffic
  fun clearTraffic() = bluetoothScanner.clearTraffic()

  fun bleRemoteDevice(mac: String): BluetoothDevice? = if (::bluetoothScanner.isInitialized) bluetoothScanner.remoteDevice(mac) else null

  private val _state = MutableStateFlow(ScanState.Loading)
  val state: StateFlow<ScanState> get() = _state

  @Volatile private var isAppForeground: Boolean = false

  @Volatile private var isLocationEnabled: Boolean = true

  private val activeTransport = MutableStateFlow<DataTransport?>(null)
  private var defaultNetworkCallback: ConnectivityManager.NetworkCallback? = null

  private val lifecycleObserver =
    object : DefaultLifecycleObserver {
      override fun onStart(owner: LifecycleOwner) {
        isAppForeground = true
        checkActiveNotifications()
        updateSurveyMode()
        refreshNotification()
      }

      override fun onStop(owner: LifecycleOwner) {
        isAppForeground = false
        checkActiveNotifications()
        updateSurveyMode()
        refreshNotification()
      }
    }

  private var combineJob: Job? = null
  private var notificationJob: Job? = null
  private var locationModeReceiver: BroadcastReceiver? = null

  @Volatile private var startedForeground = false

  override fun onCreate() {
    super.onCreate()
    val oui = OuiLookup(this)
    val companyIds = CompanyIdLookup(this)
    cellularScanner = CellularScanner(this)
    wifiScanner = WifiScanner(this, oui) { results ->
      if (drives.active != null) {
        drives.observe(results, gnssScanner.currentFix())
        if (drives.active != null) refreshNotification()
        if (drives.active == null) android.os.Handler(mainLooper).post {
          watch.setTrip(drives.active)
          updateSurveyMode()
          refreshNotification()
        }
      }
    }
    watch = BackgroundWatch(this, ::notifyWatch)
    bluetoothScanner = BluetoothScanner(this, oui, companyIds, ::notifyGlasses, watch::observe)
    gnssScanner = GnssScanner(this)

    createNotificationChannel()
    ContextCompat.registerReceiver(
      this,
      notificationSettingsReceiver,
      IntentFilter(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED).apply {
        addAction(NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED)
      },
      ContextCompat.RECEIVER_NOT_EXPORTED
    )
    scope.launch {
      bluetoothScanner.scanProblem.collect { problem ->
        if (problem != null) watch.interrupt()
        if (watch.state.value.active) refreshNotification()
      }
    }
    scope.launch {
      while (true) {
        kotlinx.coroutines.delay(60_000)
        watch.maintain()
        kotlinx.coroutines.withContext(Dispatchers.Main) { checkActiveNotifications() }
      }
    }
    isAppForeground =
      ProcessLifecycleOwner
        .get()
        .lifecycle.currentState
        .isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
    ProcessLifecycleOwner.get().lifecycle.addObserver(lifecycleObserver)
    isLocationEnabled =
      (getSystemService(Context.LOCATION_SERVICE) as? LocationManager)
        ?.isLocationEnabled == true
    registerLocationModeReceiver()
    registerDefaultNetworkCallback()
  }

  private fun registerDefaultNetworkCallback() {
    val cm = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
    activeTransport.value = computeActiveTransport(cm)
    val callback =
      object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(
          network: Network,
          caps: NetworkCapabilities
        ) {
          activeTransport.value = resolveTransport(cm, caps)
        }

        override fun onLost(network: Network) {
          activeTransport.value = null
        }
      }
    runCatching { cm.registerDefaultNetworkCallback(callback) }
      .onSuccess { defaultNetworkCallback = callback }
  }

  private fun computeActiveTransport(cm: ConnectivityManager): DataTransport? {
    val active = cm.activeNetwork ?: return null
    val caps = cm.getNetworkCapabilities(active) ?: return null
    return resolveTransport(cm, caps)
  }

  private fun resolveTransport(
    cm: ConnectivityManager,
    caps: NetworkCapabilities
  ): DataTransport {
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return DataTransport.WIFI
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return DataTransport.CELLULAR
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
      @Suppress("DEPRECATION")
      for (n in cm.allNetworks) {
        val nc = cm.getNetworkCapabilities(n) ?: continue
        if (nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
        if (!nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
        if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return DataTransport.WIFI
        if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return DataTransport.CELLULAR
      }
    }
    return DataTransport.OTHER
  }

  private fun registerLocationModeReceiver() {
    val receiver =
      object : BroadcastReceiver() {
        override fun onReceive(
          context: Context?,
          intent: Intent?
        ) {
          val lm = context?.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
          isLocationEnabled = lm?.isLocationEnabled == true
          refreshNotification()
        }
      }
    ContextCompat.registerReceiver(
      this,
      receiver,
      IntentFilter(LocationManager.MODE_CHANGED_ACTION),
      ContextCompat.RECEIVER_NOT_EXPORTED
    )
    locationModeReceiver = receiver
  }

  override fun onStartCommand(
    intent: Intent?,
    flags: Int,
    startId: Int
  ): Int {
    if (intent?.action == ACTION_STOP_DRIVE) toggleDrive(false)
    if (intent?.action == ACTION_SHUTDOWN) {
      drives.stop()
      watchPrefs.edit { clear() }
      watch.configure(false, false)
      notifications.cancel(WATCH_ALERT_ID)
      sendBroadcast(Intent(ACTION_APP_SHUTDOWN).setPackage(packageName))
      stopSelf()
      return START_NOT_STICKY
    }
    if (!startedForeground) {
      startedForeground = startInForeground()
      if (!startedForeground) {
        stopSelf(startId)
        return START_NOT_STICKY
      }
    }
    if (!watch.state.value.active) {
      val glasses = watchPrefs.getBoolean("glasses", false)
      val patterns = watchPrefs.getBoolean("patterns", false)
      if (glasses || patterns) setWatch(glasses, patterns)
    }
    ensureScanning()
    return if (watch.state.value.active) START_STICKY else START_NOT_STICKY
  }

  override fun onBind(intent: Intent?): IBinder {
    return binder
  }

  override fun onUnbind(intent: Intent?): Boolean = true

  override fun onDestroy() {
    unregisterReceiver(notificationSettingsReceiver)
    drives.stop()
    combineJob?.cancel()
    notificationJob?.cancel()
    locationModeReceiver?.let { receiver ->
      runCatching { unregisterReceiver(receiver) }
    }
    locationModeReceiver = null
    defaultNetworkCallback?.let { callback ->
      val cm = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager
      runCatching { cm?.unregisterNetworkCallback(callback) }
    }
    defaultNetworkCallback = null
    runCatching {
      ProcessLifecycleOwner.get().lifecycle.removeObserver(lifecycleObserver)
    }
    watch.configure(false, false)
    scope.cancel()
    setGlassesAlerts(false)
    bluetoothScanner.stop()
    gnssScanner.stop()
    wifiScanner.stop()
    cellularScanner.stop()
    super.onDestroy()
  }

  @OptIn(FlowPreview::class)
  private fun ensureScanning() {
    if (combineJob?.isActive == true) return

    updateSurveyMode(force = true)

    val composed =
      combine(
        cellularScanner.state,
        wifiScanner.state,
        bluetoothScanner.state,
        gnssScanner.state,
        activeTransport
      ) { cell, wifi, bt, gnss, active ->
        // A registered cell or associated AP is only the live data connection when it matches
        // the active transport, so clear isConnected on the standby radio (e.g. cellular while
        // connected over Wi-Fi).
        val cellSignals =
          if (active == DataTransport.CELLULAR) {
            cell.signals
          } else {
            cell.signals.map { if (it.isConnected) it.copy(isConnected = false) else it }
          }
        val wifiSignals =
          if (active == DataTransport.WIFI) {
            wifi.signals
          } else {
            wifi.signals.map { if (it.isConnected) it.copy(isConnected = false) else it }
          }
        val totalDbm =
          ExposureCalculator.totalExposureDbm(
            cellSignals,
            wifiSignals.filterNot { it.isStale },
            bt.signals.filterNot { it.isStale }
          )
        ScanState(
          cellular = cellSignals,
          wifi = wifiSignals,
          bluetooth = bt.signals,
          gnss = gnss.signals,
          totalDbm = totalDbm,
          cellularStatus = cell.status,
          wifiStatus = wifi.status,
          bluetoothStatus = bt.status,
          gnssStatus = gnss.status,
          cellularConnection = cell.connectionLabel,
          wifiScanThrottlingOn = wifi.scanThrottlingOn,
          cellularReady = cell.ready,
          wifiReady = wifi.ready,
          bluetoothReady = bt.ready,
          gnssReady = gnss.ready
        )
      }.distinctUntilChanged()

    combineJob =
      scope.launch {
        composed.collect { _state.value = it }
      }

    notificationJob =
      scope.launch {
        _state
          .map { if (it.totalScoreUsable) it.totalDbm.toInt() else null }
          .distinctUntilChanged()
          .sample(NOTIFICATION_THROTTLE_MS)
          .collect { refreshNotification() }
      }
  }

  // Cancel the retry and heartbeat jobs as well as unregistering platform callbacks.
  private inner class ScanSession {
    private var job: Job? = null

    fun update(enabled: Boolean, start: (CoroutineScope) -> Unit, stop: () -> Unit) {
      if (enabled == (job != null)) return
      if (enabled) {
        val child = SupervisorJob(scope.coroutineContext[Job])
        job = child
        start(CoroutineScope(scope.coroutineContext + child))
      } else {
        job?.cancel()
        job = null
        stop()
      }
    }
  }

  private fun updateSurveyMode(force: Boolean = false) {
    if (!force && combineJob == null) return
    val watching = watch.state.value.active
    cellular.update(isAppForeground, cellularScanner::start, cellularScanner::stop)
    if (isAppForeground || watching) bluetoothScanner.setWatchScan(!isAppForeground)
    bluetooth.update(isAppForeground || watching, bluetoothScanner::start, bluetoothScanner::stop)

    val needsTripSensors = isAppForeground || drives.active != null
    wifiScanner.surveyEnabled = isAppForeground
    if (needsTripSensors) gnssScanner.setSurveyEnabled(isAppForeground)
    tripSensors.update(needsTripSensors, {
      gnssScanner.start(it)
      wifiScanner.start(it)
    }, {
      gnssScanner.stop()
      wifiScanner.stop()
    })
  }

  private fun createNotificationChannel() {
    val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager

    fun channel(
      id: String,
      importance: Int
    ) = NotificationChannel(id, getString(R.string.notification_channel_name), importance).apply {
      description = getString(R.string.notification_channel_description)
      setShowBadge(false)
      enableLights(false)
      enableVibration(false)
      setSound(null, null)
    }
    nm.createNotificationChannels(
      listOf(
        channel(CHANNEL_ID_QUIET, NotificationManager.IMPORTANCE_MIN),
        channel(CHANNEL_ID_VISIBLE, NotificationManager.IMPORTANCE_DEFAULT),
        NotificationChannel(WATCH_CHANNEL, "Background watch alerts", NotificationManager.IMPORTANCE_DEFAULT),
        NotificationChannel(GLASSES_CHANNEL, "Smart glasses sightings", NotificationManager.IMPORTANCE_DEFAULT)
      )
    )
  }

  private fun buildNotification(): Notification {
    val state = _state.value
    val intent =
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
      }
    val pi =
      PendingIntent.getActivity(
        this,
        0,
        intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
      )
    val dbmInt = state.totalDbm.toInt()
    val dbmText = if (dbmInt > 0) "+$dbmInt dBm" else "$dbmInt dBm"
    val title =
      when {
        !isAppForeground -> "Radio survey paused"
        !isLocationEnabled -> "RF exposure: unavailable"
        !state.totalScoreUsable -> "RF exposure: measuring…"
        else -> "RF exposure: $dbmText"
      }
    val shutdownPi =
      PendingIntent.getService(
        this,
        1,
        Intent(this, RFMonitorService::class.java).setAction(ACTION_SHUTDOWN),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
      )
    if (drives.active != null) {
      val stop = PendingIntent.getService(this, 6, Intent(this, RFMonitorService::class.java).setAction(ACTION_STOP_DRIVE), PendingIntent.FLAG_IMMUTABLE)
      return NotificationCompat.Builder(this, CHANNEL_ID_VISIBLE).setSmallIcon(R.drawable.ic_notification)
        .setContentTitle("Recording wardrive").apply {
          val saved = drives.health.value.saved
          if (saved > 0) {
            setWhen(System.currentTimeMillis() - (SystemClock.elapsedRealtime()-saved))
            setUsesChronometer(true)
            setShowWhen(true)
            setSubText("Since last save")
          } else setSubText("Waiting for first save")
        }.setContentText(if (watch.state.value.active) "Background watch is also on" else "Wi-Fi observations stay on this phone")
        .setContentIntent(screenIntent(ACTION_SHOW_DRIVE, 7)).setOngoing(true).setSilent(true).addAction(0,"Stop trip",stop).build()
    }
    if (watch.state.value.active) {
      val summary = bluetoothScanner.scanProblem.value ?: listOfNotNull("Smart glasses".takeIf { watch.state.value.glasses },
        "device patterns".takeIf { watch.state.value.patterns }).joinToString(" and ")
      return NotificationCompat.Builder(this, CHANNEL_ID_VISIBLE).setSmallIcon(R.drawable.ic_notification)
        .setContentTitle("Background watch").setContentText(summary).setContentIntent(screenIntent(ACTION_SHOW_WATCH, 3))
        .setOngoing(true).setSilent(true).setShowWhen(false).addAction(0, "Stop monitoring", shutdownPi).build()
    }
    val channelId = if (isAppForeground) CHANNEL_ID_QUIET else CHANNEL_ID_VISIBLE
    return NotificationCompat
      .Builder(this, channelId)
      .setSmallIcon(R.drawable.ic_notification)
      .setContentTitle(title)
      .setContentIntent(pi)
      .setDeleteIntent(shutdownPi)
      .apply {
        // The notification can't be swiped away before Android 13
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          setContentText("Swipe to close app")
        } else {
          addAction(0, "Stop measuring", shutdownPi)
        }
      }.setOngoing(false)
      .setShowWhen(false)
      .setPriority(NotificationCompat.PRIORITY_DEFAULT)
      .setSilent(true)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .build()
  }

  private fun refreshNotification() {
    if (startedForeground) runCatching { notifications.notify(NOTIFICATION_ID, buildNotification()) }
  }

  private fun startInForeground(): Boolean =
    try {
      startForeground(
        NOTIFICATION_ID,
        buildNotification(),
        foregroundServiceType()
      )
      true
    } catch (e: Exception) {
      Log.w(TAG, "startForeground denied: ${e.message}")
      false
    }

  private fun foregroundServiceType(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
    } else {
      ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
    }

  private enum class DataTransport { WIFI, CELLULAR, OTHER }

  companion object {
    private const val TAG = "RFMonitor"

    private const val ACTION_STOP_DRIVE = "org.callmebakugo.signalledger.STOP_DRIVE"
    const val ACTION_SHOW_DRIVE = "org.callmebakugo.signalledger.SHOW_DRIVE"
    const val ACTION_SHOW_WATCH = "org.callmebakugo.signalledger.SHOW_WATCH"
    private const val WATCH_CHANNEL = "background_watch_alerts"
    private const val WATCH_ALERT_ID = 4
    const val ACTION_SHOW_GLASSES = "org.callmebakugo.signalledger.SHOW_GLASSES"
    private const val GLASSES_CHANNEL = "glasses_sightings"
    private const val GLASSES_NOTIFICATION = 2
    const val CHANNEL_ID_QUIET = "spectre_quiet"
    const val CHANNEL_ID_VISIBLE = "spectre_visible"
    const val NOTIFICATION_ID = 1

    const val ACTION_SHUTDOWN = "dev.thomasbuilds.spectre.action.SHUTDOWN"
    const val ACTION_APP_SHUTDOWN = "dev.thomasbuilds.spectre.action.APP_SHUTDOWN"

    private const val NOTIFICATION_THROTTLE_MS = 5_000L
  }
}
