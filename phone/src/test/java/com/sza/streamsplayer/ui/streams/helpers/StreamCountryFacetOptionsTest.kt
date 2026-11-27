package com.sza.streamsplayer.ui.streams.helpers

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class StreamCountryFacetOptionsTest {

    private val catalog = listOf("BY", "DE", "RU", "UA", "US")

    @Test
    fun `english keeps the facet list as it is`() {
        assertEquals(catalog, StreamCountryFacetOptions.ordered(catalog, Locale.ENGLISH))
    }

    @Test
    fun `a language with no row keeps the facet list as it is`() {
        assertEquals(catalog, StreamCountryFacetOptions.ordered(catalog, Locale.forLanguageTag("sw")))
    }

    @Test
    fun `ukrainian leads with Ukraine and then repeats the whole list`() {
        assertEquals(
            listOf("UA") + catalog,
            StreamCountryFacetOptions.ordered(catalog, Locale.forLanguageTag("uk")),
        )
    }

    @Test
    fun `russian block keeps the facet order and holds only codes the catalog has`() {
        // The block is RU, BY, KZ, KG; the catalog has no KZ or KG, and the block never invents them.
        assertEquals(
            listOf("BY", "RU") + catalog,
            StreamCountryFacetOptions.ordered(catalog, Locale.forLanguageTag("ru")),
        )
    }

    @Test
    fun `a block with no country in the catalog adds nothing`() {
        val noRussianSpeaking = listOf("DE", "US")
        assertEquals(noRussianSpeaking, StreamCountryFacetOptions.ordered(noRussianSpeaking, Locale.forLanguageTag("ru")))
    }

    @Test
    fun `a script-qualified tag resolves by its language`() {
        assertEquals(
            StreamCountryFacetOptions.ordered(catalog, Locale.forLanguageTag("uk")),
            StreamCountryFacetOptions.ordered(catalog, Locale.forLanguageTag("uk-Cyrl")),
        )
    }

    @Test
    fun `the block row is found first for the current filter value`() {
        val ordered = StreamCountryFacetOptions.ordered(catalog, Locale.forLanguageTag("uk"))
        assertEquals(0, ordered.indexOf("UA"))
        assertEquals(2, ordered.count { it == "UA" })
    }

    @Test
    fun `an empty facet list stays empty`() {
        assertEquals(emptyList<String>(), StreamCountryFacetOptions.ordered(emptyList(), Locale.forLanguageTag("uk")))
    }
}
