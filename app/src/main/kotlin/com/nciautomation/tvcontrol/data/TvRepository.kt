package com.nciautomation.tvcontrol.data

import android.content.Context
import com.nciautomation.tvcontrol.core.SavedTv
import com.nciautomation.tvcontrol.core.TvBrand
import com.nciautomation.tvcontrol.core.TvProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Registro local de televisores (sin credenciales: esas viven en SecretStore).
 * Identificador persistente = UDN/uuid del dispositivo, nunca la IP.
 * Nota: se migrará a Room cuando exista más de una entidad (ver docs/adr/ADR-003).
 */
class TvRepository(context: Context) {
    private val file = File(context.applicationContext.filesDir, "tvs.json")
    private val _tvs = MutableStateFlow(load())
    val tvs: StateFlow<List<SavedTv>> = _tvs

    private fun load(): List<SavedTv> = runCatching {
        if (!file.exists()) return emptyList()
        val arr = JSONArray(file.readText())
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            SavedTv(
                id = o.getString("id"), ip = o.getString("ip"),
                originalName = o.optString("originalName"), customName = o.optString("customName"),
                brand = runCatching { TvBrand.valueOf(o.optString("brand")) }.getOrDefault(TvBrand.UNKNOWN),
                model = o.optString("model").ifEmpty { null }, mac = o.optString("mac").ifEmpty { null },
                room = o.optString("room").ifEmpty { null }, isDefault = o.optBoolean("isDefault"),
                // Registros de la v0.1 no tenían protocolo: eran todos LG.
                protocol = runCatching { TvProtocol.valueOf(o.optString("protocol")) }.getOrDefault(TvProtocol.LG_SSAP),
            ).let { t -> t.copy(port = o.optInt("port", t.protocol.defaultPort)) }
        }
    }.getOrDefault(emptyList())

    @Synchronized private fun save(list: List<SavedTv>) {
        _tvs.value = list
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("ip", it.ip).put("originalName", it.originalName)
                    .put("customName", it.customName).put("brand", it.brand.name).put("model", it.model ?: "")
                    .put("mac", it.mac ?: "").put("room", it.room ?: "").put("isDefault", it.isDefault)
                    .put("protocol", it.protocol.name).put("port", it.port),
            )
        }
        val tmp = File(file.parentFile, "tvs.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
    }

    fun upsert(tv: SavedTv) {
        val cur = _tvs.value
        save(if (cur.any { it.id == tv.id }) cur.map { if (it.id == tv.id) tv else it } else cur + tv)
    }

    fun rename(id: String, name: String) = save(_tvs.value.map { if (it.id == id) it.copy(customName = name.trim().ifEmpty { it.originalName }) else it })
    fun updateIp(id: String, ip: String) {
        if (_tvs.value.any { it.id == id && it.ip != ip }) save(_tvs.value.map { if (it.id == id) it.copy(ip = ip) else it })
    }
    fun setDefault(id: String) = save(_tvs.value.map { it.copy(isDefault = it.id == id) })
    fun remove(id: String) = save(_tvs.value.filterNot { it.id == id })
}
