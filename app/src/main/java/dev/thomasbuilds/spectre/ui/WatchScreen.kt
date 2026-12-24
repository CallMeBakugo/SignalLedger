package dev.thomasbuilds.spectre.ui

import androidx.core.content.edit
import android.content.Intent
import androidx.core.net.toUri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.thomasbuilds.spectre.rememberNotificationPermission
import dev.thomasbuilds.spectre.viewmodel.SpectreViewModel
import java.text.DateFormat
import java.util.Date

@Composable
internal fun WatchScreen(vm: SpectreViewModel, back: () -> Unit) {
  val watch by vm.watchState.collectAsStateWithLifecycle()
  val radio by vm.state.collectAsStateWithLifecycle()
  val ctx = LocalContext.current
  val choices = remember(ctx) { ctx.getSharedPreferences("watch_choices", android.content.Context.MODE_PRIVATE) }
  var glasses by rememberSaveable { mutableStateOf(choices.getBoolean("glasses", true)) }
  var patterns by rememberSaveable { mutableStateOf(choices.getBoolean("patterns", true)) }
  var error by rememberSaveable { mutableStateOf(false) }
  var clear by rememberSaveable { mutableStateOf(false) }
  val startWatch = rememberNotificationPermission { granted ->
    error = !granted || !vm.setWatch(glasses, patterns)
    if (!error) choices.edit { putBoolean("glasses", glasses).putBoolean("patterns", patterns) }
  }
  Column(Modifier.fillMaxSize().safeDrawingPadding()) {
    BackTopBar("Background watch", back)
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      item {
        Text(if (watch.active) "Watch is on" else "Watch is off", style = MaterialTheme.typography.headlineSmall)
        Text("Keep monitoring when the phone is locked. Stop from the ongoing notification or this screen.")
      }
      item {
        Toggle("Smart glasses", if (watch.active) watch.glasses else glasses, !watch.active) { glasses = it }
        Text("Alert when one advertisement contains multiple clues for Ray-Ban or Oakley Meta glasses.")
      }
      item {
        Toggle("Device patterns", if (watch.active) watch.patterns else patterns, !watch.active) { patterns = it }
        Text("Check unpaired addresses for 45 minutes nearby, three separate encounters, or sightings across three places over at least 20 minutes. Location fixes stay in memory.")
      }
      item {
        if (watch.active && radio.bluetoothStatus != dev.thomasbuilds.spectre.model.ScannerStatus.OK)
          Text("Scanning paused. Check Bluetooth, Location and Nearby devices access.")
        if (watch.active && watch.patterns) Text(if (watch.recentFix) "Recent location fix available for travel checks."
          else "Waiting for an accurate location fix. Duration and return checks can still run.")
        Button(onClick = {
          if (watch.active) {
            glasses = watch.glasses
            patterns = watch.patterns
            error = !vm.setWatch(false, false)
          } else {
            startWatch()
          }
        }, enabled = watch.active || glasses || patterns) { Text(if (watch.active) "Stop watch" else "Start watch") }
        if (error) {
          Text("Enable Bluetooth and Location, allow precise location and nearby devices, and turn on notifications for RF environment monitor and Background watch alerts.")
          TextButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, ("package:" + ctx.packageName).toUri())) }) { Text("App settings") }
        }
      }
      item {
        HorizontalDivider()
        Text("Recent alerts", style = MaterialTheme.typography.titleLarge)
        Text("Saved on this phone for up to seven days. An address may change or belong to someone sharing your route.")
      }
      if (watch.alerts.isEmpty()) item { Text("No saved alerts.") }
      items(watch.alerts) { alert ->
        val muted = alert.key in watch.muted || alert.key in watch.sessionMuted || alert.key in watch.tripMuted
        Card(Modifier.fillMaxWidth()) {
          Column(Modifier.padding(14.dp)) {
            Text(alert.kind.title, style = MaterialTheme.typography.titleMedium)
            Text("Device ${alert.key.take(6)} · ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(alert.time))}")
            Text(alert.evidence)
            if (muted) TextButton(onClick = { vm.unmuteWatch(alert.key) }) { Text("Unmute address") }
            else {
              if (watch.active) watch.tripId?.let { trip ->
                TextButton(onClick = { vm.muteForTrip(alert.key,trip) }) { Text("Mute until trip stops") }
              }
              if (watch.active) TextButton(onClick = { vm.muteForWatch(alert.key) }) { Text("Mute until watch stops") }
              TextButton(onClick = { vm.muteWatch(alert.key) }) { Text("Mute this address") }
            }
          }
        }
      }
      val mutedKeys = (watch.muted + watch.sessionMuted + watch.tripMuted).sorted()
      if (mutedKeys.isNotEmpty()) item { Text("Muted addresses", style = MaterialTheme.typography.titleMedium) }
      items(mutedKeys) { key ->
        TextButton(onClick = { vm.unmuteWatch(key) }) {
          Text("Unmute ${key.take(6)} · " + when (key) {
            in watch.sessionMuted -> "this watch"
            in watch.tripMuted -> "this trip"
            else -> "ongoing"
          })
        }
      }
      if (mutedKeys.isNotEmpty()) item { TextButton(onClick = { vm.muteWatch(null) }) { Text("Unmute all addresses") } }
      if (watch.alerts.isNotEmpty()) item { TextButton(onClick = { clear = true }) { Text("Clear watch history") } }
    }
  }
  if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("Clear watch history?") },
    text = { Text("Erase saved alerts and restart the pattern baseline. Muted addresses stay muted.") },
    confirmButton = { TextButton(onClick = { vm.clearWatch(); clear = false }) { Text("Clear history") } },
    dismissButton = { TextButton(onClick = { clear = false }) { Text("Cancel") } })
}

@Composable
private fun Toggle(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    Switch(checked, change, enabled = enabled, modifier = Modifier.semantics { contentDescription = label })
  }
}
