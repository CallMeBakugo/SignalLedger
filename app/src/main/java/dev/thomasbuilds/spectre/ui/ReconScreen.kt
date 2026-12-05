package dev.thomasbuilds.spectre.ui

import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import dev.thomasbuilds.spectre.recon.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.thomasbuilds.spectre.hasPermission
import dev.thomasbuilds.spectre.recon.HostInfo
import dev.thomasbuilds.spectre.recon.LanScanner
import dev.thomasbuilds.spectre.recon.MdnsBrowser
import dev.thomasbuilds.spectre.recon.MdnsService
import dev.thomasbuilds.spectre.recon.ReconMerge
import dev.thomasbuilds.spectre.recon.SsdpDiscovery
import dev.thomasbuilds.spectre.recon.SubnetInfo
import dev.thomasbuilds.spectre.ui.components.InfoButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DISCOVERY_WINDOW_MS = 8_000L

private enum class NetworkTab(val title: String) { SURVEY("Survey"), HISTORY("Changes"), TOOLS("Diagnostics") }

@Composable
fun ReconScreen(onBack: () -> Unit) {
  val context = LocalContext.current
  val connection by produceState<LanConnection?>(null, context) {
    while (true) {
      value = withContext(Dispatchers.IO) { currentLan(context) }
      kotlinx.coroutines.delay(1500)
    }
  }
  key(connection) { NetworkScreen(connection, onBack) }
}

@Composable
private fun NetworkScreen(connection: LanConnection?, onBack: () -> Unit) {
  val context = LocalContext.current
  val store = remember { LanHistoryStore(context) }
  var sessionHistory by remember { mutableStateOf(LanHistory()) }
  val profile = connection?.key
  val saved = remember(profile) { profile?.let(store::watch) }
  val history = saved?.collectAsState(initial = LanHistory())?.value ?: sessionHistory
  var tab by rememberSaveable { mutableStateOf(NetworkTab.SURVEY) }
  var diagTarget by rememberSaveable { mutableStateOf(connection?.subnet?.gatewayIp.orEmpty()) }
  var connectionDetails by remember { mutableStateOf("") }
  var toolBusy by remember { mutableStateOf(false) }
  var finished by rememberSaveable { mutableStateOf("") }
  val scanner = remember { LanScanner(context) }
  val mdnsScanner = remember { MdnsBrowser(context) }
  val ssdpScanner = remember { SsdpDiscovery() }
  val scope = rememberCoroutineScope()

  val subnet = connection?.subnet
  val hostsFlow = remember { MutableStateFlow<List<HostInfo>>(emptyList()) }
  val mdnsFlow = remember { MutableStateFlow<List<MdnsService>>(emptyList()) }
  val hosts by hostsFlow.collectAsState()
  val mdns by mdnsFlow.collectAsState()
  var scanning by remember { mutableStateOf(false) }
  var scanJob by remember { mutableStateOf<Job?>(null) }
  var expandedHost by remember { mutableStateOf<String?>(null) }
  var localBlocked by remember { mutableStateOf(false) }

  val startScan = start@{
    if (scanning || connection == null || toolBusy) return@start
    hostsFlow.value = emptyList()
    mdnsFlow.value = emptyList()
    localBlocked = false
    finished = ""
    scanning = true
    scanJob =
      scope.launch {
        try {
          val net = connection.subnet
          check(withContext(Dispatchers.IO) { currentLan(context) } == connection) { "Connection changed. Start a new scan." }
          kotlinx.coroutines.coroutineScope {
            val startMs = SystemClock.elapsedRealtime()
            val hostJob =
              launch {
                scanner.scanHosts(net, network = connection.network).collect { host ->
                  hostsFlow.update { list ->
                    (list.filterNot { it.ip == host.ip } + ReconMerge.mergeHost(list, host))
                      .sortedBy { ReconMerge.ipToLong(it.ip) }
                  }
                }
              }
            val mdnsJob =
              launch {
                mdnsScanner.discoverAll().collect { svc ->
                  mdnsFlow.update { it + svc }
                }
              }
            val ssdpJob =
              launch {
                ssdpScanner.scan(connection.network).collect { device ->
                  hostsFlow.update { list ->
                    (list.filterNot { it.ip == device.ip } + ReconMerge.mergeSsdp(list, device))
                      .sortedBy { ReconMerge.ipToLong(it.ip) }
                  }
                }
              }
            hostJob.join()
            localBlocked = scanner.localAccessBlocked
            ssdpJob.join()
            val remaining = DISCOVERY_WINDOW_MS - (SystemClock.elapsedRealtime() - startMs)
            if (remaining > 0) kotlinx.coroutines.delay(remaining)
            mdnsJob.cancelAndJoin()
          }
          if (localBlocked) {
            finished = "LAN access was blocked. The previous baseline was kept."
          } else if (net.prefixLength !in 22..30) {
            finished = "Service discovery only on this subnet. Address comparisons require an IPv4 prefix from /22 to /30."
          } else if (withContext(Dispatchers.IO) { currentLan(context) } == connection) {
            val snapshot = LanSnapshot(System.currentTimeMillis(), hostsFlow.value.map {
              ObservedHost(it.ip, it.hostname.orEmpty().take(255), it.openPorts.toSet())
            })
            if (profile == null) sessionHistory = sessionHistory.record(snapshot) else store.save(profile, snapshot)
            finished = "Scan complete. Open Changes to review ${snapshot.hosts.size} observed addresses."
          } else finished = "Connection changed. Run a new scan."
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { finished = "Scan interrupted. ${e.localizedMessage.orEmpty()}" }
        finally { scanning = false }
      }
  }

  val localNetworkLauncher =
    rememberLauncherForActivityResult(
      ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
      val firstDenied = results.entries.firstOrNull { !it.value }?.key
      if (firstDenied == null) {
        startScan()
        return@rememberLauncherForActivityResult
      }
      val activity = context as? Activity
      val canPromptAgain = activity?.shouldShowRequestPermissionRationale(firstDenied) == true
      if (!canPromptAgain) {
        openAppPermissionSettings(context)
      }
    }

  val insets = WindowInsets.safeDrawing.asPaddingValues()
  Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    Column(modifier = Modifier.fillMaxSize().padding(insets)) {
      BackTopBar(title = "Network tools", onBack = onBack) {
        InfoButton(title = "Local network scan", body = HelpEntries.ReconScreen)
      }
      Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        NetworkTab.entries.forEach { item ->
          FilterChip(selected = tab == item, onClick = { tab = item }, enabled = !toolBusy, label = { Text(item.title) })
        }
      }
      if (tab == NetworkTab.HISTORY) {
        LanHistoryPanel(history, profile != null, scanning, onLabel = { host, label ->
          if (profile != null) scope.launch { store.label(profile, host, label) }
          else sessionHistory = sessionHistory.copy(familiar = sessionHistory.familiar.toMutableMap().apply {
            if (label.isBlank()) remove(host.labelKey) else put(host.labelKey, label)
          })
        }, onPin = { name, time ->
          if (profile != null) scope.launch { store.pin(profile, name, time) }
        }, onForget = {
          if (profile != null) scope.launch { store.forget(profile) } else sessionHistory = LanHistory()
        }, onInspect = { diagTarget = it; tab = NetworkTab.TOOLS })
        return@Column
      }
      if (tab == NetworkTab.TOOLS) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
          NetworkDiagnosticsPanel(diagTarget, connection, enabled = !scanning, onBusy = { toolBusy = it })
        }
        return@Column
      }
      Column(
        modifier =
          Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
      ) {
        SubnetCard(subnet, connection?.ssid)
        if (connection == null) {
          OutlinedButton(onClick = {
            scope.launch {
              connectionDetails = withContext(Dispatchers.IO) { scanner.currentSubnet(); scanner.lastDiagnostic }
            }
          }) { Text("Show connection details") }
          if (connectionDetails.isNotEmpty()) Text(connectionDetails, style = MaterialTheme.typography.bodySmall)
        }
        if (localBlocked) {
          Spacer(Modifier.height(8.dp))
          LocalBlockedCard()
        }
        Spacer(Modifier.height(16.dp))

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            enabled = !scanning && subnet != null,
            onClick = {
              if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN ||
                context.hasPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)
              ) {
                startScan()
              } else {
                localNetworkLauncher.launch(arrayOf(Manifest.permission.ACCESS_LOCAL_NETWORK))
              }
            },
            modifier = Modifier.weight(1f)
          ) {
            if (scanning) {
              CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary
              )
              Spacer(Modifier.width(8.dp))
              Text("Scanning…")
            } else {
              Text("Scan local network")
            }
          }
          if (scanning) {
            OutlinedButton(onClick = {
              scanJob?.cancel()
              finished = "Scan stopped. The previous baseline was kept."
            }) {
              Text("Stop")
            }
          }
        }

        Spacer(Modifier.height(16.dp))

        if (finished.isNotEmpty()) Text(finished, Modifier.padding(bottom = 8.dp))
        if (hosts.isNotEmpty()) {
          SectionLabel("Hosts (${hosts.size})")
          hosts.forEach { host ->
            HostRow(
              host = host,
              onInspect = { diagTarget = host.ip; tab = NetworkTab.TOOLS },
              expanded = expandedHost == host.ip,
              onClick = {
                expandedHost = if (expandedHost == host.ip) null else host.ip
              }
            )
          }
          Spacer(Modifier.height(16.dp))
        }

        if (mdns.isNotEmpty()) {
          SectionLabel("mDNS services (${mdns.size})")
          val grouped = mdns.groupBy { it.type }.entries.sortedBy { it.key }
          grouped.forEach { (type, services) ->
            MdnsGroup(type, services)
          }
        }

        if (!scanning && finished.isEmpty() && hosts.isEmpty() && mdns.isEmpty()) {
          Spacer(Modifier.height(24.dp))
          Text(
            "Tap Scan to enumerate hosts on the LAN you're connected to.\n\nHost discovery uses TCP connect probes on common ports. mDNS uses Android's NsdManager to list services advertising on the network (AirPlay, Chromecast, IPP printers, Plex, etc.). Scanning is limited to your current LAN.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
        Spacer(Modifier.height(24.dp))
      }
    }
  }
}

@Composable
private fun LocalBlockedCard() {
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(12.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Text(
        "Local network blocked",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.error
      )
      Spacer(Modifier.height(6.dp))
      Text(
        "Connections to the LAN were rejected by the system (EPERM). This usually means a VPN with \"Block connections without VPN\" (lockdown) is on, or a firewall app is blocking Signal Ledger. Allow local network traffic in your VPN, or turn it off, then scan again. mDNS still works because it goes through the system service, which is why services can appear with no open ports.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface
      )
    }
  }
}

@Composable
private fun SubnetCard(subnet: SubnetInfo?, ssid: String?) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(14.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Text(
        "This network",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary
      )
      Spacer(Modifier.height(8.dp))
      if (subnet == null) {
        Text(
          "No active network. Connect to Wi-Fi to enable recon.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      } else {
        ssid?.let { InfoRow("Wi-Fi", it) }
        InfoRow("Local IP", subnet.localIp)
        InfoRow("Gateway", subnet.gatewayIp ?: "—")
        InfoRow("CIDR", "/${subnet.prefixLength}")
        subnet.interfaceName?.let { InfoRow("Interface", it) }
      }
    }
  }
}

@Composable
private fun HostRow(
  host: HostInfo,
  expanded: Boolean,
  onInspect: () -> Unit,
  onClick: () -> Unit
) {
  Card(
    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    shape = RoundedCornerShape(10.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .clickable(onClick = onClick)
          .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            host.ip,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontFamily = FontFamily.Monospace
          )
          if (!host.hostname.isNullOrBlank()) {
            Text(
              host.hostname,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
        Column(horizontalAlignment = Alignment.End) {
          val portsLabel = if (host.openPorts.isEmpty()) "UPnP only" else "${host.openPorts.size} open"
          Text(
            portsLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary
          )
        }
      }
      if (!host.ssdpServer.isNullOrBlank()) {
        Text(
          "UPnP · ${host.ssdpServer}",
          style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.padding(top = 4.dp)
        )
      }
      AnimatedVisibility(visible = expanded) {
        Column(modifier = Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          OutlinedButton(onClick = onInspect) { Text("Check this host") }
          host.ssdpLocation?.let { loc ->
            Text(
              "Device XML: $loc",
              style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
          host.openPorts.forEach { port ->
            Column(modifier = Modifier.fillMaxWidth()) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
              ) {
                Text(
                  "$port",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurface,
                  fontFamily = FontFamily.Monospace
                )
                Text(
                  LanScanner.labelForPort(port).ifBlank { "—" },
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
              host.banners[port]?.let { banner ->
                Text(
                  banner,
                  style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                  color = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.padding(start = 12.dp, top = 1.dp)
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun MdnsGroup(
  type: String,
  services: List<MdnsService>
) {
  Card(
    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    shape = RoundedCornerShape(10.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
  ) {
    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
      Text(
        ReconMerge.shortType(type),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.primary
      )
      Spacer(Modifier.height(4.dp))
      services.distinctBy { it.name }.forEach { svc ->
        Row(
          modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Text(
            svc.name,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
          )
          Text(
            if (svc.port > 0) ":${svc.port}" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontFamily = FontFamily.Monospace
          )
        }
      }
    }
  }
}

@Composable
private fun SectionLabel(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(vertical = 6.dp)
  )
}

@Composable
private fun InfoRow(
  label: String,
  value: String
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
    horizontalArrangement = Arrangement.SpaceBetween
  ) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(
      value,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurface,
      fontFamily = FontFamily.Monospace
    )
  }
}
