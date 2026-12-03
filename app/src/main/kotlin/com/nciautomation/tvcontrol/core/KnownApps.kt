package com.nciautomation.tvcontrol.core

/**
 * Catálogo de apps de streaming conocidas. Se usa para:
 *  1. Encontrar el logo oficial cuando la TV no lo entrega (se descarga de la ficha oficial de
 *     Google Play por nombre de paquete; nunca se empaquetan logos en el APK).
 *  2. Proponer los accesos directos de los botones de color.
 *  3. Google TV / Android TV / Chromecast: su protocolo de control no expone la lista de apps
 *     instaladas, así que se ofrecen estas + las que la TV reporta como abiertas.
 *
 * Los nombres de paquete son públicos (fichas de Play). Si alguno cambia, el logo cae a la
 * letra de respaldo: nada se rompe.
 */
object KnownApps {
    data class Entry(
        val key: String,
        val title: String,
        /** Paquete de la app para TV (Android TV / Google TV). */
        val tvPackage: String?,
        /** Paquete con ficha pública en Google Play (para el logo oficial). */
        val iconPackage: String,
        /** Id de app receptora de Google Cast, si se conoce. */
        val castAppId: String? = null,
        val aliases: List<String> = emptyList(),
    )

    val all = listOf(
        Entry("netflix", "Netflix", "com.netflix.ninja", "com.netflix.mediaclient"), // id de Cast sin confirmar: no se usa
        Entry("youtube", "YouTube", "com.google.android.youtube.tv", "com.google.android.youtube", "233637DE"),
        Entry("prime", "Prime Video", "com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient", aliases = listOf("amazon prime video", "prime", "amazon")),
        Entry("disney", "Disney+", "com.disney.disneyplus", "com.disney.disneyplus", aliases = listOf("disney plus", "disney")),
        Entry("max", "Max", "com.wbd.stream", "com.wbd.stream", aliases = listOf("hbo max", "hbo")),
        Entry("spotify", "Spotify", "com.spotify.tv.android", "com.spotify.music", "CC32E753"),
        Entry("appletv", "Apple TV", "com.apple.atve.androidtv.appletv", "com.apple.atve.androidtv.appletv", aliases = listOf("apple tv+", "apple tv app")),
        Entry("paramount", "Paramount+", "com.cbs.ott", "com.cbs.app", aliases = listOf("paramount plus", "paramount")),
        Entry("ytmusic", "YouTube Music", "com.google.android.youtube.tvmusic", "com.google.android.apps.youtube.music"),
        Entry("plex", "Plex", "com.plexapp.android", "com.plexapp.android"),
        Entry("pluto", "Pluto TV", "tv.pluto.android", "tv.pluto.android"),
        Entry("crunchyroll", "Crunchyroll", "com.crunchyroll.crunchyroid", "com.crunchyroll.crunchyroid"),
        Entry("twitch", "Twitch", "tv.twitch.android.app", "tv.twitch.android.app"),
        Entry("vix", "ViX", "com.univision.prendetv", "com.univision.prendetv"),
        Entry("kodi", "Kodi", "org.xbmc.kodi", "org.xbmc.kodi"),
        Entry("vlc", "VLC", "org.videolan.vlc", "org.videolan.vlc"),
    )

    /** Orden por defecto de los botones de color (rojo, verde, amarillo, azul). */
    val defaultShortcuts = listOf("netflix", "youtube", "prime", "disney")

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9+]"), "")

    /** Busca la entrada que corresponde a una app real de la TV por id/paquete o por título. */
    fun match(app: TvApp): Entry? {
        val id = app.id.lowercase()
        all.firstOrNull { it.tvPackage == app.id || it.iconPackage == app.id || it.castAppId == app.id }?.let { return it }
        val t = norm(app.title)
        if (t.isEmpty()) return null
        all.firstOrNull { e -> norm(e.title) == t || e.aliases.any { norm(it) == t } }?.let { return it }
        // ids tipo "netflix", "youtube.leanback.v4", "amazon", "com.disney.disneyplus-prod"
        return all.firstOrNull { e -> id.startsWith(e.key) || id.contains(".${e.key}") }
            ?: all.firstOrNull { e -> t.startsWith(norm(e.title)) && norm(e.title).length >= 4 }
    }

    fun byKey(key: String) = all.firstOrNull { it.key == key }

    /** Apps de catálogo como TvApp para dispositivos sin lista de instaladas. */
    fun asTvApps(cast: Boolean): List<TvApp> = all.mapNotNull { e ->
        if (cast) e.castAppId?.let { TvApp(it, e.title) } else e.tvPackage?.let { TvApp(it, e.title) }
    }
}
