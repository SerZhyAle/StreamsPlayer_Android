package com.sza.streamsplayer.data.exchange.publish

import com.sza.streamsplayer.data.broadcast.BroadcastEndpointDto
import com.sza.streamsplayer.data.exchange.directory.DeviceExchangeDeviceRecord
import com.sza.streamsplayer.data.exchange.directory.DeviceExchangePlayPair
import com.sza.streamsplayer.data.exchange.directory.DeviceExchangeReceiverDeclaration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** S0095: who the cast picker lists - DEVICE-EXCHANGE 6.1 and 14.5 item R. */
class CastEligibilityTest {

    private val video = BroadcastEndpointDto(url = "rtsp://h/p", transport = "RELAY", mode = "VIDEO_AUDIO")

    @Test
    fun `a device with no declaration plays nothing`() {
        assertFalse(CastEligibility.covers(null, listOf(video)))
    }

    @Test
    fun `plays pairs decide when present`() {
        val plays = DeviceExchangeReceiverDeclaration(
            modes = listOf("VIDEO_AUDIO"),
            transports = listOf("RELAY"),
            plays = listOf(DeviceExchangePlayPair("AUDIO_ONLY", "RELAY")),
        )
        assertFalse(CastEligibility.covers(plays, listOf(video)))
        assertTrue(
            CastEligibility.covers(
                plays.copy(plays = listOf(DeviceExchangePlayPair("video_audio", "relay"))),
                listOf(video),
            ),
        )
    }

    @Test
    fun `the summary decides when no pairs are listed`() {
        val summary = DeviceExchangeReceiverDeclaration(modes = listOf("VIDEO_AUDIO"), transports = listOf("relay"))
        assertTrue(CastEligibility.covers(summary, listOf(video)))
        assertFalse(CastEligibility.covers(summary.copy(transports = listOf("TUNNEL")), listOf(video)))
    }

    @Test
    fun `targets leave out this device and the devices that cannot play it`() {
        val plays = DeviceExchangeReceiverDeclaration(modes = listOf("VIDEO_AUDIO"), transports = listOf("RELAY"))
        val devices = listOf(
            device("self", "This phone", plays, DeviceExchangeDeviceRecord.PRESENCE_ONLINE),
            device("tv", "Living room", plays, DeviceExchangeDeviceRecord.PRESENCE_ONLINE),
            device("old", "Old tablet", plays, DeviceExchangeDeviceRecord.PRESENCE_OFFLINE),
            device("none", "No receiver", null, DeviceExchangeDeviceRecord.PRESENCE_ONLINE),
            device("audio", "Speaker", plays.copy(modes = listOf("AUDIO_ONLY")), DeviceExchangeDeviceRecord.PRESENCE_ONLINE),
        )
        assertEquals(
            listOf(
                CastEligibility.Target("tv", "Living room", online = true),
                CastEligibility.Target("old", "Old tablet", online = false),
            ),
            CastEligibility.targets(devices, ownDeviceId = "self", endpoints = listOf(video)),
        )
    }

    private fun device(
        id: String,
        name: String,
        receiver: DeviceExchangeReceiverDeclaration?,
        presence: String,
    ) = DeviceExchangeDeviceRecord(
        deviceId = id,
        deviceName = name,
        product = DeviceExchangeDeviceRecord.PRODUCT_STREAMSPLAYER_ANDROID,
        productVersion = null,
        platform = DeviceExchangeDeviceRecord.PLATFORM_ANDROID,
        roles = listOf(DeviceExchangeDeviceRecord.ROLE_RECEIVER),
        presence = presence,
        updatedAtMs = 0L,
        writtenAtMs = 0L,
        ttlSeconds = 0L,
        receiver = receiver,
    )
}
