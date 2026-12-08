package io.github.warleysr.dechainer.utils

/**
 * Typed text with Arabic-Indic (٠–٩) or Persian (۰–۹) digits and the Arabic decimal separator (٫)
 * turned into 0–9 and ".", so number fields read what an Arabic keyboard types and show the Western
 * digits used across the app.
 */
fun String.westernDigits(): String = buildString(length) {
    for (ch in this@westernDigits) append(
        when (ch) {
            in '٠'..'٩' -> '0' + (ch - '٠')
            in '۰'..'۹' -> '0' + (ch - '۰')
            '٫' -> '.'
            else -> ch
        }
    )
}
