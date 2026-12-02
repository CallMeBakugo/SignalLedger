package dev.thomasbuilds.spectre.recon

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.net.Inet4Address

internal data class LanConnection(val network: Network, val subnet: SubnetInfo, val key: String?, val ssid: String?)

@Suppress("DEPRECATION")
internal fun currentLan(context: Context): LanConnection? {
  val network = LocalNetwork.pick(context) ?: return null
  val cm = context.getSystemService(ConnectivityManager::class.java)
  val link = cm.getLinkProperties(network) ?: return null
  val local = link.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return null
  val ip = local.address.hostAddress ?: return null
  val gateway = link.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
  val subnet = SubnetInfo(ip, gateway, local.prefixLength, link.interfaceName)
  val wifi = if (cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)
    runCatching { context.applicationContext.getSystemService(WifiManager::class.java).connectionInfo }.getOrNull() else null
  return LanConnection(network, subnet, wifiHistoryKey(wifi?.bssid, ip, local.prefixLength, gateway),
    wifi?.ssid?.removeSurrounding("\"")?.takeUnless { it.isBlank() || it == "<unknown ssid>" })
}
