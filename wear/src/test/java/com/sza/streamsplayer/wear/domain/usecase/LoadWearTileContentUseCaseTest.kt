package com.sza.streamsplayer.wear.domain.usecase

import com.sza.streamsplayer.wear.domain.model.WearLaunchTarget
import com.sza.streamsplayer.wear.domain.model.WearStreamChannel
import com.sza.streamsplayer.wear.domain.model.WearTileContent
import com.sza.streamsplayer.wear.domain.model.WearTileKind
import com.sza.streamsplayer.wear.domain.model.WearTileTargetRef
import com.sza.streamsplayer.wear.domain.model.streamTargetRef
import com.sza.streamsplayer.wear.domain.repository.WearStreamChannelRepository
import com.sza.streamsplayer.wear.domain.repository.WearTileAssignmentRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * S0114: the streams-only loader of the STREAM tile - unassigned, target missing and assigned, with the
 * channel matched through normalizeWearStreamUrl. An own test: the donor's loader covers five kinds.
 */
class LoadWearTileContentUseCaseTest {

    private class FakeTileAssignmentRepository(
        private val assignment: WearTileTargetRef?
    ) : WearTileAssignmentRepository {
        override suspend fun assignmentFor(kind: WearTileKind): WearTileTargetRef? = assignment

        override suspend fun assign(kind: WearTileKind, ref: WearTileTargetRef) {
            error("the loader never assigns")
        }
    }

    private class FakeStreamChannelRepository(
        private val catalog: List<WearStreamChannel>
    ) : WearStreamChannelRepository {
        override suspend fun getAllChannels(): List<WearStreamChannel> = catalog

        override fun observeChannels(): Flow<List<WearStreamChannel>> {
            error("the loader never observes")
        }

        override suspend fun saveChannels(channels: List<WearStreamChannel>) {
            error("the loader never saves")
        }

        override suspend fun clear() {
            error("the loader never clears")
        }

        override suspend fun upsertChannel(channel: WearStreamChannel): Boolean {
            error("the loader never upserts")
        }
    }

    private fun channel(name: String, url: String) = WearStreamChannel(
        id = name,
        name = name,
        url = url,
        mediaKind = "AUDIO"
    )

    private fun load(
        assignment: WearTileTargetRef?,
        catalog: List<WearStreamChannel>
    ): WearTileContent {
        val useCase = LoadWearTileContentUseCase(
            tileAssignmentRepository = FakeTileAssignmentRepository(assignment),
            wearStreamChannelRepository = FakeStreamChannelRepository(catalog)
        )
        return runBlocking { useCase.invoke(WearTileKind.STREAM) }
    }

    @Test
    fun `no assignment gives Unassigned for the STREAM kind`() {
        val content = load(
            assignment = null,
            catalog = listOf(channel("Jazz", "https://jazz.example/live"))
        )

        assertEquals(WearTileContent.Unassigned(WearTileKind.STREAM), content)
    }

    @Test
    fun `an assignment whose channel is gone gives TargetMissing`() {
        val content = load(
            assignment = streamTargetRef("https://gone.example/live"),
            catalog = listOf(channel("Jazz", "https://jazz.example/live"))
        )

        assertEquals(WearTileContent.TargetMissing(WearTileKind.STREAM), content)
    }

    @Test
    fun `a channel matched through normalization gives Assigned with its name url and Open target`() {
        val assignment = streamTargetRef("https://radio.example/live")

        val content = load(
            assignment = assignment,
            catalog = listOf(
                channel("Other", "https://other.example/live"),
                channel("Radio", "HTTPS://Radio.Example:443/live/")
            )
        )

        assertEquals(
            WearTileContent.Assigned(
                title = "Radio",
                subtitle = "HTTPS://Radio.Example:443/live/",
                launchTarget = WearLaunchTarget.Open(assignment)
            ),
            content
        )
    }
}
