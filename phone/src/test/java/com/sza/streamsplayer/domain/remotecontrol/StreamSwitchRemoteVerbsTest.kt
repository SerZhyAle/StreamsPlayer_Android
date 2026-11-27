package com.sza.streamsplayer.domain.remotecontrol

import com.google.gson.JsonObject
import com.sza.streamsplayer.data.local.db.StreamSourceEntity
import com.sza.streamsplayer.data.repository.StreamSourceRepository
import com.sza.streamsplayer.domain.model.StreamResumeState
import com.sza.streamsplayer.domain.remotecontrol.verbs.RemoteAudioSwitchGateway
import com.sza.streamsplayer.domain.remotecontrol.verbs.StreamChannelSwitcher
import com.sza.streamsplayer.domain.remotecontrol.verbs.StreamNextRemoteVerb
import com.sza.streamsplayer.domain.remotecontrol.verbs.StreamPreviousRemoteVerb
import com.sza.streamsplayer.domain.repository.StreamResumeStateRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamSwitchRemoteVerbsTest {

    private val clock = 1_800_000_000_000L
    private val sourceRepository = mockk<StreamSourceRepository>()
    private val resumeRepository = FakeResumeRepository()
    private val audioGateway = FakeAudioGateway()
    private val switcher = StreamChannelSwitcher(sourceRepository, resumeRepository, audioGateway) { clock }
    private val nextVerb = StreamNextRemoteVerb(switcher)
    private val previousVerb = StreamPreviousRemoteVerb(switcher)

    @Test
    fun `empty or non-audio pinned list returns target-missing`() = runBlocking {
        coEvery { sourceRepository.pinnedSnapshot() } returns listOf(
            channel("v1", "http://video.example/live.m3u8", mediaKind = "VIDEO"),
            channel("b1", "fmsx://peer-1/stream", mediaKind = "AUDIO"),
            channel("b2", "https://ex.example/v2/b/room-1/stream", mediaKind = "AUDIO"),
        )

        val nextAnswer = nextVerb.run(JsonObject())
        val prevAnswer = previousVerb.run(JsonObject())

        assertEquals(RemoteCommandAnswer.STATUS_FAILED, nextAnswer.status)
        assertEquals(RemoteCommandAnswer.EXIT_NOT_READY, nextAnswer.exit)
        assertEquals(RemoteCommandAnswer.REASON_TARGET_MISSING, nextAnswer.reason)
        assertEquals(RemoteCommandAnswer.REASON_TARGET_MISSING, prevAnswer.reason)
        assertEquals(0, audioGateway.played.size)
    }

    @Test
    fun `when nothing is active next starts first and previous starts last`() = runBlocking {
        coEvery { sourceRepository.pinnedSnapshot() } returns listOf(
            channel("c1", "http://radio.example/1"),
            channel("v1", "http://video.example/tv", mediaKind = "VIDEO"),
            channel("c2", "http://radio.example/2"),
            channel("c3", "http://radio.example/3"),
        )

        val nextAnswer = nextVerb.run(JsonObject())
        assertEquals(RemoteCommandAnswer.STATUS_DONE, nextAnswer.status)
        assertEquals("c1", nextAnswer.data?.get("channelId")?.asString)
        assertEquals("Channel c1", nextAnswer.data?.get("title")?.asString)
        assertEquals("http://radio.example/1", resumeRepository.state?.url)

        audioGateway.currentUri = null
        resumeRepository.state = null
        val prevAnswer = previousVerb.run(JsonObject())
        assertEquals(RemoteCommandAnswer.STATUS_DONE, prevAnswer.status)
        assertEquals("c3", prevAnswer.data?.get("channelId")?.asString)
        assertEquals("Channel c3", prevAnswer.data?.get("title")?.asString)
        assertEquals("http://radio.example/3", resumeRepository.state?.url)
    }

    @Test
    fun `next and previous cycle and wrap around active audio channel`() = runBlocking {
        coEvery { sourceRepository.pinnedSnapshot() } returns listOf(
            channel("c1", "http://radio.example/1"),
            channel("c2", "http://radio.example/2"),
            channel("c3", "http://radio.example/3"),
        )

        audioGateway.currentUri = "http://radio.example/3"
        val wrappedNext = nextVerb.run(JsonObject())
        assertEquals("c1", wrappedNext.data?.get("channelId")?.asString)

        audioGateway.currentUri = "http://radio.example/1"
        val wrappedPrev = previousVerb.run(JsonObject())
        assertEquals("c3", wrappedPrev.data?.get("channelId")?.asString)
    }

    @Test
    fun `falls back to resume repository when service is not running and normalizes playlist key`() = runBlocking {
        coEvery { sourceRepository.pinnedSnapshot() } returns listOf(
            channel("c1", "http://Radio.Example:80"),
            channel("c2", "http://radio.example/2"),
        )
        audioGateway.currentUri = null
        resumeRepository.state = StreamResumeState(
            url = "http://radio.example/",
            title = "Channel c1",
            mediaKind = "AUDIO",
            wasPlaying = true,
            savedAt = clock - 1_000L,
        )

        val answer = nextVerb.run(JsonObject())
        assertEquals(RemoteCommandAnswer.STATUS_DONE, answer.status)
        assertEquals("c2", answer.data?.get("channelId")?.asString)
    }

    @Test
    fun `playback failure returns busy and leaves resume state untouched`() = runBlocking {
        coEvery { sourceRepository.pinnedSnapshot() } returns listOf(
            channel("c1", "http://radio.example/1"),
        )
        audioGateway.playResult = false

        val answer = nextVerb.run(JsonObject())
        assertEquals(RemoteCommandAnswer.STATUS_BUSY, answer.status)
        assertEquals(RemoteCommandAnswer.EXIT_NOT_READY, answer.exit)
        assertEquals(RemoteCommandAnswer.REASON_BUSY, answer.reason)
        assertNull(resumeRepository.state)
    }

    @Test
    fun `decider enforces reads-user-data default ask consent for stream-next and stream-previous`() = runBlocking {
        coEvery { sourceRepository.pinnedSnapshot() } returns listOf(
            channel("c1", "http://radio.example/1"),
        )
        val repository = FakeControlRepository()
        val prompter = FakePrompter()
        val directory = RemoteControllerDirectory { RemoteControllerMembership.PRESENT }
        val decider = DecideRemoteCommandUseCase(repository, setOf(nextVerb, previousVerb), prompter) { clock }

        repository.listening.value = true
        repository.grants.value = listOf(RemoteControllerGrant("ctrl-1", "Laptop"))

        val ungranted = decider(
            RemoteCommandRequest("r1", "ctrl-1", "stream-next", JsonObject(), clock, 30),
            directory,
        ).answer
        assertEquals(RemoteCommandAnswer.REASON_NOT_PERMITTED, ungranted.reason)
        assertEquals(0, prompter.asked)

        repository.setClassMode(
            "ctrl-1",
            RemoteRiskClass.READS_USER_DATA,
            RemoteControllerGrant.defaultMode(RemoteRiskClass.READS_USER_DATA),
        )
        prompter.accept = false
        val declined = decider(
            RemoteCommandRequest("r2", "ctrl-1", "stream-next", JsonObject(), clock, 30),
            directory,
        ).answer
        assertEquals(RemoteCommandAnswer.REASON_DECLINED, declined.reason)
        assertEquals(1, prompter.asked)

        prompter.accept = true
        val accepted = decider(
            RemoteCommandRequest("r3", "ctrl-1", "stream-previous", JsonObject(), clock, 30),
            directory,
        ).answer
        assertEquals(RemoteCommandAnswer.STATUS_DONE, accepted.status)
        assertEquals("c1", accepted.data?.get("channelId")?.asString)
        assertEquals(2, prompter.asked)
    }

    private fun channel(id: String, url: String, mediaKind: String = "AUDIO") = StreamSourceEntity(
        id = id,
        url = url,
        title = "Channel $id",
        mediaKind = mediaKind,
        sourceOrigin = "MANUAL",
        sortIndex = 0,
        pinned = true,
        addedAt = 1L,
    )

    private class FakeAudioGateway : RemoteAudioSwitchGateway {
        var currentUri: String? = null
        var playResult: Boolean = true
        val played = mutableListOf<StreamSourceEntity>()

        override suspend fun currentMediaUri(): String? = currentUri

        override suspend fun play(source: StreamSourceEntity): Boolean {
            if (!playResult) return false
            played += source
            currentUri = source.url
            return true
        }
    }

    private class FakeResumeRepository : StreamResumeStateRepository {
        var state: StreamResumeState? = null
        override suspend fun save(state: StreamResumeState) {
            this.state = state
        }

        override suspend fun get(): StreamResumeState? = state
        override suspend fun clear() {
            state = null
        }
    }

    private class FakePrompter : RemoteConsentPrompter {
        var accept = false
        var asked = 0
        override suspend fun ask(controllerName: String, handler: RemoteVerbHandler, args: JsonObject): Boolean {
            asked++
            return accept
        }
    }

    private class FakeControlRepository : RemoteControlRepository {
        override val listening = MutableStateFlow(false)
        override val grants = MutableStateFlow<List<RemoteControllerGrant>>(emptyList())
        override val recentLog: Flow<List<RemoteCommandLogEntry>> = MutableStateFlow(emptyList())
        private val ring = mutableMapOf<String, RemoteCommandAnswer>()

        override suspend fun setListening(on: Boolean) {
            listening.value = on
        }

        override suspend fun grant(deviceId: String, deviceName: String) {
            grants.value = grants.value + RemoteControllerGrant(deviceId, deviceName)
        }

        override suspend fun revoke(deviceId: String) {
            grants.value = grants.value.filterNot { it.deviceId == deviceId }
        }

        override suspend fun setClassMode(deviceId: String, riskClass: RemoteRiskClass, mode: RemoteConsentMode?) {
            grants.value = grants.value.map {
                if (it.deviceId != deviceId) it else it.copy(classes = it.classes + (riskClass to requireNotNull(mode)))
            }
        }

        override suspend fun findAnswered(controllerId: String, requestId: String) = ring["$controllerId/$requestId"]

        override suspend fun recordAnswered(
            controllerId: String,
            requestId: String,
            answer: RemoteCommandAnswer,
            keepUntilMillis: Long,
        ) {
            ring["$controllerId/$requestId"] = answer
        }

        override suspend fun appendLog(entry: RemoteCommandLogEntry) = Unit
    }
}
