package dev.thomasbuilds.spectre.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.thomasbuilds.spectre.recon.LanHistory
import dev.thomasbuilds.spectre.recon.ObservedHost
import java.text.DateFormat
import java.util.Date

private fun scanDate(time: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))

@Composable
internal fun LanHistoryPanel(history: LanHistory, persistent: Boolean, scanning: Boolean, onLabel: (ObservedHost, String) -> Unit,
  onForget: () -> Unit, onInspect: (String) -> Unit) {
  var editing by remember { mutableStateOf<ObservedHost?>(null) }
  var text by remember { mutableStateOf("") }
  var forget by remember { mutableStateOf(false) }
  val latest = history.latest
  val changes = remember(history) { history.changes() }
  LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    item {
      Text("Network changes", style = MaterialTheme.typography.titleLarge)
      Text(if (persistent) "The two most recent completed scans are saved on this phone."
        else "Session history only. This connection has no identifiable Wi-Fi access point.",
        style = MaterialTheme.typography.bodySmall)
    }
    if (latest == null) item { Text("Complete a local network scan to establish a baseline.") }
    else {
      item {
        Text("Latest scan · ${scanDate(latest.time)}", style = MaterialTheme.typography.titleSmall)
        Text(history.previous?.let { "Compared with ${scanDate(it.time)}" }
          ?: "Baseline saved. The next completed scan will show changes.")
      }
      if (history.previous != null && changes.isEmpty()) item { Text("No observed address, hostname or port changes.") }
      items(changes) { Text(it, style = MaterialTheme.typography.bodyMedium) }
      item { HorizontalDivider(); Text("Last scan · ${latest.hosts.size} addresses", Modifier.padding(top = 12.dp),
        style = MaterialTheme.typography.titleMedium) }
      items(latest.hosts, key = { it.ip }) { host ->
        val label = history.familiar[host.labelKey]
        Card(Modifier.fillMaxWidth()) {
          Column(Modifier.padding(12.dp)) {
            Text(label ?: host.name.ifBlank { host.ip }, style = MaterialTheme.typography.titleMedium)
            if (label != null || host.name.isNotBlank()) Text(
              listOf(host.ip, host.name.takeIf { label != null }).filterNot { it.isNullOrBlank() }.joinToString(" · "))
            Text(if (host.ports.isEmpty()) "Discovered via UPnP" else "TCP ${host.ports.sorted().joinToString()}",
              style = MaterialTheme.typography.bodySmall)
            Row {
              TextButton(onClick = { editing = host; text = label ?: host.name.ifBlank { host.ip } }) {
                Text(if (label == null) "Mark familiar" else "Edit label")
              }
              TextButton(onClick = { onInspect(host.ip) }) { Text("Diagnostics") }
            }
          }
        }
      }
      item { TextButton(enabled = !scanning, onClick = { forget = true }) { Text("Forget this network history") } }
    }
  }
  editing?.let { host ->
    AlertDialog(onDismissRequest = { editing = null }, title = { Text("Familiar address") }, text = {
      Column {
        Text("Label for ${host.ip} and its observed hostname. Addresses can be reassigned.")
        OutlinedTextField(text, { text = it.take(64) }, label = { Text("Device label") }, singleLine = true)
        if (host.labelKey in history.familiar) TextButton(onClick = { onLabel(host, ""); editing = null }) { Text("Remove label") }
      }
    }, confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onLabel(host, text); editing = null }) { Text("Save") } },
      dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } })
  }
  if (forget) AlertDialog(onDismissRequest = { forget = false }, title = { Text("Forget this network history?") },
    text = { Text("Delete both saved scans and all familiar-address labels for this network.") },
    confirmButton = { TextButton(onClick = { onForget(); forget = false }) { Text("Forget") } },
    dismissButton = { TextButton(onClick = { forget = false }) { Text("Cancel") } })
}
