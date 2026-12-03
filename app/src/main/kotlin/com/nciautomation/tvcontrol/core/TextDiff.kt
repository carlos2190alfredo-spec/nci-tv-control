package com.nciautomation.tvcontrol.core

/**
 * Diferencia mínima entre el texto que la TV ya tiene ([old]) y el que se quiere ([new]):
 * (cuántos caracteres borrar del final, texto a escribir). Cuenta puntos de código, no unidades UTF-16,
 * para no partir emojis ni letras compuestas.
 */
fun textDiff(old: String, new: String): Pair<Int, String> {
    val a = old.codePoints().toArray(); val b = new.codePoints().toArray()
    var common = 0
    while (common < a.size && common < b.size && a[common] == b[common]) common++
    return (a.size - common) to String(b, common, b.size - common)
}
