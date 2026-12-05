package dev.thomasbuilds.spectre.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.thomasbuilds.spectre.drive.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalConfiguration
import kotlin.math.roundToInt

private fun age(seconds: Long) = if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"

@Composable
internal fun RecordingHealth(store: DriveStore, currentFix: () -> android.location.Location?) {
  val health by store.health.collectAsStateWithLifecycle()
  val now by produceState(SystemClock.elapsedRealtime()) {
    while (true) { value = SystemClock.elapsedRealtime(); delay(1_000) }
  }
  fun ago(t: Long?) = if (t == null || t <= 0) "waiting" else age((now - t).coerceAtLeast(0) / 1000) + " ago"
  val fix = remember(now) { currentFix()?.takeIf { it.hasAccuracy() && it.accuracy.isFinite() } }
  Text("Recording health", style = MaterialTheme.typography.titleMedium)
  Text("Fresh Wi-Fi scan · ${ago(health.fresh)}\nLast save · ${ago(health.saved)}")
  Text("Location · " + (fix?.let { "±${it.accuracy.roundToInt()} m, ${ago(it.elapsedRealtimeNanos / 1_000_000)}" } ?: "waiting"))
  Text("Skipped observations · ${health.stale} stale Wi-Fi · ${health.poor} missing or unsuitable fix · ${health.excluded} inside exclusion · ${health.duplicates} duplicates · ${health.unsupported} unusable radio data",
    style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun TripReviewScreen(store: DriveStore, trip: DriveTrip, feedback: String, back: () -> Unit,
  openCopy: (Long) -> Unit, export: () -> Unit, upload: (UploadSite) -> Unit) {
  val review = remember(store, trip.id) { TripReview(store, trip.id) }
  var error by remember { mutableStateOf("") }
  val extent by produceState<TripExtent?>(null, review) {
    try { value = withContext(Dispatchers.IO) { review.extent() } }
    catch (e: CancellationException) { throw e }
    catch (e: Exception) { error = e.localizedMessage ?: "Cannot read this trip." }
  }
  Column(Modifier.fillMaxSize().safeDrawingPadding()) {
    BackTopBar("Review trip ${trip.id}", back)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      trip.source?.let { Text("Reviewed copy of trip $it") }
      if (error.isNotBlank()) Text(error)
      val bounds = extent
      if (bounds == null) {
        if (error.isBlank()) Text("Reading observations…")
      } else {
        ReviewSelection(review, bounds, trip, store.zone(), openCopy, export, upload)
      }
      if (feedback.isNotBlank()) Text(feedback)
    }
  }
}

@Composable
private fun ReviewSelection(review: TripReview, bounds: TripExtent, trip: DriveTrip, home: HomeZone?, openCopy: (Long) -> Unit,
  export: () -> Unit, upload: (UploadSite) -> Unit) {
  var left by rememberSaveable { mutableFloatStateOf(0f) }
  var right by rememberSaveable { mutableFloatStateOf(1f) }
  var excludeTime by rememberSaveable { mutableStateOf(false) }
  var lat by rememberSaveable { mutableStateOf<Double?>(null) }
  var lon by rememberSaveable { mutableStateOf<Double?>(null) }
  var radius by rememberSaveable { mutableIntStateOf(300) }
  val scope = rememberCoroutineScope()
  var saving by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf("") }
  fun tick(fraction: Float) = bounds.first + ((bounds.last - bounds.first) * fraction.toDouble()).toLong()
  val center = lat?.let { a -> lon?.let { b -> Point(a,b) } }
  val selection = ShareSelection(tick(left), tick(right), excludeTime, center?.let { HomeZone(it,radius) })
  val counts = key(selection) {
    produceState<ReviewCounts?>(null, review) {
      try { value = withContext(Dispatchers.IO) { review.preview(bounds,selection) } }
      catch (e: CancellationException) { throw e }
      catch (e: Exception) { error = e.localizedMessage ?: "Cannot preview selection." }
    }.value
  }
  var draft by remember(left,right) { mutableStateOf(left..right) }
  val ready = counts != null && draft == left..right && !saving
  Text(counts?.let { "${it.included} of ${it.total} observations · ${it.unique} unique access ${if (it.unique == 1) "point" else "points"} selected" }
    ?: "Counting observations…", style = MaterialTheme.typography.titleMedium)
  val mapHeight = ((bounds.north-bounds.south)*111195).roundToInt()
  Text("Observation locations · North ↑ · ${mapHeight} m top to bottom")
  val primary = MaterialTheme.colorScheme.primary
  val faded = MaterialTheme.colorScheme.outline
  val background = MaterialTheme.colorScheme.surfaceContainer
  val accent = MaterialTheme.colorScheme.tertiary
  Canvas(Modifier.fillMaxWidth().aspectRatio(100f/65).clipToBounds().background(background)
    .semantics { contentDescription = "Offline observation map. Tap to exclude a circular area." }
    .pointerInput(bounds,saving) {
      if (!saving) detectTapGestures { tap ->
        val point = bounds.point(tap.x / size.width,tap.y / size.height)
        lat = point.lat; lon = point.lon
      }
    }) {
    fun position(cell: Int) = Offset((cell % 100 + 0.5f)*size.width/100,(cell / 100 + 0.5f)*size.height/65)
    counts?.skipped?.forEach { drawCircle(faded,2.dp.toPx(),position(it)) }
    counts?.kept?.forEach { drawCircle(primary,2.5.dp.toPx(),position(it)) }
    if (center != null) {
      val c = Offset(((bounds.longitude(center.lon)-bounds.west)/(bounds.east-bounds.west)*size.width).toFloat(),
        ((bounds.north-center.lat)/(bounds.north-bounds.south)*size.height).toFloat())
      val r = (radius / (111195.0 * (bounds.north-bounds.south))*size.height).toFloat()
      drawCircle(accent.copy(alpha=.18f),r,c)
      drawCircle(accent,3.dp.toPx(),c)
    }
  }
  Text("Tap the map to exclude an area. Colored dots are selected observations. Gray dots are excluded.",
    style = MaterialTheme.typography.bodySmall)
  if (home != null) TextButton(onClick = {
    lat = home.point.lat; lon = home.point.lon; radius = home.radius
  }, enabled = !saving) { Text("Exclude saved home area") }
  if (center != null) {
    Text(String.format(LocalConfiguration.current.locales[0],"Excluded area · %.4f, %.4f",center.lat,center.lon) + " · $radius m")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      listOf(100,300,1000).forEach { meters ->
        FilterChip(radius == meters, { radius = meters }, { Text("$meters m") }, enabled = !saving)
      }
    }
    TextButton({ lat = null; lon = null }, enabled = !saving) { Text("Remove area exclusion") }
  }
  if (bounds.last > bounds.first) {
    Text("Time from first observation · ${age((tick(draft.start)-bounds.first)/1_000_000)} to ${age((tick(draft.endInclusive)-bounds.first)/1_000_000)}")
    RangeSlider(value = draft,onValueChange = { draft = it },onValueChangeFinished = {
      left = draft.start; right = draft.endInclusive
    }, enabled = !saving)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      FilterChip(!excludeTime,{ excludeTime = false },{ Text("Keep interval") },enabled = !saving)
      FilterChip(excludeTime,{ excludeTime = true },{ Text("Exclude interval") },enabled = !saving)
    }
  }
  if (error.isNotBlank()) Text(error)
  if (counts != null && counts.included == counts.total && ready) {
    Button(export) { Text("Export CSV") }
    UploadSite.entries.forEach { site ->
      OutlinedButton({ upload(site) }, enabled = trip.status(site) !in setOf("Accepted","Sending")) {
        Text("${site.title} · ${trip.status(site)}")
      }
    }
  } else {
    Text("Save a reviewed copy to export or upload the selected observations.")
    Button(enabled = ready && counts.included > 0, onClick = {
      saving = true
      scope.launch {
        try { openCopy(withContext(Dispatchers.IO) { review.saveCopy(selection) }) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.localizedMessage ?: "Could not save copy." }
        finally { saving = false }
      }
    }) { Text("Save reviewed copy") }
  }
}
