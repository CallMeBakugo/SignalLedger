package dev.thomasbuilds.spectre.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.thomasbuilds.spectre.analysis.*
import dev.thomasbuilds.spectre.model.ScannerStatus
import dev.thomasbuilds.spectre.rememberNotificationPermission
import dev.thomasbuilds.spectre.viewmodel.SpectreViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")
private fun eventTime(elapsed: Long): String {
  val wall = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - elapsed)
  return clock.format(Instant.ofEpochMilli(wall).atZone(ZoneId.systemDefault()))
}

@Composable
internal fun TrafficEntry(viewModel: SpectreViewModel, onOpen: () -> Unit) {
  val traffic by viewModel.traffic.collectAsStateWithLifecycle()
  val latest = traffic.events.firstOrNull()
  FilledTonalButton(onClick = onOpen, modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large, contentPadding = PaddingValues(16.dp)) {
    Column(Modifier.weight(1f)) {
      Text("Bluetooth timeline", style = MaterialTheme.typography.titleMedium)
      Text(latest?.let { "${it.kind.label} · ${it.label}" } ?: "View changes in nearby advertisements",
        style = MaterialTheme.typography.bodySmall, maxLines = 2)
    }
    Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null)
  }
}

private enum class Category(val title: String, vararg val kinds: TrafficKind) {
  ALL("All"), GLASSES("Glasses", TrafficKind.GLASSES), PRESENCE("Presence", TrafficKind.FIRST, TrafficKind.QUIET, TrafficKind.RETURN),
  CHANGES("Changes", TrafficKind.PROFILE, TrafficKind.SIGNAL), BURSTS("Repeats", TrafficKind.BURST)
}

@Composable
internal fun TrafficScreen(viewModel: SpectreViewModel, glassesRequest: Int, onBack: () -> Unit) {
  val traffic by viewModel.traffic.collectAsStateWithLifecycle()
  val radio by viewModel.state.collectAsStateWithLifecycle()
  val alerts by viewModel.glassesAlerts.collectAsStateWithLifecycle()
  val context = androidx.compose.ui.platform.LocalContext.current
  var showNotificationSettings by remember { mutableStateOf(false) }
  val enableAlerts = rememberNotificationPermission { granted ->
    showNotificationSettings = !granted || !viewModel.setGlassesAlerts(true)
  }
  var category by rememberSaveable(glassesRequest) {
    mutableStateOf(if (glassesRequest > 0) Category.GLASSES else Category.ALL)
  }
  var selected by remember { mutableStateOf<TrafficEvent?>(null) }
  LaunchedEffect(glassesRequest) { if (glassesRequest > 0) selected = null }
  var confirmClear by rememberSaveable(glassesRequest) { mutableStateOf(false) }
  var checkStart by rememberSaveable { mutableLongStateOf(-1L) }
  var checkResult by rememberSaveable(glassesRequest) { mutableStateOf<String?>(null) }
  LaunchedEffect(checkStart, traffic.lastTestBeacon) {
    if (checkStart < 0) return@LaunchedEffect
    if (traffic.lastTestBeacon in checkStart..(checkStart + 60_000)) {
      checkResult = "This phone received a Signal Ledger test beacon at ${eventTime(traffic.lastTestBeacon)}."
    } else {
      kotlinx.coroutines.delay((checkStart + 65_000 - SystemClock.elapsedRealtime()).coerceAtLeast(0))
      checkResult = "No test beacon was reported during the one-minute check."
    }
    checkStart = -1L
  }
  val visible = remember(traffic.events, category) {
    traffic.events.filter { category == Category.ALL || it.kind in category.kinds }
  }
  val unavailable = when (radio.bluetoothStatus) {
    ScannerStatus.RADIO_OFF -> "Bluetooth is off. Turn it on from the dashboard."
    ScannerStatus.NO_PERMISSION -> "Bluetooth scan needs permission. Open Bluetooth on the dashboard."
    ScannerStatus.LOCATION_OFF -> "Location is off. Enable it to resume the radio survey."
    else -> null
  }
  var sessions by rememberSaveable(glassesRequest) { mutableStateOf(false) }
  if (sessions) {
    androidx.activity.compose.BackHandler { sessions = false }
    RadioSessionsScreen(traffic.summary) { sessions = false }
    return
  }
  Surface(Modifier.fillMaxSize()) {
    Column(Modifier.safeDrawingPadding()) {
      BackTopBar("Bluetooth timeline", onBack)
      LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { sessions = true }) { Text("Sessions") }
            TextButton(onClick = { confirmClear = true }, enabled = traffic.events.isNotEmpty()) { Text("Clear") }
          }
          Text("Current session · ${traffic.events.size} retained events", style = MaterialTheme.typography.bodyMedium)
          Text("Addresses can rotate. Each row describes a radio observation.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          if (unavailable != null) Text(unavailable, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error)
          Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Category.entries.forEach { item ->
              FilterChip(selected = category == item, onClick = { category = item }, label = { Text(item.title) })
            }
          }
          if (category == Category.GLASSES) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
              Text("Notify on new matches this session", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
              Switch(checked = alerts, enabled = unavailable == null || alerts,
                onCheckedChange = { enabled ->
                  if (enabled) enableAlerts() else viewModel.setGlassesAlerts(false)
                },
                modifier = Modifier.semantics { contentDescription = "Glasses notifications" })
            }
            if (showNotificationSettings) TextButton(onClick = {
              context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
              showNotificationSettings = false
            }) { Text("Open Android notification settings") }
          }
          HorizontalDivider()
        }
        if (visible.isEmpty()) item {
          val message = when {
            category == Category.GLASSES -> "No matching eyewear advertisements in this session. A quiet scan can miss glasses."
            category == Category.BURSTS -> "A repeat appears when five addresses send identical advertisement bytes within ten seconds."
            category == Category.CHANGES -> "Changes appear when advertised fields change twice in a row or three signal readings shift by at least 12 dB."
            unavailable != null -> "Waiting for scanning to resume."
            else -> "Waiting for nearby Bluetooth advertisements…"
          }
          Text(message, Modifier.padding(vertical = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(visible, key = { it.id }) { event ->
          Column(Modifier.fillMaxWidth().clickable { selected = event }.padding(vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(event.kind.label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
              Text(eventTime(event.time), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
            }
            Text(event.label, style = MaterialTheme.typography.bodyMedium)
            if (event.kind == TrafficKind.GLASSES) Text(
              "${event.reports} matching reports · Last heard ${eventTime(event.lastSeen)}",
              style = MaterialTheme.typography.labelSmall)

            Text(event.evidence, style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          HorizontalDivider()
        }
      }
      HorizontalDivider()
      TextButton(modifier = Modifier.fillMaxWidth(), enabled = unavailable == null || checkStart >= 0,
        onClick = { checkStart = if (checkStart >= 0) -1L else SystemClock.elapsedRealtime() }) {
        Text(if (checkStart >= 0) "Listening for test beacon · Cancel" else "Listen for test beacon")
      }
    }
  }
  if (checkResult != null) AlertDialog(onDismissRequest = { checkResult = null },
    title = { Text("Beacon check") }, text = { Text(checkResult.orEmpty()) },
    confirmButton = { TextButton(onClick = { checkResult = null }) { Text("Done") } })
  selected?.let { original ->
    val event = traffic.events.firstOrNull { it.id == original.id } ?: original
    AlertDialog(onDismissRequest = { selected = null }, title = { Text(event.kind.label) },
      text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(event.label, fontWeight = FontWeight.SemiBold)
          if (event.label != event.address) Text(event.address, fontFamily = FontFamily.Monospace)
          if (event.kind == TrafficKind.GLASSES) {
            Text("First heard ${eventTime(event.time)} · Last heard ${eventTime(event.lastSeen)}")
            Text("${event.reports} matching reports. Recording status is unknown.")
          } else Text(eventTime(event.time))
          Text(event.evidence)
          HorizontalDivider()
          SignalHistory(traffic.traces[event.address].orEmpty())
        }
      }, confirmButton = { TextButton(onClick = { selected = null }) { Text("Close") } })
  }
  if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false },
    title = { Text("Clear this session?") },
    text = { Text("Erase the timeline and signal histories, then start a new Bluetooth baseline.") },
    confirmButton = { TextButton(onClick = { viewModel.clearTraffic(); confirmClear = false }) { Text("Clear session") } },
    dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } })
}

@Composable
private fun SignalHistory(points: List<Reading>) {
  Text("Recent signal strength", fontWeight = FontWeight.Medium)
  if (points.isEmpty()) { Text("No samples retained for this address."); return }
  val min = points.minOf { it.dbm }
  val max = points.maxOf { it.dbm }
  val summary = "${points.last().dbm} dBm latest · $min to $max dBm · ${points.size} samples"
  val ink = MaterialTheme.colorScheme.primary
  val grid = MaterialTheme.colorScheme.outlineVariant
  Canvas(Modifier.fillMaxWidth().height(74.dp).semantics { contentDescription = summary }) {
    val span = (points.last().time - points.first().time).coerceAtLeast(1)
    val low = min - 3
    val high = max + 3
    fun position(p: Reading) = Offset(
      ((p.time - points.first().time).toFloat() / span) * size.width,
      size.height * (high - p.dbm) / (high - low))
    drawLine(grid, Offset(0f, size.height / 2), Offset(size.width, size.height / 2))
    points.zipWithNext().forEach { (a, b) ->
      if (b.time - a.time <= 5000) drawLine(ink, position(a), position(b), strokeWidth = 2.dp.toPx())
    }
    points.forEach { drawCircle(ink, 2.dp.toPx(), position(it)) }
  }
  Text(summary, style = MaterialTheme.typography.bodySmall)
}
