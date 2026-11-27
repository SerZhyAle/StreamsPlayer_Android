package com.sza.streamsplayer.ui.streams.helpers

import android.content.Context
import androidx.annotation.StringRes
import com.sza.streamsplayer.R
import java.util.Locale

/**
 * Localized display names for the catalog's canonical stream categories (S0153).
 *
 * Stored category values remain canonical English (`Radio`, `Live TV`, `On-demand video`,
 * `Test streams`, `Webcam`) in the database and filter model, matching `StreamCatalogFacetNormalizer`
 * and [StreamTopicRubricCatalog]. Hand-entered or unknown categories fall back to their trimmed text.
 */
object StreamCategoryCatalog {

    private val LABELS: Map<String, Int> = mapOf(
        "radio" to R.string.filter_radio,
        "live tv" to R.string.streams_category_live_tv,
        "on-demand video" to R.string.streams_category_on_demand_video,
        "test streams" to R.string.streams_category_test_streams,
        "webcam" to R.string.streams_rubric_webcam,
    )

    /** Localized label for [category], or the trimmed raw value when [category] is custom. */
    fun label(context: Context, category: String?): String? {
        val raw = category?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val res = labelRes(raw)
        return res?.let { context.getString(it) } ?: raw
    }

    /** String resource id for a canonical [category], or null when [category] is custom/unknown. */
    @StringRes
    fun labelRes(category: String): Int? = LABELS[category.trim().lowercase(Locale.ROOT)]
}
