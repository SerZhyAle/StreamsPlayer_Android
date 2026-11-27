package com.sza.streamsplayer.ui.streams.helpers

import java.util.Locale

/**
 * S0104: the country codes of the Filter & Sort sheet in the order the person reads them. The facet list is
 * already in its alphabetical order; the countries of the interface language ([InterfaceLanguageCountries])
 * lead as a block and then appear again in the full list, so a Ukrainian reader meets Ukraine first and a
 * French reader the French-speaking countries. English has no block and the list stays as it is. Only codes
 * the catalog really holds are offered - a block country with no channel is never added.
 *
 * A repeated code keeps its meaning: the sheet reads the code from the position, and `indexOf` of the
 * current filter value finds the block row first.
 */
object StreamCountryFacetOptions {

    fun ordered(codes: List<String>, locale: Locale): List<String> {
        val block = InterfaceLanguageCountries.forLocale(locale)
        if (block.isEmpty()) return codes
        val leading = codes.filter { it.trim().uppercase(Locale.ROOT) in block }
        return leading + codes
    }
}
