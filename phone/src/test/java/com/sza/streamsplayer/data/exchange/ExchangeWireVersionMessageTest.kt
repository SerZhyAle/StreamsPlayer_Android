package com.sza.streamsplayer.data.exchange

import com.sza.streamsplayer.domain.model.ExchangeMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * STRMOB-0053, compatibility law (CONTRACTS section 5, the S0037 audit's answer 3): an envelope of another numeric
 * `schemaVersion` ends the stream as before, and the person reads the `version-unsupported` row of DEVICE-EXCHANGE
 * item CZ instead of the silent "did not answer".
 */
class ExchangeWireVersionMessageTest {

    @Test
    fun `a higher envelope version is a version exception that names the peer's version`() {
        val thrown = assertThrows(DeviceExchangeVersionException::class.java) {
            DeviceExchangeEnvelope.decode("""{"schemaVersion":3,"type":"welcome"}""")
        }
        assertEquals(3, thrown.peerSchemaVersion)
        assertFalse(thrown is DeviceExchangeLegacyPeerException)
    }

    @Test
    fun `the legacy peer stays told apart and is a version exception too`() {
        val thrown = assertThrows(DeviceExchangeLegacyPeerException::class.java) {
            DeviceExchangeEnvelope.decode("""{"schemaVersion":1,"type":"register"}""")
        }
        assertTrue(thrown is DeviceExchangeVersionException)
        assertEquals(DeviceExchangeEnvelope.SCHEMA_VERSION_LEGACY, thrown.peerSchemaVersion)
    }

    @Test
    fun `a version that is no number is a plain wire violation, not another version`() {
        listOf(
            """{"schemaVersion":"2","type":"keepalive"}""",
            """{"type":"keepalive"}""",
        ).forEach { body ->
            val thrown = assertThrows(DeviceExchangeWireException::class.java) { DeviceExchangeEnvelope.decode(body) }
            assertFalse(body, thrown is DeviceExchangeVersionException)
        }
    }

    @Test
    fun `another version reads as the version-unsupported row, a bad answer still as unanswered`() {
        assertEquals(
            ExchangeMessage.VERSION_UNSUPPORTED,
            ExchangeLocalFailureClassifier.of(IOException("hello", DeviceExchangeVersionException(3))).message,
        )
        assertEquals(
            ExchangeMessage.VERSION_UNSUPPORTED,
            ExchangeLocalFailureClassifier.of(DeviceExchangeLegacyPeerException()).message,
        )
        assertEquals(
            ExchangeMessage.UNANSWERED,
            ExchangeLocalFailureClassifier.of(DeviceExchangeWireException("hello was not answered with welcome")).message,
        )
    }
}
