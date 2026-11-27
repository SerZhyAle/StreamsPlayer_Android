package com.sza.streamsplayer.data.broadcast

import com.sza.streamsplayer.data.exchange.security.FakeKeyCipher
import com.sza.streamsplayer.data.broadcast.auth.BroadcastCredentialPair
import com.sza.streamsplayer.data.exchange.BroadcastPlaybackResolver
import com.sza.streamsplayer.data.exchange.ExchangeConnection
import com.sza.streamsplayer.data.exchange.ExchangeConnector
import com.sza.streamsplayer.data.exchange.ExchangeTrust
import com.sza.streamsplayer.data.exchange.ForeignEndpointTrustStore
import com.sza.streamsplayer.data.exchange.UnsupportedBroadcastAuthException
import com.sza.streamsplayer.domain.player.BroadcastPasswordRequiredException
import com.sza.streamsplayer.domain.player.BroadcastPlaybackPairs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import timber.log.Timber

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProtectedBroadcastTest {

    private val cipher = FakeKeyCipher()
    private val parser = BroadcastDescriptorParser()
    private val serializer = BroadcastDescriptorSerializer()
    private val descriptor = BroadcastDescriptorDto(url = "http://phone:8768/live", mode = "AUDIO_ONLY",
        auth = BroadcastAuthDto(user = "listener"))

    @Test
    fun `auth survives the file compressed link and descriptor store round trip`() {
        val json = serializer.serialize(descriptor)
        assertFalse(json.contains("password\""))
        assertEquals(descriptor.auth, parser.parse(json)?.auth)
        assertEquals(descriptor.auth, parser.parse("fmsbcast://import?payload=" +
            java.net.URLEncoder.encode(serializer.serializeCompressed(descriptor), "UTF-8"))?.auth)
        val store = BroadcastDescriptorStore(RuntimeEnvironment.getApplication(), cipher)
        store.saveDescriptor(descriptor.url, null, descriptor)
        assertEquals(descriptor.auth, store.getByUrl(descriptor.url)?.auth)
    }

    @Test
    fun `malformed auth is refused while an unknown scheme is retained for explicit denial`() {
        for (auth in listOf("{}", "5", "{\"scheme\":\"password-v1\"}",
            "{\"scheme\":\"password-v1\",\"user\":5}")) {
            assertEquals(BroadcastDescriptorParser.ParseOutcome.Malformed,
                parser.parseDetailed("""{"url":"http://phone/live","mode":"AUDIO_ONLY","auth":$auth}"""))
        }
        assertEquals("future", parser.parse(serializer.serialize(descriptor.copy(
            auth = BroadcastAuthDto("future", "listener"))))?.auth?.scheme)
    }

    @Test
    fun `a password is required before any endpoint and unknown protection never connects`() = runBlocking {
        var connects = 0
        val resolver = BroadcastPlaybackResolver(object : ExchangeConnector {
            override fun connect(host: String, port: Int, trust: ExchangeTrust): com.sza.streamsplayer.data.exchange.ExchangeConnection {
                connects++
                error("A protected endpoint must wait for the password")
            }
        }, ForeignEndpointTrustStore(RuntimeEnvironment.getApplication()))
        try { resolver.resolveNext(descriptor); fail("Password question expected") }
        catch (_: BroadcastPasswordRequiredException) { }
        try { resolver.resolveNext(descriptor.copy(auth = BroadcastAuthDto("future", "listener"))); fail("Explicit denial expected") }
        catch (_: UnsupportedBroadcastAuthException) { }
        assertEquals(0, connects)
    }

    @Test
    fun `temporary playback keeps its password out of logs URLs and persistent state and releases it`() = runBlocking {
        val messages = mutableListOf<String>()
        val tree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { messages.add(message) }
        }
        Timber.plant(tree)
        try {
            val resolver = BroadcastPlaybackResolver(object : ExchangeConnector {},
                ForeignEndpointTrustStore(RuntimeEnvironment.getApplication()))
            val resolved = checkNotNull(resolver.resolveNext(descriptor, password = "canary-secret-0028"))
            assertEquals(descriptor.url, resolved.playUrl)
            assertEquals("canary-secret-0028", BroadcastPlaybackPairs.forUrl(resolved.playUrl)?.password)
            assertFalse(serializer.serialize(descriptor).contains("canary-secret-0028"))
            assertFalse(messages.any { it.contains("canary-secret-0028") })
            resolved.closeableProxy?.close()
            assertNull(BroadcastPlaybackPairs.forUrl(resolved.playUrl))
        } finally { Timber.uproot(tree) }
    }

    @Test
    fun `an own broadcast plays with its opened record's pair, which is kept in memory only`() = runBlocking {
        val own = descriptor.copy(credentials = BroadcastCredentialsDto(user = "account", password = "own-canary-0028"))
        val store = BroadcastDescriptorStore(RuntimeEnvironment.getApplication(), cipher)
        store.saveDescriptor(own.url, null, own)
        val prefs = RuntimeEnvironment.getApplication()
            .getSharedPreferences("broadcast_descriptors", android.content.Context.MODE_PRIVATE)
        assertFalse(prefs.all.values.any { it.toString().contains("own-canary-0028") })
        val reread = checkNotNull(store.getByUrl(own.url))
        assertEquals("own-canary-0028", reread.credentials?.password)
        assertFalse(reread.toString().contains("own-canary-0028"))

        val resolver = BroadcastPlaybackResolver(object : ExchangeConnector {},
            ForeignEndpointTrustStore(RuntimeEnvironment.getApplication()))
        val resolved = checkNotNull(resolver.resolveNext(reread))
        assertEquals(BroadcastCredentialPair("account", "own-canary-0028"), BroadcastPlaybackPairs.forUrl(resolved.playUrl))
        resolved.closeableProxy?.close()
        store.remove(own.url)
        assertNull(store.getByUrl(own.url))
    }

    @Test
    fun `an opened directory record plays the LAN route and the sealed tunnel with its own pair and asks nothing`() {
        runBlocking {
            java.net.ServerSocket(0).use { exchange ->
                val connector = object : ExchangeConnector {
                    override fun connect(host: String, port: Int, pinnedCertificate: String?) =
                        ExchangeConnection(java.net.Socket(host, port), "SHA256:fake")
                }
                // What the record's box leaves on the descriptor (item DK keys, item BF pair): nothing is asked.
                val opened = BroadcastDescriptorDto(
                    url = "rtsp://192.0.2.1:8554/live", mode = "AUDIO_ONLY", sourceId = "phone-a",
                    auth = BroadcastAuthDto(user = "account"),
                    credentials = BroadcastCredentialsDto(user = "account", password = "own-canary-0042"),
                    endpoints = listOf(
                        BroadcastEndpointDto(url = "rtsp://192.0.2.1:8554/live", transport = "RTSP"),
                        BroadcastEndpointDto(
                            url = "fmsx://127.0.0.1:${exchange.localPort}/b/id-0042/rtsp", transport = "TUNNEL",
                            inner = "rtsp://192.0.2.1:8554/live", seal = BroadcastSealDto(v = 1, pin = "tunnel-pin"),
                        ),
                    ),
                )
                val resolver = BroadcastPlaybackResolver(connector,
                    ForeignEndpointTrustStore(RuntimeEnvironment.getApplication()))
                val expected = BroadcastCredentialPair("account", "own-canary-0042")

                val lan = checkNotNull(resolver.resolveNext(opened, startIndex = 0))
                assertEquals("rtsp://192.0.2.1:8554/live", lan.playUrl)
                assertEquals(expected, BroadcastPlaybackPairs.forUrl(lan.playUrl))

                val tunnel = checkNotNull(resolver.resolveNext(opened, startIndex = 1))
                assertEquals("TUNNEL", tunnel.transport)
                assertTrue(tunnel.playUrl.startsWith("rtsp://127.0.0.1:"))
                assertEquals(expected, BroadcastPlaybackPairs.forUrl(tunnel.playUrl))

                // Without the record's pair the same descriptor asks the question, before any endpoint is touched.
                try {
                    resolver.resolveNext(opened.copy(credentials = null), startIndex = 1)
                    fail("Password question expected")
                } catch (_: BroadcastPasswordRequiredException) { }

                tunnel.closeableProxy?.close()
                lan.closeableProxy?.close()
            }
        }
    }
}
