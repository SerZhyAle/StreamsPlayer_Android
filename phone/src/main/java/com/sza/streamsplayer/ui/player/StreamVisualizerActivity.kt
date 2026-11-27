package com.sza.streamsplayer.ui.player

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.extractor.metadata.icy.IcyInfo
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.streamsplayer.R
import com.sza.streamsplayer.core.playback.NowPlayingMetadata
import com.sza.streamsplayer.core.playback.SleepTimerManager
import com.sza.streamsplayer.core.playback.SleepTimerPlan
import com.sza.streamsplayer.core.playback.SleepTimerState
import com.sza.streamsplayer.core.util.LocaleHelper
import com.sza.streamsplayer.data.local.db.StreamSourceEntity
import com.sza.streamsplayer.databinding.ActivityStreamVisualizerBinding
import com.sza.streamsplayer.ui.common.help.HelpKeys
import com.sza.streamsplayer.ui.common.help.HelpOpenManager
import com.sza.streamsplayer.ui.common.help.HelpSurfaceIds
import com.sza.streamsplayer.ui.common.help.HelpTooltipManager
import com.sza.streamsplayer.ui.player.helpers.AudioServiceController
import com.sza.streamsplayer.ui.streams.SleepTimerBottomSheet
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * S0106: the audio visualizer screen - FastMediaSorter's stream music visualizer player (its S1143), opened for a radio
 * channel when the "Show radio as a visualizer" setting is on. The radio keeps playing in [AudioPlaybackService], started
 * by the catalog's inline player as before; this screen only connects a controller to that session, so closing it never
 * stops the sound and the video player is untouched.
 *
 * The WAVE-PARTICLES animation ([com.sza.streamsplayer.ui.player.helpers.AudioWaveParticleView]) runs while the radio
 * plays and holds its last frame while it is paused (section 5, an audio player backdrop: ambient intent, no tuning).
 * The screen shows the ICY track of the station, and carries play and pause, the sleep timer, share, the channel
 * information and help. Lyrics are not part of it (owner decision of 2026-11-14).
 */
@AndroidEntryPoint
class StreamVisualizerActivity : AppCompatActivity() {

    @Inject lateinit var sleepTimerManager: SleepTimerManager

    private lateinit var binding: ActivityStreamVisualizerBinding
    private lateinit var audioController: AudioServiceController

    private var channelUrl = ""
    private var channelTitle = ""
    private var attachedPlayer: Player? = null
    private var nowPlaying: NowPlayingMetadata? = null
    private var sessionDrawn = false

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            renderPlaying(isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
                renderPlaying(false)
            }
        }

        override fun onMetadata(metadata: Metadata) {
            for (i in 0 until metadata.length()) {
                val entry = metadata.get(i)
                if (entry is IcyInfo) {
                    showTrack(entry.title?.takeIf { it.isNotBlank() }?.let(NowPlayingMetadata::parse))
                }
            }
        }

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            val title = mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() }
            // The service names the item after the channel until the station sends a track title.
            if (title == null || title == channelTitle) {
                showTrack(null)
                return
            }
            val artist = mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() }
            showTrack(if (artist != null) NowPlayingMetadata(artist = artist, title = title) else NowPlayingMetadata.parse(title))
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.applyLocale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.sza.streamsplayer.core.util.ThemeModeStore.applyThemeOverlay(this)
        super.onCreate(savedInstanceState)
        binding = ActivityStreamVisualizerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        readIntent(intent)
        audioController = AudioServiceController(applicationContext)
        setupControls()
        observeSleepTimer()
        showTrack(null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
        showTrack(null)
    }

    override fun onStart() {
        super.onStart()
        audioController.connect(onFailed = { Timber.w("StreamVisualizerActivity: the audio service could not be reached") }) { player ->
            runOnUiThread { attach(player) }
        }
    }

    override fun onStop() {
        detach()
        binding.visualizerView.pauseAnimation()
        super.onStop()
    }

    override fun onDestroy() {
        binding.visualizerView.stopAndReset()
        audioController.release()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (HelpKeys.handle(this, HelpSurfaceIds.VISUALIZER, event)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun readIntent(intent: Intent) {
        channelUrl = intent.getStringExtra(EXTRA_CHANNEL_URL).orEmpty()
        channelTitle = intent.getStringExtra(EXTRA_CHANNEL_TITLE).orEmpty()
        binding.tvChannelTitle.text = channelTitle
    }

    private fun setupControls() {
        binding.btnBack.setOnClickListener { finish() }
        binding.btnPlayPause.setOnClickListener { togglePlayPause() }
        binding.btnShare.setOnClickListener { shareChannel() }
        binding.btnStreamInfo.setOnClickListener { showStreamInfo() }
        binding.btnSleepTimer.setOnClickListener {
            SleepTimerBottomSheet.newInstance().show(supportFragmentManager, SleepTimerBottomSheet.TAG)
        }
        binding.btnHelp.setOnClickListener { HelpOpenManager.open(this, HelpSurfaceIds.VISUALIZER) }
        TooltipCompat.setTooltipText(binding.btnHelp, HelpTooltipManager.tooltipText(this))
    }

    private fun attach(player: Player) {
        if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        if (attachedPlayer === player) return
        detach()
        attachedPlayer = player
        Timber.d("S0106: visualizer attached to the audio session, playing=%b", player.isPlaying)
        player.addListener(playerListener)
        playerListener.onMediaMetadataChanged(player.mediaMetadata)
        // A screen opened on a paused radio shows one settled frame rather than an empty field; once a session
        // has drawn, a return to the screen keeps the frame the animation paused on.
        if (!player.isPlaying && !sessionDrawn) binding.visualizerView.renderFreshStaticFrame()
        sessionDrawn = true
        renderPlaying(player.isPlaying)
    }

    private fun detach() {
        attachedPlayer?.removeListener(playerListener)
        attachedPlayer = null
    }

    private fun togglePlayPause() {
        val player = attachedPlayer ?: return
        if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
    }

    private fun renderPlaying(isPlaying: Boolean) {
        if (isPlaying) binding.visualizerView.startAnimation() else binding.visualizerView.pauseAnimation()
        binding.btnPlayPause.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        binding.btnPlayPause.contentDescription = getString(if (isPlaying) R.string.action_pause else R.string.action_play)
    }

    private fun showTrack(track: NowPlayingMetadata?) {
        nowPlaying = track
        binding.tvTrackTitle.text = track?.title ?: channelTitle
        binding.tvTrackArtist.text = track?.artist.orEmpty()
        binding.tvTrackArtist.isVisible = !track?.artist.isNullOrBlank()
    }

    private fun shareChannel() {
        if (channelUrl.isBlank()) return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, channelUrl)
        }
        startActivity(Intent.createChooser(send, channelTitle))
    }

    private fun showStreamInfo() {
        val lines = buildList {
            add(getString(R.string.visualizer_info_address, channelUrl))
            nowPlaying?.let { track ->
                val text = listOfNotNull(track.artist, track.title).joinToString(" - ")
                add(getString(R.string.visualizer_info_now_playing, text))
            }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(channelTitle)
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton(R.string.action_close, null)
            .show()
    }

    private fun observeSleepTimer() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                sleepTimerManager.timerState.collect { state ->
                    when (state) {
                        is SleepTimerState.Active -> {
                            val formatted = SleepTimerPlan.formatRemaining(state.remainingMillis)
                            binding.btnSleepTimer.text = formatted
                            binding.btnSleepTimer.contentDescription = getString(R.string.sleep_timer_set_desc, formatted)
                        }
                        SleepTimerState.Inactive -> {
                            binding.btnSleepTimer.text = ""
                            binding.btnSleepTimer.contentDescription = getString(R.string.sleep_timer)
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_CHANNEL_URL = "extra_channel_url"
        const val EXTRA_CHANNEL_TITLE = "extra_channel_title"

        fun createIntent(context: Context, channel: StreamSourceEntity): Intent =
            Intent(context, StreamVisualizerActivity::class.java).apply {
                putExtra(EXTRA_CHANNEL_URL, channel.url)
                putExtra(EXTRA_CHANNEL_TITLE, channel.title)
            }
    }
}
