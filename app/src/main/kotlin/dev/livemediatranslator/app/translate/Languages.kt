package dev.livemediatranslator.app.translate

import com.google.mlkit.nl.translate.TranslateLanguage
import java.util.Locale

/** The languages the translation engine offers, and how to name them. */
object Languages {

    /** Written right to left; the overlay sets their paragraph direction. */
    private val RIGHT_TO_LEFT = setOf("ar", "fa", "he", "iw", "ur")

    /** Every language ML Kit can translate, sorted by English name. */
    val all: List<String> by lazy { TranslateLanguage.getAllLanguages().sortedBy { englishName(it) } }

    /** Languages the overlay can show: all of them. */
    val targets: List<String> get() = all

    fun isRightToLeft(tag: String): Boolean = tag in RIGHT_TO_LEFT

    /** "Russian · русский"; just "English" when both names agree. */
    fun name(tag: String): String {
        val english = englishName(tag)
        val native = Locale.forLanguageTag(tag).let { it.getDisplayLanguage(it) }
            .replaceFirstChar { it.titlecase(Locale.forLanguageTag(tag)) }
        return if (native.isBlank() || native.equals(english, ignoreCase = true)) english else "$english · $native"
    }

    fun englishName(tag: String): String =
        Locale.forLanguageTag(tag).getDisplayLanguage(Locale.ENGLISH).ifBlank { tag }

    /** The device language if the engine has it, else English. */
    fun defaultTarget(locale: Locale = Locale.getDefault()): String =
        TranslateLanguage.fromLanguageTag(locale.language)?.takeIf { it in targets } ?: TranslateLanguage.ENGLISH
}
