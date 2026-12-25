package dev.thomasbuilds.spectre

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.thomasbuilds.spectre.service.RFMonitorService
import dev.thomasbuilds.spectre.settings.AppTheme
import dev.thomasbuilds.spectre.settings.SettingsRepository
import dev.thomasbuilds.spectre.ui.TrafficScreen
import dev.thomasbuilds.spectre.ui.DashboardScreen
import dev.thomasbuilds.spectre.ui.HelpScreen
import dev.thomasbuilds.spectre.ui.PermissionsScreen
import dev.thomasbuilds.spectre.ui.ReconScreen
import dev.thomasbuilds.spectre.ui.SettingsScreen
import dev.thomasbuilds.spectre.ui.theme.LocalLedgerPalette
import dev.thomasbuilds.spectre.ui.theme.SpectreTheme
import dev.thomasbuilds.spectre.viewmodel.SpectreViewModel

enum class Screen { DASHBOARD, SETTINGS, RECON, HELP, TRAFFIC, WATCH, DRIVE }

class MainActivity : ComponentActivity() {
  private var openWatch by mutableStateOf(false)
  private var openDrive by mutableStateOf(false)
  private var openGlasses by mutableStateOf(false)

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    openDrive = intent.action == RFMonitorService.ACTION_SHOW_DRIVE
    openWatch = intent.action == RFMonitorService.ACTION_SHOW_WATCH
    openGlasses = intent.action == RFMonitorService.ACTION_SHOW_GLASSES
  }

  private val viewModel: SpectreViewModel by viewModels()
  private lateinit var settingsRepository: SettingsRepository

  private val shutdownReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(
        context: Context?,
        intent: Intent?
      ) {
        finishAndRemoveTask()
      }
    }

  override fun onCreate(savedInstanceState: Bundle?) {
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)
    openDrive = savedInstanceState == null && intent.action == RFMonitorService.ACTION_SHOW_DRIVE
    openWatch = savedInstanceState == null && intent.action == RFMonitorService.ACTION_SHOW_WATCH
    openGlasses = savedInstanceState == null && intent.action == RFMonitorService.ACTION_SHOW_GLASSES
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    ContextCompat.registerReceiver(
      this,
      shutdownReceiver,
      IntentFilter(RFMonitorService.ACTION_APP_SHUTDOWN),
      ContextCompat.RECEIVER_NOT_EXPORTED
    )
    settingsRepository = SettingsRepository(applicationContext)
    val versionName =
      runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
      }.getOrDefault("1.0")

    setContent {
      val storedSettings by settingsRepository.settings.collectAsStateWithLifecycle(initialValue = null)
      val settings = storedSettings ?: return@setContent

      // Android draws the next launch screen before DataStore is available.
      LaunchedEffect(settings.theme) {
        splashScreen.setSplashScreenTheme(
          when (settings.theme) {
            AppTheme.HACKERMAN -> R.style.Theme_Spectre
            AppTheme.GREEN -> R.style.Theme_Spectre_Green
            AppTheme.CATPPUCCIN -> R.style.Theme_Spectre_Catppuccin
          }
        )
      }

      SpectreTheme(settings.theme, settings.themeMode) {
        val palette = LocalLedgerPalette.current
        val lightBars = palette.scheme.background.luminance() > 0.5f
        DisposableEffect(lightBars, palette.navigationBar) {
          val transparent = android.graphics.Color.TRANSPARENT
          val status = if (lightBars) SystemBarStyle.light(transparent, transparent) else SystemBarStyle.dark(transparent)
          val navigation = SystemBarStyle.dark(palette.navigationBar.toArgb())
          enableEdgeToEdge(statusBarStyle = status, navigationBarStyle = navigation)
          onDispose { }
        }
        var onboarded by rememberSaveable {
          mutableStateOf(hasEssentialPermissions() || getPreferences(MODE_PRIVATE).getBoolean("onboarded", false))
        }
        var screen by rememberSaveable { mutableStateOf(Screen.DASHBOARD) }

        var glassesRequest by rememberSaveable { mutableIntStateOf(0) }
        LaunchedEffect(openGlasses) {
          if (openGlasses) {
            glassesRequest += 1
            screen = Screen.TRAFFIC
            openGlasses = false
          }
        }

        LaunchedEffect(openDrive) { if (openDrive) { screen = Screen.DRIVE; openDrive = false } }
        LaunchedEffect(openWatch) { if (openWatch) { screen = Screen.WATCH; openWatch = false } }

        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(onboarded) {
          if (!onboarded) return@LaunchedEffect
          lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.locationEnabled.collect {
              viewModel.ensureServiceRunning()
            }
          }
        }

        BackHandler(enabled = onboarded && screen != Screen.DASHBOARD) {
          screen = if (screen == Screen.HELP) Screen.SETTINGS else Screen.DASHBOARD
        }

        when {
          !onboarded -> {
            PermissionsScreen {
              getPreferences(MODE_PRIVATE).edit { putBoolean("onboarded", true) }
              onboarded = true
            }
          }

          screen == Screen.SETTINGS -> {
            SettingsScreen(
              repository = settingsRepository,
              settings = settings,
              appVersion = versionName,
              onBack = { screen = Screen.DASHBOARD },
              onOpenHelp = { screen = Screen.HELP }
            )
          }

          screen == Screen.TRAFFIC -> {
            TrafficScreen(viewModel, glassesRequest, onBack = { screen = Screen.DASHBOARD })
          }

          screen == Screen.WATCH -> {
            dev.thomasbuilds.spectre.ui.WatchScreen(viewModel) { screen = Screen.DASHBOARD }
          }

          screen == Screen.DRIVE -> dev.thomasbuilds.spectre.ui.DriveScreen(viewModel) { screen = Screen.DASHBOARD }

          screen == Screen.RECON -> {
            ReconScreen(
              onBack = { screen = Screen.DASHBOARD }
            )
          }

          screen == Screen.HELP -> {
            HelpScreen(
              onBack = { screen = Screen.SETTINGS }
            )
          }

          else -> {
            DashboardScreen(
              viewModel = viewModel,
              settingsRepository = settingsRepository,
              onOpenSettings = { screen = Screen.SETTINGS },
              onOpenTraffic = { glassesRequest = 0; screen = Screen.TRAFFIC },
              onOpenDrive = { screen = Screen.DRIVE },
              onOpenWatch = { screen = Screen.WATCH },
              onOpenRecon = { screen = Screen.RECON }
            )
          }
        }
      }
    }
  }

  override fun onDestroy() {
    runCatching { unregisterReceiver(shutdownReceiver) }
    super.onDestroy()
  }

  private fun hasEssentialPermissions(): Boolean = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
}
