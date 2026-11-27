package com.sza.streamsplayer.wear.service

import com.sza.streamsplayer.data.broadcast.auth.BroadcastCredentialPair
import com.sza.streamsplayer.data.broadcast.auth.BroadcastCredentialRegistry
import com.sza.streamsplayer.data.broadcast.auth.BroadcastDigest
import com.sza.streamsplayer.data.broadcast.auth.BroadcastLinkChoice
import com.sza.streamsplayer.wear.service.helpers.LiveAudioLanServer
import com.sza.streamsplayer.wear.service.helpers.LiveAudioSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

class LiveAudioLanServerAuthTest {

    private val scope = CoroutineScope(SupervisorJob())
    private val registry = BroadcastCredentialRegistry(Dispatchers.Unconfined)
    private val server = LiveAudioLanServer(registry)
    private val source = object : LiveAudioSource {
        override suspend fun readInto(output: OutputStream): Boolean {
            output.write(byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x50, 0x80.toByte()))
            output.flush()
            return true
        }

        override fun detach(output: OutputStream) = Unit

        override fun detachAll() = Unit
    }

    @After
    fun tearDown() {
        server.stop()
        scope.cancel()
    }

    @Test
    fun `protected server challenges unauthenticated listener and admits internal and link pairs`() {
        registry.begin("b1", BroadcastLinkChoice.Generated)
        val endpoint = server.start(scope, source, bindAddress = InetAddress.getLoopbackAddress())
        val url = "http://127.0.0.1:${endpoint.port}/listen"

        val first = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 2_000
            readTimeout = 2_000
        }
        assertEquals(401, first.responseCode)
        val challenge = first.headerFields.entries
            .filter { it.key.equals(BroadcastDigest.HEADER_CHALLENGE, ignoreCase = true) }
            .flatMap { it.value }
            .joinToString(", ")
        assertTrue(challenge.contains("Digest"))
        first.disconnect()

        val internalAnswer = BroadcastDigest.answer(challenge, "GET", "/listen", registry.internalPair)!!
        val withInternal = (URL(url).openConnection() as HttpURLConnection).apply {
            setRequestProperty(BroadcastDigest.HEADER_AUTHORIZATION, internalAnswer)
        }
        assertEquals(200, withInternal.responseCode)
        withInternal.disconnect()

        val linkAnswer = BroadcastDigest.answer(challenge, "GET", "/listen", registry.linkPair!!)!!
        val withLink = (URL(url).openConnection() as HttpURLConnection).apply {
            setRequestProperty(BroadcastDigest.HEADER_AUTHORIZATION, linkAnswer)
        }
        assertEquals(200, withLink.responseCode)
        withLink.disconnect()

        val wrongAnswer = BroadcastDigest.answer(
            challenge,
            "GET",
            "/listen",
            BroadcastCredentialPair(registry.linkPair!!.user, "wrong-password"),
        )!!
        val withWrong = (URL(url).openConnection() as HttpURLConnection).apply {
            setRequestProperty(BroadcastDigest.HEADER_AUTHORIZATION, wrongAnswer)
        }
        assertEquals(401, withWrong.responseCode)
        withWrong.disconnect()
    }
}
