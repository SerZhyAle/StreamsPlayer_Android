package com.sza.streamsplayer.data.broadcast

import android.content.Context
import com.google.gson.Gson
import com.sza.streamsplayer.data.exchange.security.FakeKeyCipher
import com.sza.streamsplayer.data.exchange.security.KeyCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** S0032 scope 3, carried from FastMediaSorter S4675: a saved descriptor holds no relay key or tunnel pin in clear. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BroadcastDescriptorStoreSecretsTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("broadcast_descriptors", Context.MODE_PRIVATE)
    private val cipher = FakeKeyCipher()

    private val lan = BroadcastEndpointDto(url = "http://192.168.1.20:8080/live", transport = "HTTP")
    private val relay = BroadcastEndpointDto(url = "https://x.example:443/v2/b/id/stream", transport = "RELAY",
        seal = BroadcastSealDto(v = 1, key = GROUP_KEY))
    private val tunnel = BroadcastEndpointDto(url = "fmsx://x.example:443/b/id/http", transport = "TUNNEL",
        inner = "http://192.168.1.20:8080/live", seal = BroadcastSealDto(v = 1, pin = PIN))
    private val descriptor = BroadcastDescriptorDto(url = URL, mode = "AUDIO_ONLY", sourceId = "src-1",
        endpoints = listOf(lan, relay, tunnel))

    @Before
    fun clear() {
        prefs.edit().clear().commit()
    }

    @Test
    fun `a saved sealed descriptor keeps its keys boxed and reads them back`() {
        BroadcastDescriptorStore(context, cipher).saveDescriptor(URL, "src-1", descriptor)

        prefs.all.values.map { it.toString() }.forEach { stored ->
            assertFalse(stored.contains(GROUP_KEY))
            assertFalse(stored.contains(PIN))
            assertTrue(stored.contains("\"box\""))
        }
        val fresh = BroadcastDescriptorStore(context, cipher)
        assertEquals(descriptor, fresh.getByUrl(URL))
        assertEquals(descriptor, fresh.getBySourceId("src-1"))
    }

    @Test
    fun `the origin of a save reads back from a fresh store and stays out of the descriptor file`() {
        BroadcastDescriptorStore(context, cipher).saveDescriptor(URL, "src-1", descriptor,
            com.sza.streamsplayer.data.exchange.BroadcastDescriptorOrigin.KEPT)

        assertEquals("kept", BroadcastDescriptorStore(context, cipher).originLabel(URL))
        prefs.all.values.map { it.toString() }.forEach { stored -> assertTrue(stored.contains("\"box\"")) }

        // A later save that names no origin forgets the earlier one rather than keep a stale answer.
        BroadcastDescriptorStore(context, cipher).saveDescriptor(URL, "src-1", descriptor)
        assertNull(BroadcastDescriptorStore(context, cipher).originLabel(URL))
    }

    @Test
    fun `a pending descriptor survives boxing and reopening by URL and source ID`() {
        val pending = descriptor.copy(
            url = relay.url,
            endpoints = listOf(relay, tunnel.copy(inner = "http://192.0.2.1/live")),
            isLive = true,
            pending = BroadcastPendingDto("2026-12-01T18:00:00Z"),
        )
        BroadcastDescriptorStore(context, cipher).saveDescriptor(pending.url, pending.sourceId, pending)

        val fresh = BroadcastDescriptorStore(context, cipher)
        assertEquals(pending, fresh.getByUrl(pending.url))
        assertEquals(pending, fresh.getBySourceId(requireNotNull(pending.sourceId)))
    }

    @Test
    fun `a box that no longer opens keeps the LAN endpoint and drops the keys`() {
        BroadcastDescriptorStore(context, cipher).saveDescriptor(URL, null, descriptor)
        cipher.simulateCorruptedKey = true

        val read = BroadcastDescriptorStore(context, cipher).getByUrl(URL)!!

        assertEquals(lan, read.endpoints!![0])
        assertNull(read.endpoints!![1].seal!!.key)
        assertNull(read.endpoints!![2].seal!!.pin)
        assertNull(read.endpoints!![1].seal!!.box)
    }

    @Test
    fun `a descriptor an older build saved in clear is re-written boxed on first read`() {
        prefs.edit().putString("url_$URL", Gson().toJson(descriptor)).commit()

        assertEquals(descriptor, BroadcastDescriptorStore(context, cipher).getByUrl(URL))

        val rewritten = prefs.getString("url_$URL", null)!!
        assertFalse(rewritten.contains(GROUP_KEY))
        assertFalse(rewritten.contains(PIN))
        assertEquals(descriptor, BroadcastDescriptorStore(context, cipher).getByUrl(URL))
    }

    @Test
    fun `a cipher that cannot seal writes no clear key and the process keeps playing`() {
        val broken = object : KeyCipher {
            override fun encrypt(plaintext: ByteArray): KeyCipher.CipherResult = throw IllegalStateException("no key")
            override fun decrypt(ciphertext: ByteArray, iv: ByteArray): ByteArray = throw IllegalStateException()
        }
        val store = BroadcastDescriptorStore(context, broken)
        store.saveDescriptor(URL, null, descriptor)

        val stored = prefs.getString("url_$URL", null)!!
        assertFalse(stored.contains(GROUP_KEY))
        assertFalse(stored.contains(PIN))
        assertEquals(descriptor, store.getByUrl(URL))
        assertNull(BroadcastDescriptorStore(context, broken).getByUrl(URL)!!.endpoints!![1].seal!!.key)
    }

    @Test
    fun `a seal never prints its key, pin or box`() {
        val printed = BroadcastSealDto(v = 1, key = GROUP_KEY, pin = PIN, box = "boxed").toString()
        assertFalse(printed.contains(GROUP_KEY))
        assertFalse(printed.contains(PIN))
        assertFalse(printed.contains("boxed"))
    }

    private companion object {
        const val URL = "http://192.168.1.20:8080/live"
        const val GROUP_KEY = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE"
        const val PIN = "SHA256:tunnelleafpin"
    }
}
