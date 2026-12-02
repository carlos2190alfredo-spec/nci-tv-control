package com.nciautomation.tvcontrol.data

import android.content.Context

/** Apps favoritas por televisor (accesos directos). Solo ids de app, sin datos personales. */
class FavoritesStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nci_favs", Context.MODE_PRIVATE)
    fun get(tvId: String): List<String> = prefs.getString("tv_$tvId", "")!!.split('\n').filter { it.isNotEmpty() }
    fun toggle(tvId: String, appId: String): List<String> {
        val cur = get(tvId)
        val next = if (appId in cur) cur - appId else cur + appId
        prefs.edit().putString("tv_$tvId", next.joinToString("\n")).apply()
        return next
    }
    fun clear(tvId: String) { prefs.edit().remove("tv_$tvId").apply() }
}
