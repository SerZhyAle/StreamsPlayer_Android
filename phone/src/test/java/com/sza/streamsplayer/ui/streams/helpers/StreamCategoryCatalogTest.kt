package com.sza.streamsplayer.ui.streams.helpers

import com.sza.streamsplayer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** S0153: every canonical catalog category maps to a localized string resource; custom ones fall back. */
class StreamCategoryCatalogTest {

    @Test
    fun `canonical categories map to their string resources case-insensitively`() {
        assertEquals(R.string.filter_radio, StreamCategoryCatalog.labelRes("Radio"))
        assertEquals(R.string.filter_radio, StreamCategoryCatalog.labelRes(" radio "))
        assertEquals(R.string.streams_category_live_tv, StreamCategoryCatalog.labelRes("Live TV"))
        assertEquals(R.string.streams_category_on_demand_video, StreamCategoryCatalog.labelRes("On-demand video"))
        assertEquals(R.string.streams_category_test_streams, StreamCategoryCatalog.labelRes("Test streams"))
        assertEquals(R.string.streams_rubric_webcam, StreamCategoryCatalog.labelRes("Webcam"))
    }

    @Test
    fun `unknown custom category returns null resource id`() {
        assertNull(StreamCategoryCatalog.labelRes("Custom genre"))
    }
}
