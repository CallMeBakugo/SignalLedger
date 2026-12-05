package dev.thomasbuilds.spectre.ui

import android.net.ConnectivityManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.thomasbuilds.spectre.recon.NetworkDiagnostics
import dev.thomasbuilds.spectre.recon.LanConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun NetworkDiagnosticsPanel(initialTarget: String, lan: LanConnection?, enabled: Boolean, onBusy: (Boolean) -> Unit) {
  val cm = LocalContext.current.getSystemService(ConnectivityManager::class.java)
  var target by rememberSaveable(initialTarget) { mutableStateOf(initialTarget) }
  var port by rememberSaveable { mutableStateOf("") }
  var mac by rememberSaveable { mutableStateOf("") }
  var wakeExpanded by rememberSaveable { mutableStateOf(false) }
  var resultTitle by rememberSaveable { mutableStateOf("") }
  var result by rememberSaveable { mutableStateOf("") }
  var running by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  fun run(title: String, route: android.net.Network? = cm.activeNetwork, action: suspend (android.net.Network) -> String) {
    if (running || !enabled) return
    running = true
    onBusy(true)
    resultTitle = title
    result = ""
    scope.launch {
      try {
        val network = route ?: error("No active connection.")
        val message = withContext(Dispatchers.IO) { action(network) }
        result = "$title\n$message"
      } catch (e: CancellationException) { throw e }
      catch (e: Exception) { result = "$title\n${e.message ?: "Check the address and connection."}" }
      finally { running = false; onBusy(false) }
    }
  }
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("Connection diagnostics", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(target, { target = it }, label = { Text("Hostname or IP address") },
      singleLine = true, enabled = enabled && !running, modifier = Modifier.fillMaxWidth())
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedButton(onClick = { run("Ping") { NetworkDiagnostics.ping(it, target) } },
        enabled = enabled && !running && target.isNotBlank()) { Text("Ping") }
      OutlinedButton(onClick = { run("DNS lookup") { NetworkDiagnostics.lookup(it, target) } },
        enabled = enabled && !running && target.isNotBlank()) { Text("DNS lookup") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
      OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("TCP port") }, enabled = enabled && !running,
        singleLine = true, modifier = Modifier.weight(1f))
      OutlinedButton(onClick = { run("Service check") { NetworkDiagnostics.checkPort(it, target, port) } },
        enabled = enabled && !running && target.isNotBlank() && port.toIntOrNull() in 1..65535) { Text("Check port") }
    }
    if (running) Text("$resultTitle…", style = MaterialTheme.typography.bodyMedium)
    if (result.isNotBlank() && resultTitle !in setOf("Speed test", "Wake-on-LAN")) Text(result, style = MaterialTheme.typography.bodyMedium)
    HorizontalDivider()
    Text("Speed test contacts Cloudflare over your current connection and transfers 5 MiB of test data.",
      style = MaterialTheme.typography.bodySmall)
    OutlinedButton(onClick = { run("Speed test") { NetworkDiagnostics.speed(it) } }, enabled = enabled && !running) {
      Text("Run speed test")
    }
    if (resultTitle == "Speed test") Text(result)
    HorizontalDivider()
    TextButton(onClick = { wakeExpanded = !wakeExpanded }) { Text("Wake-on-LAN") }
    if (wakeExpanded) {
      OutlinedTextField(mac, { mac = it.take(20) }, label = { Text("Device MAC address") }, enabled = enabled && !running, singleLine = true)
      OutlinedButton(onClick = { if (lan != null) run("Wake-on-LAN", lan.network) { NetworkDiagnostics.wake(lan, mac) } },
        enabled = enabled && !running && lan != null && mac.isNotBlank()) { Text("Send wake packet") }
    }
    if (resultTitle == "Wake-on-LAN") Text(result)
  }
}
