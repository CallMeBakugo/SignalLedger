package dev.thomasbuilds.spectre.recon

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.lanProfiles by preferencesDataStore(name = "lan_profiles_v1")

internal class LanHistoryStore(context: Context) {
  private val store = context.applicationContext.lanProfiles
  fun watch(key: String) = store.data.map { decode(it[stringPreferencesKey(key)]) }.flowOn(Dispatchers.Default)

  suspend fun save(key: String, scan: LanSnapshot) {
    val profile = stringPreferencesKey(key)
    store.edit { prefs ->
      val saved = decode(prefs[profile])
      prefs[profile] = encode(saved.record(scan))
      if (prefs.asMap().size > 16) {
        val unpinned = prefs.asMap().filterValues { !JSONObject(it as String).has("pinned") }
        if (unpinned.size > 16) {
          val oldest = unpinned.filterKeys { it != profile }.minBy {
            JSONObject(it.value as String).optJSONObject("latest")?.optLong("time") ?: 0
          }
          prefs.remove(stringPreferencesKey(oldest.key.name))
        }
      }
    }
  }

  suspend fun pin(key: String, name: String, expectedTime: Long) {
    val profile = stringPreferencesKey(key)
    store.edit { prefs ->
      val current = prefs[profile] ?: return@edit
      prefs[profile] = encode(decode(current).pin(name, expectedTime))
    }
  }

  suspend fun label(key: String, host: ObservedHost, text: String) {
    val profile = stringPreferencesKey(key)
    store.edit { prefs ->
      val saved = decode(prefs[profile])
      if (saved.latest?.hosts?.none { it.labelKey == host.labelKey } != false) return@edit
      val labels = saved.familiar.toMutableMap()
      labels.remove(host.labelKey)
      if (text.isNotBlank()) labels[host.labelKey] = text.trim().take(64)
      if (labels.size > 1024) labels.remove(labels.keys.first())
      prefs[profile] = encode(saved.copy(familiar = labels))
    }
  }

  suspend fun forget(key: String) { store.edit { it.remove(stringPreferencesKey(key)) } }
  suspend fun forgetAll() { store.edit { it.clear() } }

  private fun encode(history: LanHistory): String {
    fun snapshot(scan: LanSnapshot) = JSONObject().put("time", scan.time).put("hosts",
      JSONArray().apply { scan.hosts.forEach {
        put(JSONArray().put(it.ip).put(it.name).put(JSONArray(it.ports.sorted())))
      } })
    return JSONObject().apply {
      history.latest?.let { put("latest", snapshot(it)) }
      history.previous?.let { put("previous", snapshot(it)) }
      history.pinned?.let { put("pinned", snapshot(it)); put("baselineName", history.baselineName) }
      put("labels", JSONObject(history.familiar))
    }.toString()
  }

  private fun decode(raw: String?): LanHistory {
    if (raw == null) return LanHistory()
    val json = JSONObject(raw)
    fun snapshot(obj: JSONObject?): LanSnapshot? {
      if (obj == null) return null
      val rows = obj.getJSONArray("hosts")
      return LanSnapshot(obj.getLong("time"), List(rows.length()) { index ->
        val row = rows.getJSONArray(index)
        val ports = row.getJSONArray(2)
        ObservedHost(row.getString(0), row.getString(1), (0 until ports.length()).map(ports::getInt).toSet())
      })
    }
    val labels = json.getJSONObject("labels")
    return LanHistory(snapshot(json.optJSONObject("latest")), snapshot(json.optJSONObject("previous")),
      labels.keys().asSequence().associateWith { labels.getString(it) },
      snapshot(json.optJSONObject("pinned")), json.optString("baselineName"))
  }
}
