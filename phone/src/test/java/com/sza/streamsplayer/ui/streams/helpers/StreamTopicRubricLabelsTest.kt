package com.sza.streamsplayer.ui.streams.helpers

import com.sza.streamsplayer.domain.streams.facets.StreamTopicFolding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

/** S0102: every rubric the fold can produce has a display name, and the sheet lists them in reading order. */
class StreamTopicRubricLabelsTest {

    @Test
    fun `every rubric id of the topic law has a display name`() {
        val unlabelled = StreamTopicFolding.rubricIds.filter { StreamTopicRubricCatalog.labelRes(it) == null }
        assertEquals(emptyList<String>(), unlabelled)
    }

    @Test
    fun `an id this build does not know has no display name`() {
        assertNull(StreamTopicRubricCatalog.labelRes("Future rubric"))
    }

    @Test
    fun `the sheet orders rubrics by label and puts General last`() {
        val labels = mapOf(
            "General" to "Разное",
            "Sports" to "Спорт",
            "News" to "Новости",
            "Comedy" to "Юмор",
            "Jazz & Blues" to "Джаз и блюз",
        )
        val ids = labels.keys.toList()

        val ordered = StreamTopicFacetOptions.ordered(ids, { labels.getValue(it) }, Locale.forLanguageTag("ru"))

        assertEquals(listOf("Jazz & Blues", "News", "Sports", "Comedy", "General"), ordered)
    }

    @Test
    fun `General last holds in any case and an unknown id keeps its place by its own text`() {
        val ordered = StreamTopicFacetOptions.ordered(
            listOf("general", "Zeta rubric", "Alpha rubric"),
            { it },
            Locale.ENGLISH,
        )

        assertEquals(listOf("Alpha rubric", "Zeta rubric", "general"), ordered)
    }
}
