package com.sza.streamsplayer.ui.player.helpers

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.Spannable
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.ImageSpan
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.sza.streamsplayer.R
import java.util.Locale

/**
 * Flag glyphs for the streams COUNTRY UI (ported from FMS_A).
 *
 * A language is marked by its own name only (ICON-EXTERNAL 0.11 rule 6). A country keeps its flag:
 * most use a Unicode regional-indicator emoji; two have no Unicode codepoint and are drawn from a
 * vector drawable inlined into the text via an [ImageSpan]:
 *  - Russia ("RU")  -> white-blue-white flag
 *  - Belarus ("BY") -> white-red-white flag
 */
object LanguageFlagFormatter {

    private const val REGIONAL_INDICATOR_OFFSET = 0x1F1E6

    private val customCountryFlags: Map<String, Int> = mapOf(
        "RU" to R.drawable.flag_white_blue_white,
        "BY" to R.drawable.flag_white_red_white,
    )

    /** True when the country is rendered with a custom image flag instead of an emoji. */
    fun hasCustomCountryFlag(countryCode: String): Boolean = normalizeCountry(countryCode) in customCountryFlags

    /** Regional-indicator flag of a COUNTRY (streams chips and pickers); never used for a language. */
    fun getFlagEmoji(countryCode: String?): String {
        val normalized = countryCode
            ?.uppercase(Locale.ROOT)
            ?.takeIf { it.length == 2 && it.all { char -> char in 'A'..'Z' } }
            ?: return ""
        return normalized
            .map { char -> Character.toChars(REGIONAL_INDICATOR_OFFSET + (char.code - 'A'.code)).concatToString() }
            .joinToString(separator = "")
    }

    /** Compact country-chip label: custom image flag when configured, else emoji plus the ISO code. */
    fun compactCountryCodeLabel(view: TextView, countryCode: String): CharSequence {
        val normalized = normalizeCountry(countryCode)
        val imageFlag = customCountryFlagGlyph(view, normalized)
        if (imageFlag != null) {
            return TextUtils.concat(imageFlag, " ", normalized)
        }
        val emoji = getFlagEmoji(normalized)
        return if (emoji.isBlank()) normalized else "$emoji $normalized"
    }

    /**
     * Renders the flag glyph ONLY (no ISO code) for a country into [view] - used as the
     * streams-list leading-slot fallback when a channel has no favicon tile and as the country
     * picker's flag column.
     */
    fun applyCountryFlagGlyph(view: TextView, countryCode: String): Boolean {
        val normalized = normalizeCountry(countryCode)
        val glyph: CharSequence = customCountryFlagGlyph(view, normalized)
            ?: getFlagEmoji(normalized).takeIf { it.isNotBlank() }
            ?: return false
        view.text = glyph
        return true
    }

    private fun normalizeCountry(countryCode: String): String = countryCode.trim().uppercase(Locale.ROOT)

    private fun customCountryFlagGlyph(view: TextView, normalized: String): CharSequence? {
        val drawable = customCountryFlags[normalized]
            ?.let { res -> ContextCompat.getDrawable(view.context, res) }
            ?: return null
        val height = (view.textSize * 0.95f).toInt().coerceAtLeast(1)
        val width = (height * 1.5f).toInt().coerceAtLeast(1)
        drawable.setBounds(0, 0, width, height)
        return SpannableString(OBJECT_REPLACEMENT).apply {
            setSpan(CenteredImageSpan(drawable), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private const val OBJECT_REPLACEMENT = "\uFFFC"

    private class CenteredImageSpan(drawable: Drawable) : ImageSpan(drawable) {

        override fun getSize(
            paint: Paint,
            text: CharSequence?,
            start: Int,
            end: Int,
            fm: Paint.FontMetricsInt?,
        ): Int {
            val rect = drawable.bounds
            if (fm != null) {
                val pfm = paint.fontMetricsInt
                val fontHeight = pfm.descent - pfm.ascent
                val centerY = pfm.ascent + fontHeight / 2
                fm.ascent = centerY - rect.height() / 2
                fm.top = fm.ascent
                fm.descent = centerY + rect.height() / 2
                fm.bottom = fm.descent
            }
            return rect.right
        }

        override fun draw(
            canvas: Canvas,
            text: CharSequence?,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            paint: Paint,
        ) {
            val pfm = paint.fontMetricsInt
            val fontHeight = pfm.descent - pfm.ascent
            val centerY = y + pfm.descent - fontHeight / 2
            val transY = centerY - drawable.bounds.height() / 2
            canvas.save()
            canvas.translate(x, transY.toFloat())
            drawable.draw(canvas)
            canvas.restore()
        }
    }
}
