package com.nciautomation.tvcontrol

import com.nciautomation.tvcontrol.core.NowPlaying
import com.nciautomation.tvcontrol.core.PlayState
import com.nciautomation.tvcontrol.core.textDiff
import com.nciautomation.tvcontrol.integration.roku.RokuXml
import com.nciautomation.tvcontrol.ui.i18n.I18n
import com.nciautomation.tvcontrol.ui.i18n.Lang
import com.nciautomation.tvcontrol.ui.i18n.LanguagePref
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class I18nAndTextTest {
    @Test fun autoLanguageFollowsPhone() {
        assertEquals(Lang.ES, I18n.resolve(LanguagePref.AUTO, Locale("es", "PA")))
        assertEquals(Lang.ES, I18n.resolve(LanguagePref.AUTO, Locale("es")))
        assertEquals(Lang.EN, I18n.resolve(LanguagePref.AUTO, Locale("en", "US")))
        assertEquals(Lang.EN, I18n.resolve(LanguagePref.AUTO, Locale("fr")))
        assertEquals(Lang.EN, I18n.resolve(LanguagePref.EN, Locale("es")))
        assertEquals(Lang.ES, I18n.resolve(LanguagePref.ES, Locale("en")))
    }

    @Test fun exactAndDynamicTranslations() {
        assertEquals("Reconnecting", I18n.tr("Reconectando", Lang.EN))
        assertEquals("Reconectando", I18n.tr("Reconectando", Lang.ES))
        assertEquals("Connected to LG Sala", I18n.tr("Conectado a LG Sala", Lang.EN))
        assertEquals("Installed on this TV · 24", I18n.tr("Instaladas en esta TV · 24", Lang.EN))
        assertEquals("Live · 87 ms", I18n.tr("En vivo · 87 ms", Lang.EN))
        assertEquals("Reconnecting · attempt 3", I18n.tr("Reconectando · intento 3", Lang.EN))
        assertEquals("Volume up is not available on this device", I18n.tr("Subir volumen no está disponible en este dispositivo", Lang.EN))
        assertEquals("Your TV shows a 4-digit code.", I18n.tr("Tu televisor muestra un código de 4 dígitos.", Lang.EN))
        assertEquals("NCI TV Control 0.4.0 available", I18n.tr("NCI TV Control 0.4.0 disponible", Lang.EN))
        assertEquals("5 min", I18n.tr("5 min", Lang.EN))
    }

    @Test fun unknownTextIsKept() {
        assertEquals("Texto que no existe", I18n.tr("Texto que no existe", Lang.EN))
        assertEquals("", I18n.tr("", Lang.EN))
    }

    @Test fun textDiff_sendsOnlyWhatChanged() {
        assertEquals(0 to "h", textDiff("", "h"))
        assertEquals(0 to "a", textDiff("hol", "hola"))
        assertEquals(1 to "", textDiff("hola", "hol"))
        assertEquals(3 to "ia", textDiff("hola", "hia"))
        assertEquals(0 to "", textDiff("igual", "igual"))
        assertEquals(5 to "", textDiff("hello", ""))
    }

    @Test fun textDiff_countsCodePointsNotChars() {
        val (del, add) = textDiff("a😀", "a")
        assertEquals(1, del); assertEquals("", add)
        val (d2, a2) = textDiff("a", "a😀")
        assertEquals(0, d2); assertEquals("😀", a2)
    }

    @Test fun rokuPlayerState_onlyWhatDeviceReports() {
        assertEquals(PlayState.PLAYING, RokuXml.playerState("""<player error="false" state="play"><plugin id="12"/></player>"""))
        assertEquals(PlayState.PAUSED, RokuXml.playerState("""<player state="pause"></player>"""))
        assertEquals(PlayState.BUFFERING, RokuXml.playerState("""<player state="buffer"></player>"""))
        assertNull(RokuXml.playerState("""<player state="close"></player>"""))
        assertNull(RokuXml.playerState("""<player state="none"></player>"""))
        assertNull(RokuXml.playerState("<nada/>"))
        assertEquals("Netflix", RokuXml.activeAppName("""<active-app><app id="12" type="appl" version="4.2">Netflix</app></active-app>"""))
        assertNull(RokuXml.activeAppName("""<active-app><app>Roku</app></active-app>"""))
    }

    @Test fun nowPlayingModel() {
        val np = NowPlaying(PlayState.PAUSED, "Película", "Netflix")
        assertEquals("Película", np.title); assertEquals(PlayState.PAUSED, np.state)
    }
}

class PlainNotesTest {
    @org.junit.Test fun stripsMarkdown() {
        val out = com.nciautomation.tvcontrol.update.UpdateChecker.plainNotes("## 0.4.1\n- **Ventana** de `prueba`\n* otra")
        org.junit.Assert.assertEquals("0.4.1\n• Ventana de prueba\n• otra", out)
    }
}
