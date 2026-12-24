package dev.thomasbuilds.spectre.ui

import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.thomasbuilds.spectre.drive.*
import dev.thomasbuilds.spectre.rememberNotificationPermission
import dev.thomasbuilds.spectre.viewmodel.SpectreViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
internal fun DriveScreen(vm: SpectreViewModel, back: () -> Unit) {
  val store = vm.driveStore
  val revision by store.changes.collectAsStateWithLifecycle()
  val loadedTrips by produceState<List<DriveTrip>?>(null,revision) { value = withContext(Dispatchers.IO) { store.trips() } }
  val trips = loadedTrips.orEmpty()
  val recorder by store.message.collectAsStateWithLifecycle()
  val feedback by vm.driveFeedback.collectAsStateWithLifecycle()
  val active = remember(revision) { store.active }
  val zone = remember(revision) { store.zone() }
  val ctx = LocalContext.current.applicationContext
  var zoneDialog by rememberSaveable { mutableStateOf(false) }
  var remove by remember { mutableStateOf<DriveTrip?>(null) }
  var upload by remember { mutableStateOf<Pair<DriveTrip,UploadSite>?>(null) }
  var exportId by rememberSaveable { mutableStateOf<Long?>(null) }
  var reviewing by rememberSaveable { mutableStateOf<Long?>(null) }
  fun toggleTrip(start: Boolean) {
    vm.driveFeedback.value = try { vm.toggleDrive(start); "" } catch(e: Exception) { e.message.orEmpty() }
  }
  val startTrip = rememberNotificationPermission { granted ->
    if (granted) toggleTrip(true) else vm.driveFeedback.value = "Enable notifications to record a trip."
  }
  val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
    val id = exportId
    exportId = null
    if (uri != null && id != null) vm.driveTask {
      val output = ctx.contentResolver.openOutputStream(uri,"wt") ?: error("Cannot open the chosen file.")
      output.use { store.export(id,it) }
      "Trip $id exported."
    }
  }
  val reviewId = reviewing
  if (reviewId != null) {
    androidx.activity.compose.BackHandler { reviewing = null }
    val trip = trips.firstOrNull { it.id == reviewId }
    if (trip != null) key(reviewId) {
      TripReviewScreen(store, trip, feedback, { reviewing = null }, { reviewing = it },
        { exportId = trip.id; picker.launch(DriveFormat.newFilename()) },
        { upload = trip to it })
    } else Column(Modifier.fillMaxSize().safeDrawingPadding()) {
      BackTopBar("Trip review", { reviewing = null })
      Text(if (loadedTrips == null) "Loading trip…" else "This trip is unavailable.",
        Modifier.padding(16.dp))
    }
  } else Column(Modifier.fillMaxSize().safeDrawingPadding()) {
    BackTopBar("Wardriving",back)
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      item {
        Text(if (active == null) "Offline Wi-Fi survey" else "Recording trip $active", style = MaterialTheme.typography.titleLarge)
        Text("Saves network names, BSSIDs, signal measurements, times and phone locations. Upload each completed trip separately.")
        TextButton(onClick = { zoneDialog = true },enabled = active == null) {
          Text(zone?.let { "Home exclusion · ${it.radius} m" } ?: "Set home exclusion")
        }
        Button(onClick = {
          if (active == null) startTrip() else toggleTrip(false)
        }) { Text(if (active == null) "Start trip" else "Stop trip") }
        if (active != null || recorder.startsWith("Recording stopped")) Text(recorder)
        if (active != null) RecordingHealth(store, vm::currentFix)
        if (feedback.isNotBlank()) Text(feedback)
      }
      item { Text("Saved trips",style = MaterialTheme.typography.titleLarge) }
      if (trips.isEmpty()) item { Text(if (loadedTrips == null) "Loading trips…" else "No trips recorded.") }
      items(trips,key = { it.id }) { t ->
        Card(Modifier.fillMaxWidth()) {
          Column(Modifier.padding(12.dp)) {
            Text("Trip ${t.id} · ${DateFormat.getDateTimeInstance().format(Date(t.time))}",style = MaterialTheme.typography.titleMedium)
            Text("${t.rows} Wi-Fi observations")
            t.source?.let { Text("Reviewed copy of trip $it") }
            if (active != t.id) {
              FlowRow {
                TextButton(onClick = { reviewing = t.id }, enabled = t.rows > 0) { Text("Review & share") }
                TextButton(onClick = { remove = t },enabled = t.wigle != "Sending" && t.wardrift != "Sending") { Text("Delete") }
              }
              for (site in UploadSite.entries) {
                if (t.status(site) != "Ready") Text("${site.title} · ${t.status(site)}")
              }
            }
          }
        }
      }
    }
  }
  if (zoneDialog) ZoneDialog(vm,zone) { zoneDialog = false }
  remove?.let { trip -> AlertDialog(onDismissRequest = { remove = null },title = { Text("Delete trip ${trip.id}?") },
    text = { Text("Delete this phone’s saved observations. Files you exported and uploads are separate copies.") },
    confirmButton = { TextButton(onClick = { vm.driveTask { store.delete(trip.id); "Trip deleted." }; remove = null }) { Text("Delete trip") } },
    dismissButton = { TextButton(onClick = { remove = null }) { Text("Cancel") } }) }
  upload?.let { (trip,site) ->
    var user by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = { upload = null },title = { Text("Send trip ${trip.id} to ${site.title}?") },text = {
      Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("Share ${trip.rows} geolocated Wi-Fi observations with ${site.title}. Credentials are used for this request only.")
        if (trip.status(site).contains("unknown",true)) Text("Check your account first. The previous upload may have arrived.")
        if (site == UploadSite.WIGLE) OutlinedTextField(user,{ user = it },label = { Text("API name") },singleLine = true)
        OutlinedTextField(key,{ key = it },label = { Text(if (site == UploadSite.WIGLE) "API token" else "API key") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
          visualTransformation = PasswordVisualTransformation(),singleLine = true)
      }
    },confirmButton = { TextButton(enabled = key.isNotBlank() && (site != UploadSite.WIGLE || user.isNotBlank()),onClick = {
      val name = user.trim()
      val credential = key.trim()
      upload = null
      vm.driveTask {
        val network = dev.thomasbuilds.spectre.recon.LanScanner.uploadNetwork(ctx)
        store.claim(trip.id,site)
        val result = try {
          DriveUpload.send(site,name,credential,{ store.export(trip.id,it) }) { url ->
            network.openConnection(url) as java.net.HttpURLConnection
          }
        } catch (_: Exception) { "Outcome unknown" }
        store.finish(trip.id,site,result)
        "${site.title}: $result"
      }
    }) { Text("Upload trip") } },dismissButton = { TextButton(onClick = { upload = null }) { Text("Cancel") } })
  }
}

@Composable
private fun ZoneDialog(vm: SpectreViewModel, zone: HomeZone?, close: () -> Unit) {
  var lat by remember { mutableStateOf(zone?.point?.lat?.toString().orEmpty()) }
  var lon by remember { mutableStateOf(zone?.point?.lon?.toString().orEmpty()) }
  var radius by remember { mutableStateOf((zone?.radius ?: 300).toString()) }
  var message by remember { mutableStateOf("") }
  val point = Point(lat.toDoubleOrNull() ?: Double.NaN,lon.toDoubleOrNull() ?: Double.NaN)
  AlertDialog(onDismissRequest = close,title = { Text("Home exclusion zone") },text = {
    Column(Modifier.verticalScroll(rememberScrollState())) {
      Text("Skip observations near this point before writing them to future trips.")
      TextButton(onClick = {
        val fix = vm.currentFix()
        if (fix == null || !fix.hasAccuracy() || fix.accuracy > 50 || SystemClock.elapsedRealtime()-fix.elapsedRealtimeNanos/1_000_000 !in 0..15_000)
          message = "Waiting for a fresh, accurate location."
        else { lat = fix.latitude.toString(); lon = fix.longitude.toString(); message = "" }
      }) { Text("Use current location") }
      if (message.isNotEmpty()) Text(message)
      OutlinedTextField(lat,{lat=it},label={Text("Latitude")},singleLine=true)
      OutlinedTextField(lon,{lon=it},label={Text("Longitude")},singleLine=true)
      OutlinedTextField(radius,{radius=it},label={Text("Radius in metres (50–10000)")},singleLine=true)
      if (zone != null) TextButton(onClick = { vm.driveStore.setZone(null); close() }) { Text("Remove zone") }
    }
  },confirmButton = { TextButton(enabled = point.valid() && radius.toIntOrNull() in 50..10000,onClick = {
    vm.driveStore.setZone(HomeZone(point,radius.toInt()));close()
  }) { Text("Save zone") } },dismissButton = { TextButton(onClick=close) { Text("Cancel") } })
}
