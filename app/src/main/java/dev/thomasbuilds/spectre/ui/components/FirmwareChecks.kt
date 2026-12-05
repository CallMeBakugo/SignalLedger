package dev.thomasbuilds.spectre.ui.components

import android.bluetooth.BluetoothDevice
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.thomasbuilds.spectre.scanner.ble.*
import dev.thomasbuilds.spectre.ui.BackTopBar
import kotlinx.coroutines.launch
import java.io.IOException
import java.text.DateFormat
import java.util.Date

@Composable
internal fun GattAuditDialog(mac: String, resolve: (String) -> BluetoothDevice?, close: () -> Unit) {
  val context = LocalContext.current
  val inspector = remember(context,mac) { GattInspector(context) }
  val store = remember(context) { FirmwareStore(context) }
  val scope = rememberCoroutineScope()
  var generation by remember { mutableIntStateOf(0) }
  var state by remember { mutableStateOf<GattInspection>(GattInspection.Connecting) }
  var connected by remember { mutableStateOf(false) }
  var pending by remember { mutableStateOf<Pair<Int,Int>?>(null) }
  var choose by remember { mutableStateOf<Pair<Int,Int>?>(null) }
  var expected by remember { mutableStateOf(true) }
  val checks = remember(generation) { mutableStateMapOf<Pair<Int,Int>,AccessCheck>() }
  var saving by remember { mutableStateOf(false) }
  var showSave by remember { mutableStateOf(false) }
  var library by remember { mutableStateOf(false) }
  var name by rememberSaveable { mutableStateOf("") }
  var firmware by rememberSaveable { mutableStateOf("") }
  var message by remember { mutableStateOf("") }

  DisposableEffect(inspector,generation) {
    connected = false
    inspector.inspect(mac,resolve(mac),discoveryOnly = true,onLinkClosed = { connected = false }) {
      state = it
      connected = it is GattInspection.Done
    }
    onDispose { inspector.cancel() }
  }

  val services = (state as? GattInspection.Done)?.services.orEmpty()
  Dialog(onDismissRequest = close,properties = DialogProperties(usePlatformDefaultWidth = false)) {
    Surface(Modifier.fillMaxSize()) {
      Column(Modifier.safeDrawingPadding()) {
        BackTopBar("GATT access checks",close)
        LazyColumn(contentPadding = PaddingValues(16.dp),verticalArrangement = Arrangement.spacedBy(10.dp)) {
          item {
            Text("Select a readable characteristic to test one read. Android may start pairing. A bond is a saved relationship. Its state alone cannot establish link encryption.")
            when (val current = state) {
              GattInspection.Connecting -> Text("Connecting…")
              GattInspection.DiscoveringServices -> Text("Discovering services…")
              is GattInspection.Failed -> Text(current.reason)
              is GattInspection.Done -> Text("${services.size} services · ${checks.size} checked" + if (connected) "" else " · disconnected")
              else -> Unit
            }
            if ((state is GattInspection.Done && !connected) || state is GattInspection.Failed)
              TextButton({ choose = null; message = ""; generation++ }) { Text("Start a fresh discovery") }
            if (services.isNotEmpty()) Button({ showSave = true },enabled = pending == null && !saving) { Text("Save firmware snapshot") }
            TextButton({ library = true }) { Text("Saved firmware snapshots") }
            if (message.isNotBlank()) Text(message)
          }
          services.forEachIndexed { si, service ->
            item {
              HorizontalDivider()
              Text(service.label ?: shortenUuid(service.uuid),style = MaterialTheme.typography.titleMedium)
              if (service.label != null) Text(shortenUuid(service.uuid))
            }
            items(service.characteristics.size) { ci ->
              val ch = service.characteristics[ci]
              val position = si to ci
              Column {
                Text(ch.label ?: shortenUuid(ch.uuid),style = MaterialTheme.typography.titleSmall)
                Text((if (ch.label != null) "${shortenUuid(ch.uuid)} · " else "") + ch.properties.joinToString())
                checks[position]?.let { result ->
                  Text(if (result.expectPairing) "Pairing expected" else "Public read expected")
                  Text(result.evidence)
                  Text(result.interpretation)
                }
                if ("read" in ch.properties) TextButton(onClick = {
                  expected = checks[position]?.expectPairing ?: true
                  choose = position
                },enabled = connected && pending == null) { Text(if (pending == position) "Reading…" else "Check read access") }
              }
            }
          }
        }
      }
    }
  }
  choose?.let { position ->
    val ch = services.getOrNull(position.first)?.characteristics?.getOrNull(position.second)
    AlertDialog(onDismissRequest = { choose = null },title = { Text("Check read access") },text = {
      Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(ch?.label ?: ch?.uuid.orEmpty())
        Text("What access should this characteristic allow?")
        FilterChip(expected,{ expected = true },{ Text("Pairing expected") })
        FilterChip(!expected,{ expected = false },{ Text("Public read expected") })
        Text("Only the read result and Android’s bond states are recorded.")
      }
    },confirmButton = { TextButton(onClick = {
      choose = null
      pending = position
      inspector.checkAccess(position.first,position.second,expected) { result ->
        checks[position] = result
        pending = null
      }
    },enabled = connected && ch != null) { Text("Run one read") } },
      dismissButton = { TextButton({ choose = null }) { Text("Cancel") } })
  }
  if (showSave) {
    val saved by store.captures.collectAsStateWithLifecycle(initialValue = emptyList())
    AlertDialog(onDismissRequest = { showSave = false },title = { Text("Save firmware snapshot") },text = {
      Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("Use the same device label before and after an update. Firmware labels are entered by you.")
        OutlinedTextField(name,{ name = it.take(64) },label = { Text("Device label") },singleLine = true)
        saved.map { it.device }.distinct().take(4).forEach { label ->
          TextButton({ name = label }) { Text(label) }
        }
        OutlinedTextField(firmware,{ firmware = it.take(64) },label = { Text("Firmware version or build label") },singleLine = true)
      }
    },confirmButton = { TextButton(enabled = !saving && name.isNotBlank() && firmware.isNotBlank() && services.isNotEmpty(),onClick = {
      val capture = services.mapIndexed { si,service -> AuditService(service.uuid,service.characteristics.mapIndexed { ci,ch ->
        AuditCharacteristic(ch.uuid,ch.properties,checks[si to ci])
      }) }
      val deviceName = name
      val build = firmware
      showSave = false
      saving = true
      scope.launch {
        try { store.save(deviceName,build,capture); message = "Saved $deviceName · $build." }
        catch (e: IOException) { message = "Could not save snapshot." }
        catch (e: IllegalStateException) { message = e.message.orEmpty() }
        finally { saving = false }
      }
    }) { Text("Save snapshot") } },dismissButton = { TextButton({ showSave = false }) { Text("Cancel") } })
  }
  if (library) FirmwareLibrary { library = false }
}

@Composable
internal fun FirmwareLibrary(close: () -> Unit) {
  val ctx = LocalContext.current
  val store = remember(ctx) { FirmwareStore(ctx) }
  val saved by store.captures.collectAsStateWithLifecycle(initialValue = emptyList())
  val scope = rememberCoroutineScope()
  var beforeId by rememberSaveable { mutableStateOf<String?>(null) }
  var afterId by rememberSaveable { mutableStateOf<String?>(null) }
  var detail by remember { mutableStateOf<FirmwareCapture?>(null) }
  var deleting by remember { mutableStateOf<FirmwareCapture?>(null) }
  var error by remember { mutableStateOf("") }
  val before = saved.find { it.id == beforeId }
  val after = saved.find { it.id == afterId }
  val changes = remember(before,after) {
    if (before != null && after != null && before.device == after.device) firmwareChanges(before,after) else emptyList()
  }
  Dialog(onDismissRequest = close,properties = DialogProperties(usePlatformDefaultWidth = false)) {
    Surface(Modifier.fillMaxSize()) {
      Column(Modifier.safeDrawingPadding()) {
        BackTopBar("Firmware snapshots",close)
        LazyColumn(contentPadding = PaddingValues(16.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
          item { Text(if (saved.isEmpty()) "Open a connectable device in Bluetooth and select GATT access checks to save your first snapshot."
            else "Choose a before snapshot, then compare a second snapshot with the same device label.") }
          if (before != null && after != null && before.device == after.device) {
            item {
              Text("${before.device} · ${before.firmware} → ${after.firmware}",style = MaterialTheme.typography.titleMedium)
              Text("Read outcomes reflect the bond and connection conditions of each check.")
              if (changes.isEmpty()) Text("No observed changes in services, properties or checked reads.")
            }
            items(changes.size) { Text(changes[it]) }
          }
          if (error.isNotBlank()) item { Text(error) }
          items(saved.size,key = { saved[it].id }) { i ->
            val snapshot = saved[i]
            Card {
              Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text("${snapshot.device} · ${snapshot.firmware}",style = MaterialTheme.typography.titleMedium)
                Text(DateFormat.getDateTimeInstance().format(Date(snapshot.time)))
                FlowRow {
                  TextButton({ beforeId = snapshot.id; afterId = null }) { Text(if (beforeId == snapshot.id) "Baseline ✓" else "Use as before") }
                  TextButton({ afterId = snapshot.id },enabled = before?.device == snapshot.device && beforeId != snapshot.id) {
                    Text(if (afterId == snapshot.id) "Compared ✓" else "Compare")
                  }
                }
                FlowRow {
                  TextButton({ detail = snapshot }) { Text("View snapshot") }
                  TextButton({ deleting = snapshot }) { Text("Delete") }
                }
              }
            }
          }
        }
      }
    }
  }
  detail?.let { snapshot ->
    AlertDialog(onDismissRequest = { detail = null },title = { Text("${snapshot.device} · ${snapshot.firmware}") },text = {
      LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        snapshot.services.forEach { service ->
          item { Text(KnownGattUuids.serviceName(service.uuid) ?: shortenUuid(service.uuid),style = MaterialTheme.typography.titleMedium) }
          items(service.characteristics.size) { i ->
            val ch = service.characteristics[i]
            Column {
              Text("${shortenUuid(ch.uuid)} · ${ch.properties.joinToString()}")
              ch.check?.let {
                Text(if (it.expectPairing) "Pairing expected" else "Public read expected")
                Text(it.evidence)
                Text(it.interpretation)
              }
            }
          }
        }
      }
    },confirmButton = { TextButton({ detail = null }) { Text("Close") } })
  }
  deleting?.let { record ->
    AlertDialog(onDismissRequest = { deleting = null },title = { Text("Delete ${record.device} · ${record.firmware}?") },
      confirmButton = { TextButton({
        deleting = null
        scope.launch { try { store.delete(record.id) } catch (e: IOException) { error = "Could not delete snapshot." } }
      }) { Text("Delete snapshot") } },dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } })
  }
}
