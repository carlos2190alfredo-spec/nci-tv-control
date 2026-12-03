package com.nciautomation.tvcontrol.integration.lg

import org.json.JSONArray
import org.json.JSONObject

/** Codec puro (sin Android) del protocolo SSAP de LG webOS sobre WebSocket. */
object SsapCodec {
    const val REGISTER_ID = "register_0"

    /** Permisos solicitados. La TV decide cuáles concede; se verifican en ejecución. */
    private val PERMISSIONS = listOf(
        "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CLOSE", "TEST_OPEN", "TEST_PROTECTED",
        "CONTROL_AUDIO", "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK", "CONTROL_INPUT_MEDIA_RECORDING",
        "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_INPUT_TV", "CONTROL_POWER", "CONTROL_INPUT_TEXT",
        "CONTROL_MOUSE_AND_KEYBOARD", "READ_APP_STATUS", "READ_CURRENT_CHANNEL", "READ_INPUT_DEVICE_LIST",
        "READ_NETWORK_STATE", "READ_RUNNING_APPS", "READ_TV_CHANNEL_LIST", "READ_INSTALLED_APPS",
        "READ_POWER_STATE", "READ_COUNTRY_INFO", "READ_SETTINGS", "WRITE_NOTIFICATION_TOAST",
    )

    fun registerMessage(clientKey: String?): String {
        val manifest = JSONObject()
            .put("manifestVersion", 1)
            .put("appVersion", "1.0")
            .put("permissions", JSONArray(PERMISSIONS))
        val payload = JSONObject()
            .put("forcePairing", false)
            .put("pairingType", "PROMPT")
            .put("manifest", manifest)
        if (!clientKey.isNullOrEmpty()) payload.put("client-key", clientKey)
        return JSONObject().put("type", "register").put("id", REGISTER_ID).put("payload", payload).toString()
    }

    fun request(id: String, uri: String, payload: JSONObject?): String {
        val o = JSONObject().put("type", "request").put("id", id).put("uri", uri)
        if (payload != null) o.put("payload", payload)
        return o.toString()
    }

    fun subscribe(id: String, uri: String): String =
        JSONObject().put("type", "subscribe").put("id", id).put("uri", uri).toString()

    sealed interface Incoming {
        data class Registered(val clientKey: String) : Incoming
        data object PairingPrompt : Incoming
        data class Response(val id: String, val payload: JSONObject) : Incoming
        data class Error(val id: String?, val text: String) : Incoming
        data object Unknown : Incoming
    }

    fun parse(text: String): Incoming {
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return Incoming.Unknown
        val id = o.optString("id").ifEmpty { null }
        val payload = o.optJSONObject("payload") ?: JSONObject()
        return when (o.optString("type")) {
            "registered" -> {
                val key = payload.optString("client-key")
                if (key.isEmpty()) Incoming.Unknown else Incoming.Registered(key)
            }
            "response" ->
                if (id == REGISTER_ID && payload.optString("pairingType") == "PROMPT") Incoming.PairingPrompt
                else if (id != null) Incoming.Response(id, payload) else Incoming.Unknown
            "error" -> Incoming.Error(id, o.optString("error", "error desconocido"))
            else -> Incoming.Unknown
        }
    }

    // Mensajes del socket de puntero (texto plano, líneas clave:valor)
    fun pointerButton(name: String) = "type:button\nname:$name\n\n"
    fun pointerMove(dx: Int, dy: Int) = "type:move\ndx:$dx\ndy:$dy\ndown:0\n\n"
    fun pointerClick() = "type:click\n\n"
    fun pointerScroll(dy: Int) = "type:scroll\ndx:0\ndy:$dy\n\n"
}
