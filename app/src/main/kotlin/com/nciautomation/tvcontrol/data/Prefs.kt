package com.nciautomation.tvcontrol.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ControlStyle { BUTTONS, JOYSTICK }

data class UiPrefs(
    val controlStyle: ControlStyle = ControlStyle.BUTTONS,
    /** true: arrastrar hacia arriba desplaza el contenido como en el teléfono. */
    val naturalScroll: Boolean = true,
    /** Velocidad del cursor del touchpad. */
    val sensitivity: Float = 1.6f,
    /** Aceleración tipo portátil: lento = preciso, rápido = recorre la pantalla. */
    val pointerAccel: Boolean = true,
    /** Velocidad del desplazamiento (dos dedos, riel, doble toque y arrastrar). */
    val scrollSpeed: Float = 1f,
    /** Velocidad de repetición del joystick (0,5 lento – 2 rápido). */
    val joystickSpeed: Float = 1f,
    val haptics: Boolean = true,
    /** Video de bienvenida al abrir la app. */
    val showIntro: Boolean = true,
)

/** Preferencias de interfaz y accesos directos de los botones de color (por televisor). */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("nci_prefs", Context.MODE_PRIVATE)

    private val _ui = MutableStateFlow(
        UiPrefs(
            controlStyle = runCatching { ControlStyle.valueOf(sp.getString("style", null) ?: "BUTTONS") }.getOrDefault(ControlStyle.BUTTONS),
            naturalScroll = sp.getBoolean("natural", true),
            sensitivity = sp.getFloat("sens", 1.6f),
            haptics = sp.getBoolean("haptics", true),
            pointerAccel = sp.getBoolean("accel", true),
            scrollSpeed = sp.getFloat("scroll_speed", 1f),
            joystickSpeed = sp.getFloat("joy_speed", 1f),
            showIntro = sp.getBoolean("intro", true),
        ),
    )
    val ui: StateFlow<UiPrefs> = _ui

    fun update(f: (UiPrefs) -> UiPrefs) {
        val n = f(_ui.value); _ui.value = n
        sp.edit().putString("style", n.controlStyle.name).putBoolean("natural", n.naturalScroll)
            .putFloat("sens", n.sensitivity).putBoolean("haptics", n.haptics)
            .putBoolean("accel", n.pointerAccel).putFloat("scroll_speed", n.scrollSpeed)
            .putFloat("joy_speed", n.joystickSpeed).putBoolean("intro", n.showIntro).apply()
    }

    /** 4 ranuras (rojo, verde, amarillo, azul) → id de app de ESA TV, o null si no se ha elegido. */
    fun shortcuts(tvId: String): List<String?> =
        (0..3).map { sp.getString("sc_${tvId}_$it", null) }

    fun setShortcut(tvId: String, slot: Int, appId: String?) {
        sp.edit().apply { if (appId == null) remove("sc_${tvId}_$slot") else putString("sc_${tvId}_$slot", appId) }.apply()
    }

    /** Apps vistas en primer plano (para dispositivos sin lista de instaladas, p. ej. Google TV). */
    fun seenApps(tvId: String): List<String> = sp.getString("seen_$tvId", "")!!.split('\n').filter { it.isNotEmpty() }
    fun addSeenApp(tvId: String, appId: String) {
        val cur = seenApps(tvId)
        if (appId in cur) return
        sp.edit().putString("seen_$tvId", (cur + appId).takeLast(40).joinToString("\n")).apply()
    }

    fun clear(tvId: String) {
        sp.edit().apply {
            (0..3).forEach { remove("sc_${tvId}_$it") }
            remove("seen_$tvId")
        }.apply()
    }
}
