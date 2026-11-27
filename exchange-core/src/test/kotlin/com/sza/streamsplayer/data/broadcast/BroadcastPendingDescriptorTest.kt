package com.sza.streamsplayer.data.broadcast

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class BroadcastPendingDescriptorTest {
    private val parser = BroadcastDescriptorParser()
    private val serializer = BroadcastDescriptorSerializer()

    @Test
    fun validPendingMarkerSurvivesParsingAndCompressedRoundTrip() {
        val parsed = requireNotNull(parser.parse(withPending("""{"until":"$UNTIL","future":true}""")))

        assertEquals(1, parsed.schemaVersion)
        assertTrue(parsed.isPending)
        assertEquals(BroadcastPendingDto(UNTIL), parsed.pending)
        assertEquals(Instant.parse(UNTIL).toEpochMilli(), requireNotNull(parsed.pending?.untilMs()))
        assertEquals(parsed, parser.parse(serializer.serializeCompressed(parsed)))
    }

    @Test
    fun legacyDescriptorHasNoPendingMarker() {
        val parsed = requireNotNull(parser.parse(DESCRIPTOR))

        assertFalse(parsed.isPending)
        assertNull(parsed.pending)
        assertFalse(JsonParser.parseString(serializer.serialize(parsed)).asJsonObject.has("pending"))
    }

    @Test
    fun malformedPendingMarkerLeavesTheLegacyDescriptorIntact() {
        val legacy = requireNotNull(parser.parse(DESCRIPTOR))
        assertEquals(listOf("RELAY", "TUNNEL"), legacy.getEffectiveEndpoints().map { it.transport })

        val malformed = listOf(
            "null", "true", "[]", "\"pending\"", "{}",
            """{"until":12}""", """{"until":null}""", """{"until":[]}""",
            """{"until":"bad-date"}""", """{"until":"+1000000000-01-01T00:00:00Z"}""",
        )
        for (marker in malformed) {
            assertEquals("pending=$marker", legacy, parser.parse(withPending(marker)))
        }
    }

    private fun withPending(marker: String): String = JsonParser.parseString(DESCRIPTOR).asJsonObject.apply {
        add("pending", JsonParser.parseString(marker))
    }.toString()

    private companion object {
        const val UNTIL = "2026-12-01T18:00:00Z"
        val DESCRIPTOR = """
            {
              "schemaVersion":1,"url":"https://example.org/relay","mode":"AUDIO_ONLY",
              "endpoints":[
                {"url":"https://example.org/relay","mode":"AUDIO_ONLY","transport":"RELAY"},
                {"url":"fmsx://example.org/tunnel","mode":"AUDIO_ONLY","transport":"TUNNEL"}
              ]
            }
        """.trimIndent()
    }
}
