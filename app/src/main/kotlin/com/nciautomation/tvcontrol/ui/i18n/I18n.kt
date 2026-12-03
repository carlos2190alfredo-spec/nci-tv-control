package com.nciautomation.tvcontrol.ui.i18n

import android.content.Context
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import java.util.Locale

/** Idioma elegido en Ajustes. AUTO = el del teléfono (español → español; cualquier otro → inglés). */
enum class LanguagePref { AUTO, ES, EN }

enum class Lang { ES, EN }

val LocalLang = compositionLocalOf { Lang.ES }

/**
 * Traducción ES→EN. La app está escrita en español; el texto en inglés sale de un diccionario exacto
 * más reglas para frases con datos variables («Conectado a X»). Lo que no esté en el diccionario se
 * muestra en español (nunca se rompe ni se oculta).
 */
object I18n {
    @Volatile var current: Lang = Lang.ES
        private set

    fun resolve(pref: LanguagePref, locale: Locale = Locale.getDefault()): Lang = when (pref) {
        LanguagePref.ES -> Lang.ES
        LanguagePref.EN -> Lang.EN
        LanguagePref.AUTO -> if (locale.language.equals("es", ignoreCase = true)) Lang.ES else Lang.EN
    }

    fun set(pref: LanguagePref) { current = resolve(pref) }

    /** Para servicios en segundo plano (notificaciones): lee la preferencia guardada. */
    fun init(context: Context) {
        val name = context.applicationContext.getSharedPreferences("nci_prefs", Context.MODE_PRIVATE).getString("lang", "AUTO")
        set(runCatching { LanguagePref.valueOf(name ?: "AUTO") }.getOrDefault(LanguagePref.AUTO))
    }

    fun tr(s: String): String = tr(s, current)

    fun tr(s: String, lang: Lang): String {
        if (lang == Lang.ES || s.isEmpty()) return s
        EN_EXACT[s]?.let { return it }
        for ((re, f) in EN_RULES) {
            val m = re.matchEntire(s) ?: continue
            return f(m)
        }
        // Frases compuestas con « · » o saltos de línea: se traduce cada parte.
        if (s.contains(" · ")) return s.split(" · ").joinToString(" · ") { tr(it, lang) }
        if (s.contains('\n')) return s.split('\n').joinToString("\n") { tr(it, lang) }
        return s
    }
}

/** Mismo contrato que `androidx.compose.material3.Text`, pero traduce el texto según el idioma activo. */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current,
) {
    val lang = LocalLang.current
    val shown = remember(text, lang) { I18n.tr(text, lang) }
    androidx.compose.material3.Text(
        text = shown, modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight,
        fontFamily = fontFamily, letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign,
        lineHeight = lineHeight, overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines,
        onTextLayout = onTextLayout, style = style,
    )
}
