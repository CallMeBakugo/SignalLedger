package dev.thomasbuilds.spectre.analysis

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class RadioSummary(val companies: Set<Int> = emptySet(), val services: Set<String> = emptySet(),
  val bursts: Int = 0, val reports: Long = 0, val limited: Boolean = false)

internal data class RadioSession(val id: String, val name: String, val time: Long, val summary: RadioSummary)
private val Context.radioSessions by preferencesDataStore(name = "radio_sessions")
internal class RadioSessionStore(context: Context) {
  private val store = context.applicationContext.radioSessions
  private val key = stringPreferencesKey("sessions")
  val sessions = store.data.map { decode(it[key]) }

  suspend fun save(name: String, summary: RadioSummary) {
    require(name.isNotBlank() && summary.reports > 0)
    store.edit { prefs ->
      val records = decode(prefs[key])
      check(records.size < 20) { "Delete a saved session to make room." }
      val record = RadioSession(UUID.randomUUID().toString(), name.trim().take(64), System.currentTimeMillis(), summary)
      prefs[key] = encode(listOf(record) + records)
    }
  }

  suspend fun delete(id: String) {
    store.edit { prefs -> prefs[key] = encode(decode(prefs[key]).filterNot { it.id == id }) }
  }

  private fun encode(sessions: List<RadioSession>) = JSONArray().apply {
    for (s in sessions) put(JSONObject().put("id",s.id).put("name",s.name).put("time",s.time)
      .put("companies",JSONArray(s.summary.companies.sorted())).put("services",JSONArray(s.summary.services.sorted()))
      .put("bursts",s.summary.bursts).put("reports",s.summary.reports).put("limited",s.summary.limited))
  }.toString()

  private fun decode(raw: String?): List<RadioSession> {
    val array = JSONArray(raw ?: "[]")
    return List(array.length()) { i ->
      val s = array.getJSONObject(i)
      val companies = s.getJSONArray("companies")
      val services = s.getJSONArray("services")
      RadioSession(s.getString("id"),s.getString("name"),s.getLong("time"),
        RadioSummary((0 until companies.length()).map(companies::getInt).toSet(),
          (0 until services.length()).map(services::getString).toSet(),s.getInt("bursts"),s.getLong("reports"),s.getBoolean("limited")))
    }
  }
}
