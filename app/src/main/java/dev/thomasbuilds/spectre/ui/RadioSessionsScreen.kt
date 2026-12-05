package dev.thomasbuilds.spectre.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.thomasbuilds.spectre.analysis.*
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
internal fun RadioSessionsScreen(live: RadioSummary, back: () -> Unit) {
  var firmware by rememberSaveable { mutableStateOf(false) }
  if (firmware) dev.thomasbuilds.spectre.ui.components.FirmwareLibrary { firmware = false }
  val ctx = LocalContext.current
  val store = remember(ctx) { RadioSessionStore(ctx) }
  val sessions by store.sessions.collectAsStateWithLifecycle(initialValue = emptyList())
  val companyLookup = remember(ctx) { dev.thomasbuilds.spectre.scanner.ble.CompanyIdLookup(ctx) }
  val scope = rememberCoroutineScope()
  var name by rememberSaveable { mutableStateOf("") }
  var baselineId by rememberSaveable { mutableStateOf<String?>(null) }
  var compareId by rememberSaveable { mutableStateOf<String?>(null) }
  var removing by remember { mutableStateOf<RadioSession?>(null) }
  var busy by remember { mutableStateOf(false) }
  var message by remember { mutableStateOf("") }
  val baseline = sessions.find { it.id == baselineId }
  val compare = sessions.find { it.id == compareId }
  Column(Modifier.fillMaxSize().safeDrawingPadding()) {
    BackTopBar("Bluetooth sessions",back)
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      item {
        TextButton({ firmware = true }) { Text("Saved firmware snapshots") }
        Text("Save current survey",style = MaterialTheme.typography.titleMedium)
        Text("Saves manufacturer IDs, service identifiers and counts on this phone. Device names and addresses are omitted. Clear the live timeline to start a separate survey.")
        Text("${live.reports} reports · ${live.companies.size} manufacturers · ${live.services.size} services · ${live.bursts} repeat events")
        OutlinedTextField(name,{ name = it.take(64) },label = { Text("Session name") },singleLine = true)
        Button(enabled = !busy && name.isNotBlank() && live.reports > 0 && sessions.size < 20,onClick = {
          val captured = live
          val title = name
          busy = true
          scope.launch {
            try { store.save(title,captured); name = ""; message = "Saved $title." }
            catch (e: Exception) { message = e.localizedMessage ?: "Could not save session." }
            finally { busy = false }
          }
        }) { Text("Save session") }
        if (sessions.size >= 20) Text("20 sessions saved. Delete a session to save another.")
        if (message.isNotBlank()) Text(message)
      }
      if (baseline != null && compare != null && baseline != compare) item {
        val a = baseline.summary
        val b = compare.summary
        Text("${baseline.name} → ${compare.name}",style = MaterialTheme.typography.titleMedium)
        Text("Repeat events · ${a.bursts} → ${b.bursts}\nReceived reports · ${a.reports} → ${b.reports}")
        val names by produceState(emptyMap<Int,String>(),a.companies,b.companies) {
          value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            (a.companies+b.companies).associateWith { companyLookup.name(it) ?: "Unknown" }
          }
        }
        fun manufacturers(ids: Set<Int>) = ids.sorted().joinToString { "${names[it] ?: "ID"} ($it)" }.ifEmpty { "none" }
        Text("New manufacturers · ${manufacturers(b.companies-a.companies)}")
        Text("Missing manufacturers · ${manufacturers(a.companies-b.companies)}")
        Text("New services · ${(b.services-a.services).sorted().joinToString().ifEmpty { "none" }}")
        Text("Missing services · ${(a.services-b.services).sorted().joinToString().ifEmpty { "none" }}")
        if (a.limited || b.limited) Text("A survey reached the 512-value limit for a field. Differences may be incomplete.")
      }
      item { Text("Saved sessions · ${sessions.size}",style = MaterialTheme.typography.titleMedium) }
      items(sessions,key = { it.id }) { s ->
        Card(Modifier.fillMaxWidth()) {
          Column(Modifier.padding(12.dp)) {
            Text(s.name, style = MaterialTheme.typography.titleSmall)
            Text(DateFormat.getDateTimeInstance().format(Date(s.time)) + " · ${s.summary.reports} reports")
            FlowRow {
              TextButton({ baselineId = s.id; if (compareId == s.id) compareId = null }) {
                Text(if (baselineId == s.id) "Baseline ✓" else "Use as baseline")
              }
              TextButton({ compareId = s.id },enabled = baseline != null && baselineId != s.id) {
                Text(if (compareId == s.id) "Compared ✓" else "Compare")
              }
              TextButton({ removing = s }) { Text("Delete") }
            }
          }
        }
      }
    }
  }
  removing?.let { s ->
    AlertDialog(onDismissRequest = { removing = null },title = { Text("Delete ${s.name}?") },
      confirmButton = { TextButton({
        removing = null
        scope.launch {
          try { store.delete(s.id) } catch (e: Exception) { message = e.localizedMessage ?: "Could not delete session." }
        }
      }) { Text("Delete session") } },
      dismissButton = { TextButton({ removing = null }) { Text("Cancel") } })
  }
}
