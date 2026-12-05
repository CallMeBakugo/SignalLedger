package dev.thomasbuilds.spectre.scanner.ble

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.firmwareProfiles by preferencesDataStore(name = "firmware_profiles")

internal class FirmwareStore(context: Context) {
  private val store = context.applicationContext.firmwareProfiles
  val captures = store.data.map { prefs ->
    prefs.asMap().map { (key, value) -> decode(key.name, value as String) }.sortedByDescending { it.time }
  }.flowOn(Dispatchers.Default)

  suspend fun save(device: String, firmware: String, services: List<AuditService>): String {
    require(device.isNotBlank() && firmware.isNotBlank() && services.isNotEmpty())
    val id = UUID.randomUUID().toString()
    val record = FirmwareCapture(id,device.trim().take(64),firmware.trim().take(64),System.currentTimeMillis(),services)
    store.edit {
      check(it.asMap().size < 40) { "Delete a snapshot to make room for another." }
      it[stringPreferencesKey(id)] = encode(record)
    }
    return id
  }

  suspend fun delete(id: String) { store.edit { it.remove(stringPreferencesKey(id)) } }

  private fun encode(record: FirmwareCapture) = JSONObject().apply {
    put("device",record.device)
    put("firmware",record.firmware)
    put("time",record.time)
    put("services",JSONArray().apply {
      for (service in record.services) put(JSONObject().put("uuid",service.uuid).put("chars",JSONArray().apply {
        for (ch in service.characteristics) put(JSONObject().put("uuid",ch.uuid).put("properties",JSONArray(ch.properties)).apply {
          ch.check?.let { c -> put("check",JSONObject().put("expected",c.expectPairing).put("outcome",c.outcome.name)
            .put("status",c.status).put("events",c.observedTransitions).put("prompt",c.pairingRequest).put("bonds",JSONArray(c.bonds.map { it.name }))) }
        })
      }))
    })
  }.toString()

  private fun decode(id: String, raw: String): FirmwareCapture {
    val obj = JSONObject(raw)
    fun <T> JSONArray.rows(read: (Int) -> T) = List(length(),read)
    val services = obj.getJSONArray("services")
    return FirmwareCapture(id,obj.getString("device"),obj.getString("firmware"),obj.getLong("time"),services.rows { s ->
      val svc = services.getJSONObject(s)
      val chars = svc.getJSONArray("chars")
      AuditService(svc.getString("uuid"),chars.rows { i ->
        val ch = chars.getJSONObject(i)
        val props = ch.getJSONArray("properties")
        val check = ch.optJSONObject("check")?.let { c ->
          val bonds = c.getJSONArray("bonds")
          AccessCheck(c.getBoolean("expected"),ReadOutcome.valueOf(c.getString("outcome")),
            if (c.has("status")) c.getInt("status") else null,
            bonds.rows { BondPhase.valueOf(bonds.getString(it)) },c.getBoolean("events"),c.optBoolean("prompt"))
        }
        AuditCharacteristic(ch.getString("uuid"),props.rows(props::getString),check)
      })
    })
  }
}
