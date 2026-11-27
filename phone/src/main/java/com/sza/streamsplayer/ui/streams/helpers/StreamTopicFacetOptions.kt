package com.sza.streamsplayer.ui.streams.helpers

import com.sza.streamsplayer.domain.streams.facets.StreamTopicFolding
import java.text.Collator
import java.util.Locale

/**
 * S0102: the rubric ids of the Filter & Sort sheet in the order the person reads them - by the label shown
 * under the interface language, never by the stored English id - with `General` last, because it holds
 * about half of the bank and narrows almost nothing; it stays selectable wherever it stands.
 */
object StreamTopicFacetOptions {

    fun ordered(ids: List<String>, label: (String) -> String, locale: Locale): List<String> {
        val collator = Collator.getInstance(locale)
        return ids.sortedWith(
            compareBy<String> { it.equals(StreamTopicFolding.FALLBACK_TOPIC, ignoreCase = true) }
                .thenComparator { a, b -> collator.compare(label(a), label(b)) },
        )
    }
}
