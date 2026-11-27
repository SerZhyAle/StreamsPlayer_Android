package com.sza.streamsplayer.ui.streams

import com.sza.streamsplayer.data.local.db.StreamSourceEntity
import com.sza.streamsplayer.ui.streams.StreamsViewModel.FilteredStreams
import com.sza.streamsplayer.ui.streams.StreamsViewModel.SortMode
import com.sza.streamsplayer.ui.streams.StreamsViewModel.StreamsFilter
import org.junit.Assert.assertEquals
import org.junit.Test

/** S0102: the topic sort and the search read the rubric label the person sees, never the stored id. */
class StreamsTopicLabelFilterTest {

    private fun source(id: String, topic: String?) = StreamSourceEntity(
        id = id,
        url = "http://example/$id",
        title = id,
        mediaKind = "AUDIO",
        sourceOrigin = "CATALOG",
        sortIndex = 0,
        addedAt = 0L,
        topic = topic,
    )

    private fun ordered(result: FilteredStreams) = (result.pinned + result.unpinned).map { it.id }

    // A Russian-language reading of three ids whose English order is the reverse of the Russian one.
    private val russian: (String?) -> String? = { id ->
        when (id) {
            "Sports" -> "Спорт"
            "News" -> "Новости"
            "Comedy" -> "Юмор"
            else -> id
        }
    }

    @Test
    fun `sort by topic follows the label under the interface language`() {
        val sources = listOf(source("sports", "Sports"), source("comedy", "Comedy"), source("news", "News"))
        val filter = StreamsFilter(sort = SortMode.TOPIC)

        assertEquals(listOf("comedy", "news", "sports"), ordered(StreamsViewModel.applyFilter(sources, filter)))
        assertEquals(
            listOf("news", "sports", "comedy"),
            ordered(StreamsViewModel.applyFilter(sources, filter, russian)),
        )
    }

    @Test
    fun `search matches the rubric label as well as the stored id`() {
        val sources = listOf(source("news", "News"), source("sports", "Sports"))

        val byLabel = StreamsViewModel.applyFilter(sources, StreamsFilter(query = "нов"), russian)
        assertEquals(listOf("news"), ordered(byLabel))

        val byId = StreamsViewModel.applyFilter(sources, StreamsFilter(query = "sport"), russian)
        assertEquals(listOf("sports"), ordered(byId))
    }

    @Test
    fun `the topic filter still matches the stored id`() {
        val sources = listOf(source("news", "News"), source("sports", "Sports"))

        val result = StreamsViewModel.applyFilter(sources, StreamsFilter(topic = "News"), russian)

        assertEquals(listOf("news"), ordered(result))
    }
}
