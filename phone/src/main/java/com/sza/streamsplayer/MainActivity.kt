package com.sza.streamsplayer

import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.streamsplayer.core.network.NetworkContextAnalyzer
import com.sza.streamsplayer.core.orientation.isWideLayout
import com.sza.streamsplayer.core.playback.SleepTimerManager
import com.sza.streamsplayer.core.playback.SleepTimerPlan
import com.sza.streamsplayer.core.playback.SleepTimerState
import com.sza.streamsplayer.core.playback.resilience.StreamFailureReason
import com.sza.streamsplayer.core.streams.FaviconAtlasSlicer
import com.sza.streamsplayer.data.util.StreamAddressSecurity
import com.sza.streamsplayer.core.util.ThemeModeStore
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorInput
import com.sza.streamsplayer.data.broadcast.BroadcastDescriptorStore
import com.sza.streamsplayer.data.local.db.StreamSourceEntity
import com.sza.streamsplayer.data.repository.StreamSourceRepository
import com.sza.streamsplayer.data.repository.streams.ChannelPreviewAtlasStore
import com.sza.streamsplayer.data.repository.streams.FaviconAtlasStore
import com.sza.streamsplayer.data.repository.streams.StreamFrameCache
import com.sza.streamsplayer.data.repository.streams.StreamFramePersistentStore
import com.sza.streamsplayer.data.repository.streams.StreamLogoAtlasStore
import com.sza.streamsplayer.databinding.ActivityMainBinding
import com.sza.streamsplayer.databinding.DialogAddStreamBinding
import com.sza.streamsplayer.distribution.Distribution
import com.sza.streamsplayer.domain.delivery.ArtworkManifestSource
import com.sza.streamsplayer.domain.delivery.DeliverableInventory
import com.sza.streamsplayer.domain.delivery.DeliverableSet
import com.sza.streamsplayer.domain.model.DisplayMode
import com.sza.streamsplayer.domain.repository.SettingsRepository
import com.sza.streamsplayer.domain.streams.StreamFrameIngestor
import com.sza.streamsplayer.domain.usecase.SendStreamToWatchUseCase
import com.sza.streamsplayer.domain.usecase.streams.PinnedStreamMove
import com.sza.streamsplayer.domain.usecase.streams.StreamMediaKindClassifier
import com.sza.streamsplayer.domain.usecase.streams.WatchBroadcastStartUseCase
import com.sza.streamsplayer.ui.broadcast.BroadcastControlActivity
import com.sza.streamsplayer.ui.common.help.DialogHelpEntryManager
import com.sza.streamsplayer.ui.common.help.HelpKeys
import com.sza.streamsplayer.ui.common.help.HelpOpenManager
import com.sza.streamsplayer.ui.common.help.HelpSurfaceIds
import com.sza.streamsplayer.ui.common.help.HelpTooltipManager
import com.sza.streamsplayer.ui.common.support.MediaExchangePortalDialog
import com.sza.streamsplayer.ui.common.widget.CollapsibleSectionsManager
import com.sza.streamsplayer.ui.dialog.DialogKeyboardDelegate
import com.sza.streamsplayer.ui.exchange.ExchangeActivity
import com.sza.streamsplayer.ui.exchange.ExchangeReceiverRuntime
import com.sza.streamsplayer.ui.main.helpers.StartupBrandFrameManager
import com.sza.streamsplayer.ui.player.AudioPlaybackService
import com.sza.streamsplayer.ui.player.FullscreenPlayerActivity
import com.sza.streamsplayer.ui.player.StreamVisualizerActivity
import com.sza.streamsplayer.ui.player.helpers.AudioServiceController
import com.sza.streamsplayer.ui.scanner.ScanQrContract
import com.sza.streamsplayer.ui.scanner.ScanResult
import com.sza.streamsplayer.ui.settings.SettingsActivity
import com.sza.streamsplayer.ui.streams.ChannelPreviewAtlasSlicer
import com.sza.streamsplayer.ui.streams.RecentlyPlayedBottomSheet
import com.sza.streamsplayer.ui.streams.SleepTimerBottomSheet
import com.sza.streamsplayer.ui.streams.StreamEditDialog
import com.sza.streamsplayer.ui.streams.StreamGridAdapter
import com.sza.streamsplayer.ui.streams.StreamLogoAtlasSlicer
import com.sza.streamsplayer.ui.streams.StreamRemoveConfirmation
import com.sza.streamsplayer.ui.streams.StreamSourceAdapter
import com.sza.streamsplayer.ui.streams.StreamTilePackReader
import com.sza.streamsplayer.ui.streams.StreamTitleFormatter
import com.sza.streamsplayer.ui.streams.StreamUnavailableDialog
import com.sza.streamsplayer.ui.streams.StreamsViewModel
import com.sza.streamsplayer.ui.streams.artworkIndexIsOutOfStep
import com.sza.streamsplayer.ui.streams.helpers.BroadcastLinkOpenManager
import com.sza.streamsplayer.ui.streams.helpers.StreamAtlasPromptManager
import com.sza.streamsplayer.ui.streams.helpers.StreamBroadcastPasswordPromptManager
import com.sza.streamsplayer.ui.streams.helpers.StreamBroadcastWaitManager
import com.sza.streamsplayer.ui.streams.helpers.StreamCatalogInputManager
import com.sza.streamsplayer.ui.streams.helpers.StreamDeviceBroadcastsManager
import com.sza.streamsplayer.ui.streams.helpers.StreamFrameSnapshotManager
import com.sza.streamsplayer.ui.streams.helpers.StreamGridModeManager
import com.sza.streamsplayer.ui.streams.helpers.StreamHealthProbeManager
import com.sza.streamsplayer.ui.streams.helpers.StreamInfoDialogManager
import com.sza.streamsplayer.ui.streams.helpers.StreamInlineAudioCallbacks
import com.sza.streamsplayer.ui.streams.helpers.StreamInlineAudioManager
import com.sza.streamsplayer.ui.streams.helpers.StreamInlineAudioViews
import com.sza.streamsplayer.ui.streams.helpers.StreamScrollButtonManager
import com.sza.streamsplayer.ui.streams.helpers.StreamShortcutPinManager
import com.sza.streamsplayer.ui.streams.helpers.StreamsCommandLabelManager
import com.sza.streamsplayer.ui.streams.helpers.StreamsControlsPlacementManager
import com.sza.streamsplayer.ui.streams.helpers.StreamsFilterDialogManager
import com.sza.streamsplayer.ui.streams.helpers.StreamsMediaKindTriggerManager
import com.sza.streamsplayer.ui.streams.helpers.StreamsSectionsManager
import com.sza.streamsplayer.util.showBoundToHost
import com.sza.streamsplayer.utils.applySystemBarInsetPadding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.IOException
import java.util.UUID
import javax.inject.Inject

@UnstableApi
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    @Inject lateinit var distribution: Distribution
    @Inject lateinit var faviconStore: FaviconAtlasStore
    @Inject lateinit var channelPreviewStore: ChannelPreviewAtlasStore
    @Inject lateinit var streamLogoStore: StreamLogoAtlasStore
    @Inject lateinit var deliverableInventory: DeliverableInventory
    @Inject lateinit var artworkManifest: ArtworkManifestSource
    @Inject lateinit var broadcastLinkOpener: BroadcastLinkOpenManager
    @Inject lateinit var descriptorStore: BroadcastDescriptorStore
    @Inject lateinit var watchBroadcastStart: WatchBroadcastStartUseCase
    @Inject lateinit var streamRepository: StreamSourceRepository
    @Inject lateinit var mediaKindClassifier: StreamMediaKindClassifier
    @Inject lateinit var sleepTimerManager: SleepTimerManager
    @Inject lateinit var networkContextAnalyzer: NetworkContextAnalyzer
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var streamFrameCache: StreamFrameCache
    @Inject lateinit var streamFramePersistentStore: StreamFramePersistentStore
    @Inject lateinit var streamFrameIngestor: StreamFrameIngestor
    @Inject lateinit var sendStreamToWatch: SendStreamToWatchUseCase

    private var visualizeAudioAsMusic = false
    private lateinit var appliedThemeMode: ThemeModeStore.Mode

    private val viewModel: StreamsViewModel by viewModels()

    private val broadcastPasswordPrompt by lazy { StreamBroadcastPasswordPromptManager(this) }
    private val broadcastWaitManager by lazy {
        StreamBroadcastWaitManager(this) { url -> watchBroadcastStart(url) }
    }
    private val filterDialogManager by lazy { StreamsFilterDialogManager(this) }
    private val infoDialogManager by lazy {
        StreamInfoDialogManager(
            context = this,
            healthProbe = { healthProbe },
            inlineAudio = { if (::inlineAudioManager.isInitialized) inlineAudioManager else null },
            playOutcome = { viewModel.playOutcomes.value[it.id] },
        )
    }

    private val healthProbe by lazy {
        StreamHealthProbeManager(
            context = applicationContext,
            scope = lifecycleScope,
            hasNetwork = { networkContextAnalyzer.hasAnyNetwork() },
            onStatus = { id, ok -> viewModel.recordStreamProbeOutcome(id, ok) },
        )
    }

    private val importBroadcastFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) readAndImportBroadcastUri(uri)
    }

    private val importBroadcastQrLauncher = registerForActivityResult(ScanQrContract()) { result ->
        when (result) {
            is ScanResult.Text -> importBroadcast(result.text)
            ScanResult.Denied -> Toast.makeText(this, R.string.qr_scanner_permission_denied_message, Toast.LENGTH_LONG).show()
            ScanResult.NoCamera -> Toast.makeText(this, R.string.qr_scanner_no_camera_message, Toast.LENGTH_LONG).show()
            ScanResult.Cancelled -> Unit
        }
    }

    private var _binding: ActivityMainBinding? = null
    private val binding get() = _binding!!

    private lateinit var catalogInput: StreamCatalogInputManager
    private lateinit var inlineAudioManager: StreamInlineAudioManager
    private lateinit var audioController: AudioServiceController
    private lateinit var atlasSlicer: FaviconAtlasSlicer

    private lateinit var listAdapter: StreamSourceAdapter
    private lateinit var pinnedListAdapter: StreamSourceAdapter
    private lateinit var gridAdapter: StreamGridAdapter
    private lateinit var pinnedGridAdapter: StreamGridAdapter
    private lateinit var mainSnapshotManager: StreamFrameSnapshotManager
    private lateinit var pinnedSnapshotManager: StreamFrameSnapshotManager
    private lateinit var mainGridMode: StreamGridModeManager
    private lateinit var pinnedGridMode: StreamGridModeManager
    private lateinit var sectionsManager: StreamsSectionsManager
    private lateinit var deviceBroadcastsManager: StreamDeviceBroadcastsManager
    private lateinit var controlsPlacement: StreamsControlsPlacementManager
    private lateinit var commandLabels: StreamsCommandLabelManager
    private lateinit var mediaKindTriggers: StreamsMediaKindTriggerManager
    private lateinit var scrollButtons: StreamScrollButtonManager

    private var appliedDisplayMode: DisplayMode? = null
    private var pendingScrollTarget: Int? = null
    private var scrollRestored = false
    private var catalogBanner: View? = null

    private var faviconCoords: Map<String, Int> = emptyMap()
    private var previewCoords: Map<String, Int> = emptyMap()
    private var logoCoords: Map<String, Int> = emptyMap()

    private val previewSlicer by lazy {
        ChannelPreviewAtlasSlicer(
            { channelPreviewStore.atlasFile() },
            StreamTilePackReader({ channelPreviewStore.tilePackFile() }, StreamTilePackReader.budgetBytes(this)),
        )
    }
    private val logoSlicer by lazy {
        StreamLogoAtlasSlicer(
            { streamLogoStore.atlasFile() },
            StreamTilePackReader({ streamLogoStore.tilePackFile() }, StreamTilePackReader.budgetBytes(this)),
        )
    }

    private val previewPromptManager by lazy {
        StreamAtlasPromptManager(
            deliverableInventory,
            lifecycleScope,
            DeliverableSet.CHANNEL_PREVIEW_ATLAS,
            R.string.streams_atlas_prompt_message,
            R.string.streams_atlas_prompt_title,
            artworkManifest,
            ::reloadPreviewTiles,
        )
    }
    private val logoPromptManager by lazy {
        StreamAtlasPromptManager(
            deliverableInventory,
            lifecycleScope,
            DeliverableSet.STREAM_LOGO_ATLAS,
            R.string.streams_logo_prompt_message,
            R.string.streams_logo_prompt_title,
            artworkManifest,
            ::reloadLogoTiles,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedThemeMode = ThemeModeStore.read(this)
        ThemeModeStore.applyThemeOverlay(this)
        super.onCreate(savedInstanceState)
        _binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        Timber.d("STRMOB-0204: FMS_A catalog shell active (theme=%s)", appliedThemeMode.key)

        if (savedInstanceState == null) {
            StartupBrandFrameManager.attach(this)
        }

        binding.streamMiniControl.applySystemBarInsetPadding(
            applyLeft = false,
            applyTop = false,
            applyRight = false,
            applyBottom = true,
            useStatusBarHeightFallback = false,
        )
        binding.tvMiniTitle.isSelected = true

        audioController = AudioServiceController(this)
        atlasSlicer = FaviconAtlasSlicer { faviconStore.atlasFile() }

        setupInlineAudio()
        setupListsAndSections()
        setupToolbarAndControls()
        setupSleepTimer()
        setupCatalogInput()

        lifecycleScope.launch {
            settingsRepository.getSettings().collectLatest { visualizeAudioAsMusic = it.visualizeAudioAsMusic }
        }

        // S4756: park initial focus on Filter so soft keyboard stays closed, then clear touch-focusable
        // after first layout so the first tap opens the dialog immediately.
        binding.btnFilter.post { binding.btnFilter.isFocusableInTouchMode = false }

        applyOrientationLayout(isWideLayout())
        observeViewModel()
        viewModel.onScreenOpened()
        loadFaviconCoords()
        handleIncomingIntent(intent)
        restoreBackgroundRadio()

        val serviceRunning = AudioPlaybackService.isRunning
        Timber.d("STRMOB-0177: cold-start resume gate savedNull=%b serviceRunning=%b", savedInstanceState == null, serviceRunning)
        if (savedInstanceState == null && intent?.action == Intent.ACTION_MAIN && !serviceRunning) {
            lifecycleScope.launch {
                viewModel.takeResumableStream()?.let { source ->
                    Timber.d("S0128: resuming the last station on cold start")
                    handleChannelClick(source)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val currentTheme = ThemeModeStore.read(this)
        if (currentTheme != appliedThemeMode) {
            recreate()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientationLayout(newConfig.isWideLayout())
        sectionsManager.onConfigurationChanged()
        scrollButtons.updateVisibility()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (HelpKeys.handle(this, HelpSurfaceIds.CATALOG, event)) return true
        if (::catalogInput.isInitialized && catalogInput.handleKeyEvent(event, currentFocus)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (::catalogInput.isInitialized && catalogInput.handleMotionEvent(event, currentFocus)) return true
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        viewModel.onScreenVisible(true)
        lifecycleScope.launch {
            if (artworkIndexIsOutOfStep(previewCoords.isNotEmpty(), channelPreviewStore.isInstalled())) {
                reloadPreviewTiles()
            }
            if (artworkIndexIsOutOfStep(logoCoords.isNotEmpty(), streamLogoStore.isInstalled())) {
                reloadLogoTiles()
            }
        }
    }

    override fun onStop() {
        cancelHealthProbe()
        sectionsManager.stop()
        (binding.rvStreams.layoutManager as? LinearLayoutManager)
            ?.findFirstVisibleItemPosition()
            ?.takeIf { it >= 0 }
            ?.let { viewModel.onScrollPositionChanged(it) }
        viewModel.onScreenVisible(false)
        super.onStop()
    }

    override fun onDestroy() {
        broadcastPasswordPrompt.close()
        // Before the engine below is released, so a measurement never outlives its window.
        infoDialogManager.dismiss()
        super.onDestroy()
        inlineAudioManager.release()
        _binding = null
    }

    private fun setupInlineAudio() {
        inlineAudioManager = StreamInlineAudioManager(
            lifecycleOwner = this,
            views = StreamInlineAudioViews(
                miniControl = binding.streamMiniControl,
                titleView = binding.tvMiniTitle,
                playStopButton = binding.btnMiniPlayStop,
                iconView = binding.ivRadioFavicon,
                closeButton = binding.btnMiniStop,
                sleepTimerButton = binding.btnSleepTimer,
            ),
            audioController = audioController,
            callbacks = StreamInlineAudioCallbacks(
                onPlayingChanged = { id ->
                    listAdapter.setPlayingId(id)
                    pinnedListAdapter.setPlayingId(id)
                    if (id == null) {
                        gridAdapter.setNowPlaying(null, null)
                        pinnedGridAdapter.setNowPlaying(null, null)
                        binding.ivRadioFavicon.setImageDrawable(null)
                        binding.ivRadioFavicon.isVisible = false
                    } else {
                        updateMiniBarFavicon(id)
                    }
                },
                onPausedChanged = { paused ->
                    listAdapter.setPlayingPaused(paused)
                    pinnedListAdapter.setPlayingPaused(paused)
                },
                onNowPlayingChanged = { playingId, track ->
                    gridAdapter.setNowPlaying(playingId, track)
                    pinnedGridAdapter.setNowPlaying(playingId, track)
                },
                onPlaybackStateChanged = { source, isPlaying ->
                    if (isPlaying) source?.let(viewModel::persistStreamResume) else viewModel.clearStreamResume()
                },
                onSuccess = { source ->
                    viewModel.recordStreamPlaySuccess(source.id)
                },
                onError = { source, reason ->
                    showStreamUnavailable(source, reason)
                },
                onManualFullStop = {
                    sleepTimerManager.cancel()
                },
                onPasswordRequired = { source ->
                    broadcastPasswordPrompt.show(refused = true) { password ->
                        viewModel.onBroadcastPasswordEntered(source, password)
                    }
                },
            ),
        )
    }

    private fun updateMiniBarFavicon(playingId: String) {
        val source = viewModel.state.value.sources.firstOrNull { it.id == playingId }
        val url = source?.url
        val index = url?.let { faviconCoords[it] }
        if (index == null) {
            binding.ivRadioFavicon.isVisible = false
            return
        }
        lifecycleScope.launch {
            val bitmap: Bitmap? = atlasSlicer.tileFor(index)
            if (inlineAudioManager.playingId != playingId) return@launch
            if (bitmap != null) {
                binding.ivRadioFavicon.setImageBitmap(bitmap)
                binding.ivRadioFavicon.isVisible = true
            } else {
                binding.ivRadioFavicon.isVisible = false
            }
        }
    }

    private fun setupListsAndSections() {
        val faviconResolver: (String) -> Int? = { url -> faviconCoords[url] }
        val faviconLoader: suspend (Int) -> Bitmap? = { index -> atlasSlicer.tileFor(index) }
        val previewLoader: suspend (String) -> Bitmap? = { url -> previewCoords[url]?.let { previewSlicer.tileFor(it) } }
        val logoLoader: suspend (String) -> Bitmap? = { url -> logoCoords[url]?.let { logoSlicer.tileFor(it) } }

        mainSnapshotManager = StreamFrameSnapshotManager(
            context = applicationContext,
            cache = streamFrameCache,
            scope = lifecycleScope,
            frameIngestor = streamFrameIngestor,
            hostProvider = { _binding?.streamCaptureHost },
            hasNetwork = { networkContextAnalyzer.hasAnyNetwork() },
        )
        pinnedSnapshotManager = StreamFrameSnapshotManager(
            context = applicationContext,
            cache = streamFrameCache,
            scope = lifecycleScope,
            frameIngestor = streamFrameIngestor,
            hostProvider = { _binding?.streamCaptureHostPinned },
            hasNetwork = { networkContextAnalyzer.hasAnyNetwork() },
        )

        listAdapter = createListAdapter(faviconResolver, faviconLoader)
        pinnedListAdapter = createListAdapter(faviconResolver, faviconLoader)
        gridAdapter = createGridAdapter(mainSnapshotManager, faviconResolver, faviconLoader, previewLoader, logoLoader)
        pinnedGridAdapter = createGridAdapter(pinnedSnapshotManager, faviconResolver, faviconLoader, previewLoader, logoLoader)

        val cancelProbeOnDrag = object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) cancelHealthProbe()
            }
        }
        binding.rvStreams.addOnScrollListener(cancelProbeOnDrag)
        binding.rvStreamsPinned.addOnScrollListener(cancelProbeOnDrag)

        pinnedGridMode = StreamGridModeManager(
            recyclerView = binding.rvStreamsPinned,
            swipeRefresh = binding.swipeStreamsPinned,
            listAdapter = pinnedListAdapter,
            gridAdapter = pinnedGridAdapter,
            snapshotManager = pinnedSnapshotManager,
            cache = streamFrameCache,
            persistentStore = streamFramePersistentStore,
            lifecycleOwner = this,
            resources = resources,
            onToggleIconChanged = {},
            onStreamOutcome = { id, ok -> viewModel.recordStreamProbeOutcome(id, ok) },
        )
        mainGridMode = StreamGridModeManager(
            recyclerView = binding.rvStreams,
            swipeRefresh = binding.swipeStreams,
            listAdapter = listAdapter,
            gridAdapter = gridAdapter,
            snapshotManager = mainSnapshotManager,
            cache = streamFrameCache,
            persistentStore = streamFramePersistentStore,
            lifecycleOwner = this,
            resources = resources,
            onToggleIconChanged = { mode -> updateDisplayToggleMenuItem(mode) },
            onStreamOutcome = { id, ok -> viewModel.recordStreamProbeOutcome(id, ok) },
        )

        val collapsible = CollapsibleSectionsManager(this)
        deviceBroadcastsManager = StreamDeviceBroadcastsManager(
            section = binding.streamsDevicesSection,
            status = binding.tvDevicesStatus,
            list = binding.streamsDevicesList,
            portalLink = binding.btnDevicesPortal,
            onChosen = { row -> viewModel.onLiveSelected(row) },
            onPortalLink = {
                MediaExchangePortalDialog().show(supportFragmentManager, "media_exchange_portal")
            },
        )
        collapsible.register(
            header = binding.streamsDevicesHeader,
            container = binding.streamsDevicesBody,
            key = KEY_SECTION_DEVICES,
            defaultExpanded = false,
        ) { expanded ->
            viewModel.onDeviceBroadcastsExpanded(expanded)
        }

        sectionsManager = StreamsSectionsManager(
            sections = collapsible,
            pinnedSection = binding.streamsPinnedSection,
            pinnedHeader = binding.streamsPinnedHeader,
            pinnedBody = binding.streamsPinnedBody,
            mainSection = binding.streamsMainSection,
            mainHeader = binding.streamsMainHeader,
            mainBody = binding.streamsMainBody,
            pinnedGridMode = pinnedGridMode,
            mainGridMode = mainGridMode,
        )

        scrollButtons = StreamScrollButtonManager(
            recyclerView = binding.rvStreams,
            fabScrollToTop = binding.fabStreamsScrollToTop,
            fabPageUp = binding.fabStreamsPageUp,
            fabPageDown = binding.fabStreamsPageDown,
            fabScrollToBottom = binding.fabStreamsScrollToBottom,
        ).also { it.attach() }

        binding.btnEmptyAddUrl.setOnClickListener { showAddStreamDialog() }
        binding.btnEmptyImport.setOnClickListener { showImportChooser() }
    }

    private fun createListAdapter(
        faviconResolver: (String) -> Int?,
        faviconLoader: suspend (Int) -> Bitmap?,
    ): StreamSourceAdapter = StreamSourceAdapter(
        onPlay = ::handleChannelClick,
        onPin = { viewModel.onPin(it) },
        onRemove = ::confirmRemoveChannel,
        onMoveUp = { viewModel.onMovePinned(it, PinnedStreamMove.UP) },
        onMoveDown = { viewModel.onMovePinned(it, PinnedStreamMove.DOWN) },
        onMoveToTop = { viewModel.onMovePinned(it, PinnedStreamMove.TO_TOP) },
        onAddShortcut = ::onAddShortcut,
        onEdit = ::showEditStreamDialog,
        onShareLink = ::onShareLink,
        onAboutChannel = { source -> infoDialogManager.show(source) },
        onSendToWatch = { source -> sendChannelToWatch(source, openNow = false) },
        onOpenOnWatch = { source -> sendChannelToWatch(source, openNow = true) },
        wearSendAvailable = { true },
        faviconResolver = faviconResolver,
        faviconTileLoader = faviconLoader,
        faviconScope = lifecycleScope,
    )

    private fun createGridAdapter(
        snapshotManager: StreamFrameSnapshotManager,
        faviconResolver: (String) -> Int?,
        faviconLoader: suspend (Int) -> Bitmap?,
        previewLoader: suspend (String) -> Bitmap?,
        logoLoader: suspend (String) -> Bitmap?,
    ): StreamGridAdapter = StreamGridAdapter(
        onPlay = ::handleChannelClick,
        onPin = { viewModel.onPin(it) },
        onRemove = ::confirmRemoveChannel,
        onMoveUp = { viewModel.onMovePinned(it, PinnedStreamMove.UP) },
        onMoveDown = { viewModel.onMovePinned(it, PinnedStreamMove.DOWN) },
        onMoveToTop = { viewModel.onMovePinned(it, PinnedStreamMove.TO_TOP) },
        onAddShortcut = ::onAddShortcut,
        onEdit = ::showEditStreamDialog,
        onShareLink = ::onShareLink,
        onAboutChannel = { source -> infoDialogManager.show(source) },
        onSendToWatch = { source -> sendChannelToWatch(source, openNow = false) },
        onOpenOnWatch = { source -> sendChannelToWatch(source, openNow = true) },
        wearSendAvailable = { true },
        frameProvider = { url -> streamFrameCache.get(url) },
        requestCapture = { url -> snapshotManager.request(url) },
        faviconResolver = faviconResolver,
        faviconTileLoader = faviconLoader,
        atlasPreviewLoader = previewLoader,
        logoTileLoader = logoLoader,
        faviconScope = lifecycleScope,
    )

    private fun setupToolbarAndControls() {
        mediaKindTriggers = StreamsMediaKindTriggerManager(
            videoButton = binding.btnMediaKindVideo,
            audioButton = binding.btnMediaKindAudio,
            ownButton = binding.btnMediaKindOwn,
            recentButton = binding.btnMediaKindRecent,
            onKindSelected = { kind ->
                cancelHealthProbe()
                viewModel.onMediaKindFilter(kind)
            },
        ).also { it.bind() }

        controlsPlacement = StreamsControlsPlacementManager(
            controls = binding.streamControls,
            headerHost = binding.headerControlsHost,
            searchField = binding.tilSearch,
            onOrientationApplied = { isLandscape ->
                mediaKindTriggers.render(viewModel.state.value.filter.mediaKind, isLandscape)
            },
        )

        commandLabels = StreamsCommandLabelManager(
            toolbar = binding.toolbar,
            menuRes = R.menu.menu_streams,
            labelledItemIds = listOf(
                R.id.action_stream_display_toggle,
                R.id.action_stream_import_catalog,
            ),
            reapplyFixups = ::reapplyToolbarMenuFixups,
        )

        binding.toolbar.setOnMenuItemClickListener { item -> handleToolbarItem(item.itemId) }
        reapplyToolbarMenuFixups()

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                cancelHealthProbe()
                viewModel.onQueryChanged(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        binding.btnFilter.setOnClickListener {
            cancelHealthProbe()
            filterDialogManager.show(viewModel.state.value) { col, cat, top, lang, ctry, kind, pinnedOnly ->
                viewModel.onApplyDialogFilters(col, cat, top, lang, ctry, kind, pinnedOnly)
            }
        }
        binding.btnSort.setOnClickListener {
            cancelHealthProbe()
            showSortDialog()
        }
    }

    private fun applyOrientationLayout(isLandscape: Boolean) {
        controlsPlacement.applyForOrientation(isLandscape)
        commandLabels.applyForOrientation(isLandscape)
    }

    private fun reapplyToolbarMenuFixups() {
        val onPrimary = MaterialColors.getColor(
            binding.toolbar,
            com.google.android.material.R.attr.colorOnPrimary,
        )
        val tint = ColorStateList.valueOf(onPrimary)
        val menu = binding.toolbar.menu
        listOf(
            R.id.action_stream_display_toggle,
            R.id.action_stream_import_catalog,
            R.id.action_help,
        ).forEach { id ->
            menu.findItem(id)?.iconTintList = tint
        }
        HelpTooltipManager.apply(this, menu.findItem(R.id.action_help))
        updateDisplayToggleMenuItem(viewModel.state.value.displayMode)
    }

    private fun updateDisplayToggleMenuItem(mode: DisplayMode) {
        val toggleItem = binding.toolbar.menu.findItem(R.id.action_stream_display_toggle) ?: return
        val isGrid = mode == DisplayMode.GRID
        toggleItem.setIcon(if (isGrid) R.drawable.ic_view_list else R.drawable.ic_view_grid)
        toggleItem.setTitle(if (isGrid) R.string.streams_view_list else R.string.streams_view_grid)
        val onPrimary = MaterialColors.getColor(
            binding.toolbar,
            com.google.android.material.R.attr.colorOnPrimary,
        )
        toggleItem.iconTintList = ColorStateList.valueOf(onPrimary)
    }

    private fun handleToolbarItem(itemId: Int): Boolean = when (itemId) {
        R.id.action_stream_display_toggle -> {
            cancelHealthProbe()
            viewModel.onToggleDisplayMode()
            true
        }
        R.id.action_stream_import_catalog -> {
            cancelHealthProbe()
            viewModel.onRefresh()
            true
        }
        R.id.action_stream_add -> {
            cancelHealthProbe()
            showAddStreamDialog()
            true
        }
        R.id.action_stream_import_url -> {
            showImportPlaylistDialog()
            true
        }
        R.id.action_stream_import_broadcast -> {
            showImportBroadcastDialog()
            true
        }
        R.id.action_stream_refresh -> {
            startHealthProbe()
            true
        }
        R.id.action_stream_recently_played -> {
            RecentlyPlayedBottomSheet.newInstance()
                .show(supportFragmentManager, RecentlyPlayedBottomSheet.TAG)
            true
        }
        R.id.action_stream_broadcast -> {
            BroadcastControlActivity.launch(this)
            true
        }
        R.id.action_stream_exchange -> {
            startActivity(Intent(this, ExchangeActivity::class.java))
            true
        }
        R.id.action_stream_portal -> {
            MediaExchangePortalDialog().show(supportFragmentManager, "media_exchange_portal")
            true
        }
        R.id.action_stream_settings -> {
            SettingsActivity.launch(this)
            true
        }
        R.id.action_stream_clear_downloaded -> {
            confirmClearDownloaded()
            true
        }
        R.id.action_help -> {
            HelpOpenManager.open(this, HelpSurfaceIds.CATALOG)
            true
        }
        else -> false
    }

    private fun setupCatalogInput() {
        catalogInput = StreamCatalogInputManager(
            root = binding.root,
            search = binding.etSearch,
            onContext = { focus ->
                openFocusedChannelOverflow(focus) || binding.toolbar.showOverflowMenu()
            },
        )
    }

    private fun openFocusedChannelOverflow(focus: View?): Boolean {
        var current: View? = focus
        while (current != null && current !== binding.root) {
            val overflow = current.findViewById<View>(R.id.btnOverflow)
                ?: current.findViewById<View>(R.id.btnGridOverflow)
            if (overflow != null && overflow.isVisible) {
                overflow.performClick()
                return true
            }
            current = current.parent as? View
        }
        return false
    }

    private fun setupSleepTimer() {
        binding.btnSleepTimer.setOnClickListener {
            SleepTimerBottomSheet.newInstance()
                .show(supportFragmentManager, SleepTimerBottomSheet.TAG)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                sleepTimerManager.timerState.collectLatest { state ->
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

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.state.collectLatest { state ->
                        renderState(state)
                    }
                }

                launch {
                    viewModel.playOutcomes.collectLatest { outcomes ->
                        listAdapter.playOutcomes = outcomes
                        pinnedListAdapter.playOutcomes = outcomes
                        gridAdapter.playOutcomes = outcomes
                        pinnedGridAdapter.playOutcomes = outcomes
                    }
                }

                launch {
                    viewModel.events.collectLatest { event ->
                        handleEvent(event)
                    }
                }
            }
        }
    }

    private fun renderState(state: StreamsViewModel.StreamsUiState) {
        if (appliedDisplayMode != state.displayMode) {
            appliedDisplayMode = state.displayMode
            sectionsManager.applyMode(state.displayMode, state.pinned, state.unpinned)
        } else {
            sectionsManager.submitList(state.pinned, state.unpinned)
        }

        deviceBroadcastsManager.render(state.deviceBroadcasts)
        sectionsManager.setSiblingTopicVisible(state.deviceBroadcasts.available)

        val isEmpty = state.pinned.isEmpty() && state.unpinned.isEmpty() && !state.isLoading
        binding.emptyStateView.isVisible = isEmpty && !(state.catalogMissing && state.isImporting)
        binding.tvEmpty.setText(
            when {
                state.own != null && state.own.filtered -> R.string.own_filtered_empty
                state.catalogMissing -> R.string.catalog_not_downloaded
                state.filter.hasActiveFilters -> R.string.no_channels_found
                else -> R.string.streams_empty
            },
        )
        binding.loadingProgressBar.isVisible = state.isLoading || state.isImporting
        renderCatalogOffer(state.catalogOffer)

        mediaKindTriggers.render(state.filter.mediaKind, isWideLayout())
        val hasFacetFilters = state.filter.collectionId != null ||
            state.filter.category != null ||
            state.filter.topic != null ||
            state.filter.language != null ||
            state.filter.country != null ||
            state.filter.pinnedOnly ||
            state.filter.mediaKind != StreamsViewModel.MediaKindFilter.ALL
        binding.btnFilter.setIconResource(if (hasFacetFilters) R.drawable.ic_filter_active else R.drawable.ic_filter)
        binding.btnFilter.contentDescription = getString(
            if (hasFacetFilters) R.string.streams_filter_active else R.string.streams_filter,
        )

        if (binding.etSearch.text?.toString() != state.filter.query) {
            binding.etSearch.setText(state.filter.query)
        }

        tryRestoreScroll(state.unpinned.size)
        binding.rvStreams.post { scrollButtons.updateVisibility() }
    }

    private fun handleEvent(event: StreamsViewModel.StreamsEvent) {
        when (event) {
            is StreamsViewModel.StreamsEvent.Message -> {
                Toast.makeText(this, event.messageResId, Toast.LENGTH_SHORT).show()
            }
            is StreamsViewModel.StreamsEvent.CatalogUpdated -> {
                Toast.makeText(
                    this,
                    getString(R.string.catalog_updated_summary, event.added, event.updated, event.removed),
                    Toast.LENGTH_LONG,
                ).show()
                loadFaviconCoords()
                previewPromptManager.maybeOffer(this) {
                    logoPromptManager.maybeOffer(this)
                }
            }
            is StreamsViewModel.StreamsEvent.PlaylistImported -> {
                Toast.makeText(
                    this,
                    getString(R.string.import_playlist_success, event.inserted),
                    Toast.LENGTH_LONG,
                ).show()
            }
            is StreamsViewModel.StreamsEvent.PlaylistImportFailed -> {
                Toast.makeText(this, getString(event.messageResId), Toast.LENGTH_LONG).show()
            }
            is StreamsViewModel.StreamsEvent.PlayRequested -> {
                handleChannelClick(event.source)
            }
            is StreamsViewModel.StreamsEvent.RestoreScroll -> {
                pendingScrollTarget = event.position
                tryRestoreScroll(viewModel.state.value.unpinned.size)
            }
            is StreamsViewModel.StreamsEvent.PlayLive -> {
                inlineAudioManager.stop()
                startActivity(
                    Intent(this, FullscreenPlayerActivity::class.java).apply {
                        putExtra(FullscreenPlayerActivity.EXTRA_CHANNEL_URL, event.url)
                        putExtra(FullscreenPlayerActivity.EXTRA_CHANNEL_TITLE, event.title)
                    },
                )
            }
            is StreamsViewModel.StreamsEvent.DownloadedCleared -> {
                Toast.makeText(
                    this,
                    getString(R.string.streams_clear_downloaded_done, event.removed),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun renderCatalogOffer(visible: Boolean) {
        if (!visible && catalogBanner == null) return
        val banner = catalogBanner ?: binding.stubCatalogBanner.inflate().also { inflated ->
            catalogBanner = inflated
            inflated.findViewById<View>(R.id.btnCatalogBannerAction).setOnClickListener {
                viewModel.onCatalogOfferAccepted()
            }
            inflated.findViewById<View>(R.id.btnCatalogBannerDismiss).setOnClickListener {
                viewModel.onCatalogOfferDismissed()
            }
        }
        if (!visible && banner.hasFocus()) binding.etSearch.requestFocus()
        banner.isVisible = visible
    }

    private fun tryRestoreScroll(itemCount: Int) {
        val target = pendingScrollTarget
        if (scrollRestored || target == null || itemCount <= 0) return
        val clamped = target.coerceIn(0, itemCount - 1)
        scrollRestored = true
        pendingScrollTarget = null
        binding.rvStreams.post {
            (binding.rvStreams.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(clamped, 0)
                ?: binding.rvStreams.scrollToPosition(clamped)
            scrollButtons.updateVisibility()
        }
    }

    private fun showSortDialog() {
        val modes = StreamsViewModel.SortMode.entries
        val labels = modes.map { mode ->
            getString(
                when (mode) {
                    StreamsViewModel.SortMode.NAME -> R.string.streams_sort_name
                    StreamsViewModel.SortMode.TOPIC -> R.string.streams_sort_topic
                    StreamsViewModel.SortMode.LANGUAGE -> R.string.streams_sort_language
                    StreamsViewModel.SortMode.COUNTRY -> R.string.streams_sort_country
                    StreamsViewModel.SortMode.RECENT -> R.string.streams_sort_recent
                },
            )
        }.toTypedArray()
        val checked = modes.indexOf(viewModel.state.value.filter.sort).coerceAtLeast(0)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.streams_sort)
            .setSingleChoiceItems(labels, checked) { d, which ->
                viewModel.onSort(modes[which])
                d.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
        DialogKeyboardDelegate.applyTo(dialog, onConfirm = {})
        dialog.showBoundToHost(this)
    }

    private fun showAddStreamDialog() {
        val dialogBinding = DialogAddStreamBinding.inflate(layoutInflater)
        dialogBinding.tilUrl.hint = getString(R.string.streams_add_url_hint)
        dialogBinding.tilTitle.isVisible = true
        dialogBinding.tilCategory.isVisible = true
        dialogBinding.mediaKindContainer.isVisible = false
        val hasCamera = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        dialogBinding.btnScanBroadcastQr.isVisible = hasCamera

        val writeTrackPreference = StreamEditDialog.bindTrackPreference(
            activity = this,
            binding = dialogBinding,
            existing = null,
            write = { url, audioLang, subtitleLang, subtitlesEnabled ->
                viewModel.writeTrackPreference(url, audioLang, subtitleLang, subtitlesEnabled)
            },
        )

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.streams_add)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel, null)
            .create()

        dialogBinding.btnScanBroadcastQr.setOnClickListener {
            dialog.dismiss()
            importBroadcastQrLauncher.launch(Unit)
        }

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                val url = dialogBinding.etUrl.text?.toString().orEmpty().trim()
                if (!StreamEditDialog.validateUrlField(this, dialogBinding, url)) return@setOnClickListener
                val title = dialogBinding.etTitle.text?.toString().orEmpty().trim().ifEmpty { url }
                val category = dialogBinding.etCategory.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                viewModel.onAddManualStream(url = url, title = title, mediaKind = null, category = category)
                writeTrackPreference(url)
                dialog.dismiss()
            }
            DialogHelpEntryManager.installButton(dialog, HelpSurfaceIds.EDIT_CHANNEL)
        }
        DialogKeyboardDelegate.applyTo(dialog, onHelp = null, helpSurfaceId = HelpSurfaceIds.EDIT_CHANNEL) {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.performClick()
        }
        dialog.showBoundToHost(this)
        dialogBinding.etUrl.requestFocus()
    }

    private fun showEditStreamDialog(source: StreamSourceEntity) {
        StreamEditDialog.show(
            activity = this,
            source = source,
            callbacks = StreamEditDialog.Callbacks(
                readTrackPreference = { url -> viewModel.readTrackPreference(url) },
                writeTrackPreference = { url, audioLang, subtitleLang, subtitlesEnabled ->
                    viewModel.writeTrackPreference(url, audioLang, subtitleLang, subtitlesEnabled)
                },
                onEdit = { target, url, title, kindOverride, category ->
                    viewModel.onUpdateStream(target, url, title, kindOverride, category)
                },
            ),
        )
    }

    private fun showImportChooser() {
        val options = arrayOf(
            getString(R.string.streams_import_catalog),
            getString(R.string.streams_import_from_url),
            getString(R.string.broadcast_import_menu_label),
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.streams_import_choose_title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> viewModel.onRefreshCatalog()
                    1 -> showImportPlaylistDialog()
                    2 -> showImportBroadcastDialog()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .showBoundToHost(this)
    }

    private fun confirmRemoveChannel(source: StreamSourceEntity) {
        StreamRemoveConfirmation.show(this, StreamTitleFormatter.display(source.title)) {
            viewModel.onRemove(source)
        }
    }

    private fun confirmClearDownloaded() {
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.streams_clear_downloaded_confirm_title)
            .setMessage(R.string.streams_clear_downloaded_confirm_message)
            .setPositiveButton(R.string.streams_clear_downloaded) { _, _ -> viewModel.onClearDownloaded() }
            .setNegativeButton(R.string.cancel, null)
            .create()
        DialogKeyboardDelegate.applyTo(dialog) {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.performClick()
        }
        dialog.showBoundToHost(this)
    }

    private fun onShareLink(source: StreamSourceEntity) {
        if (StreamAddressSecurity.hasCredentials(source.url)) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.credential_warning_title)
                .setMessage(R.string.credential_warning_message)
                .setPositiveButton(R.string.proceed_anyway) { _, _ -> launchShareChooser(source) }
                .setNegativeButton(R.string.cancel, null)
                .showBoundToHost(this)
        } else {
            launchShareChooser(source)
        }
    }

    private fun launchShareChooser(source: StreamSourceEntity) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, StreamTitleFormatter.display(source.title))
            putExtra(Intent.EXTRA_TEXT, source.url)
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.streams_share_chooser_title)))
    }

    private fun sendChannelToWatch(source: StreamSourceEntity, openNow: Boolean) {
        lifecycleScope.launch {
            val outcome = sendStreamToWatch(
                title = source.title,
                url = source.url,
                mediaKind = source.mediaKind,
                openNow = openNow,
            )
            val msgRes = when (outcome) {
                is SendStreamToWatchUseCase.Outcome.Delivered ->
                    if (outcome.updated) R.string.stream_send_to_watch_updated else R.string.stream_send_to_watch_done
                SendStreamToWatchUseCase.Outcome.Opened -> R.string.stream_open_on_watch_opened
                SendStreamToWatchUseCase.Outcome.WatchAppNotOpen -> R.string.stream_open_on_watch_app_closed
                SendStreamToWatchUseCase.Outcome.WatchUnavailable -> R.string.stream_send_to_watch_watch_unavailable
                SendStreamToWatchUseCase.Outcome.NoReply -> R.string.stream_send_to_watch_no_reply
                SendStreamToWatchUseCase.Outcome.NoReplyToBroadcast -> R.string.stream_send_to_watch_no_reply_update
                SendStreamToWatchUseCase.Outcome.Unplayable -> R.string.stream_send_to_watch_unplayable
                is SendStreamToWatchUseCase.Outcome.Error -> R.string.stream_send_to_watch_failed
            }
            Toast.makeText(this@MainActivity, msgRes, Toast.LENGTH_LONG).show()
        }
    }

    private fun onAddShortcut(channel: StreamSourceEntity) {
        lifecycleScope.launch {
            val tile = faviconCoords[channel.url]?.let { atlasSlicer.tileFor(it) }
            Timber.d("S0127: add to home screen requested, favicon tile %s", tile != null)
            if (!StreamShortcutPinManager(this@MainActivity).requestPin(channel, tile)) {
                Toast.makeText(this@MainActivity, R.string.streams_shortcut_unsupported, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showStreamUnavailable(source: StreamSourceEntity, reason: StreamFailureReason?) {
        if (isFinishing || isDestroyed) return
        val online = networkContextAnalyzer.hasAnyNetwork()
        Timber.d("STRMOB-0178: stream unavailable dialog shown (reason %s, name quoted shortened)", reason)
        viewModel.recordStreamPlayFailure(source.id, hasNetwork = online)
        StreamUnavailableDialog.show(
            activity = this,
            channelTitle = StreamTitleFormatter.short(source.title),
            offline = !online,
            onRetry = { handleChannelClick(source) },
            onRemove = { viewModel.onRemove(source) },
            onDismiss = {},
            reason = reason,
        )
    }

    private fun handleChannelClick(channel: StreamSourceEntity) {
        cancelHealthProbe()
        if (channel.mediaKind.equals("AUDIO", ignoreCase = true) && inlineAudioManager.playingId == channel.id) {
            Timber.d("S0110: re-tap of the playing AUDIO row stops inline playback")
            inlineAudioManager.stop()
            return
        }
        if (!networkContextAnalyzer.hasAnyNetwork()) {
            Toast.makeText(this, R.string.streams_error_no_network, Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val descriptor = withContext(Dispatchers.IO) {
                descriptorStore.getByUrl(channel.url) ?: descriptorStore.getBySourceId(channel.id)
            }
            broadcastWaitManager.playWhenStarted(descriptor) { playChannel(channel) }
        }
    }

    private fun playChannel(channel: StreamSourceEntity) {
        val isAudio = channel.mediaKind.equals("AUDIO", ignoreCase = true)
        if (isAudio) {
            inlineAudioManager.play(channel, useBackgroundService = true)
            if (visualizeAudioAsMusic) {
                Timber.d("S0106: radio row opens the visualizer screen")
                startActivity(StreamVisualizerActivity.createIntent(this, channel))
            }
        } else {
            inlineAudioManager.stop()
            viewModel.clearStreamResume()
            startActivity(FullscreenPlayerActivity.createIntent(this, channel))
        }
    }

    private fun startHealthProbe() {
        val visible = visibleChannels(binding.rvStreamsPinned, pinnedListAdapter, pinnedGridAdapter) +
            visibleChannels(binding.rvStreams, listAdapter, gridAdapter)
        if (visible.isEmpty()) return
        if (!networkContextAnalyzer.hasAnyNetwork()) {
            cancelHealthProbe()
            Toast.makeText(this, R.string.streams_error_no_network_refresh, Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, R.string.streams_refresh_probing, Toast.LENGTH_SHORT).show()
        if (viewModel.state.value.displayMode == DisplayMode.GRID) {
            pinnedGridMode.refreshVisibleFrames()
            mainGridMode.refreshVisibleFrames()
            val nonCaptureable = visible.filterNot {
                it.mediaKind == "VIDEO" && (it.url.startsWith("http://") || it.url.startsWith("https://"))
            }
            if (nonCaptureable.isNotEmpty()) healthProbe.start(nonCaptureable)
        } else {
            healthProbe.start(visible)
        }
    }

    private fun visibleChannels(
        recyclerView: RecyclerView,
        list: StreamSourceAdapter,
        grid: StreamGridAdapter,
    ): List<StreamSourceEntity> {
        val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return emptyList()
        val first = lm.findFirstVisibleItemPosition()
        val last = lm.findLastVisibleItemPosition()
        if (first < 0 || last < 0) return emptyList()
        val items = if (recyclerView.adapter === grid) grid.currentList else list.currentList
        return (first..last).mapNotNull { items.getOrNull(it) }
    }

    private fun cancelHealthProbe() {
        healthProbe.cancel()
    }

    private fun helpDialogTitle(@StringRes title: Int, surfaceId: String): View {
        val titleView = layoutInflater.inflate(R.layout.view_dialog_title_help, null)
        titleView.findViewById<android.widget.TextView>(R.id.tvDialogTitle).setText(title)
        val helpButton = titleView.findViewById<View>(R.id.btnDialogHelp)
        TooltipCompat.setTooltipText(helpButton, HelpTooltipManager.tooltipText(this))
        helpButton.setOnClickListener { HelpOpenManager.open(this, surfaceId) }
        return titleView
    }

    private fun showImportPlaylistDialog() {
        cancelHealthProbe()
        val dialogView = layoutInflater.inflate(R.layout.dialog_import_playlist, null)
        val etUrl = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etPlaylistUrl)
        MaterialAlertDialogBuilder(this)
            .setCustomTitle(helpDialogTitle(R.string.import_playlist_title, HelpSurfaceIds.IMPORT_PLAYLIST))
            .setView(dialogView)
            .setPositiveButton(R.string.import_playlist_button) { _, _ ->
                val url = etUrl.text?.toString().orEmpty().trim()
                if (url.isNotEmpty()) viewModel.onImportPlaylist(url)
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
            .also { dialog ->
                HelpKeys.install(dialog, HelpSurfaceIds.IMPORT_PLAYLIST)
                dialog.showBoundToHost(this)
            }
    }

    private fun showImportBroadcastDialog() {
        cancelHealthProbe()
        val dialogView = layoutInflater.inflate(R.layout.dialog_import_broadcast, null)
        val etPayload = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etBroadcastPayload)
        val btnFile = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnChooseBroadcastFile)
        val btnScan = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnScanBroadcastQr)

        val dialog = MaterialAlertDialogBuilder(this)
            .setCustomTitle(helpDialogTitle(R.string.import_broadcast_title, HelpSurfaceIds.IMPORT_BROADCAST))
            .setView(dialogView)
            .setPositiveButton(R.string.import_broadcast_button) { _, _ ->
                val payload = etPayload.text?.toString().orEmpty().trim()
                if (payload.isNotEmpty()) importBroadcast(payload)
            }
            .setNegativeButton(R.string.cancel, null)
            .create()

        btnFile.setOnClickListener {
            dialog.dismiss()
            importBroadcastFileLauncher.launch(arrayOf("*/*"))
        }
        btnScan.setOnClickListener {
            dialog.dismiss()
            importBroadcastQrLauncher.launch(Unit)
        }
        HelpKeys.install(dialog, HelpSurfaceIds.IMPORT_BROADCAST)
        dialog.showBoundToHost(this)
    }

    private fun importBroadcast(raw: String) {
        lifecycleScope.launch {
            val password = if (viewModel.needsBroadcastPassword(raw)) broadcastPasswordPrompt.ask() ?: return@launch else null
            viewModel.onImportBroadcast(raw, password)
        }
    }

    private fun readAndImportBroadcastUri(uri: Uri, keepAsChannel: Boolean = true) {
        lifecycleScope.launch {
            val content = withContext(Dispatchers.IO) {
                try {
                    contentResolver.openInputStream(uri)?.use { BroadcastDescriptorInput.read(it) }.orEmpty()
                } catch (e: IOException) {
                    Timber.d("S0020: broadcast file could not be read")
                    ""
                } catch (e: SecurityException) {
                    Timber.d("S0020: broadcast file access denied")
                    ""
                }
            }
            if (content.isBlank()) {
                Toast.makeText(this@MainActivity, R.string.import_broadcast_invalid, Toast.LENGTH_SHORT).show()
            } else if (keepAsChannel) {
                importBroadcast(content)
            } else {
                broadcastLinkOpener.open(this@MainActivity, content, broadcastWaitManager)
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent) {
        intent.getStringExtra(ExchangeReceiverRuntime.EXTRA_RECONNECT_URL)?.let { url ->
            intent.removeExtra(ExchangeReceiverRuntime.EXTRA_RECONNECT_URL)
            lifecycleScope.launch {
                val row = withContext(Dispatchers.IO) { streamRepository.getByUrl(url) }
                if (row != null) handleChannelClick(row) else Timber.w("MainActivity: the ended channel is no longer listed")
            }
            return
        }
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!text.isNullOrBlank()) {
                intent.action = null
                broadcastLinkOpener.open(this, text, broadcastWaitManager)
                return
            }
        }
        val data = intent.data
        if (intent.action == Intent.ACTION_VIEW && data != null) {
            val dataStr = data.toString()
            if (dataStr.startsWith("fmsbcast://import", ignoreCase = true)) {
                intent.action = null
                broadcastLinkOpener.open(this, dataStr, broadcastWaitManager)
                return
            }
            val mimeType = intent.type ?: contentResolver.getType(data)
            val isBcastFile = (data.path?.endsWith(".fmsbcast", ignoreCase = true) == true) ||
                mimeType == "application/vnd.fms.bcast+json"
            if (isBcastFile) {
                intent.action = null
                readAndImportBroadcastUri(data, keepAsChannel = false)
                return
            }
        }
        openWearChannel(intent)
    }

    private fun openWearChannel(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        val url = intent.data?.toString() ?: return
        if (!mediaKindClassifier.isSupportedScheme(url) || intent.data?.host.isNullOrBlank()) return
        intent.action = null
        lifecycleScope.launch {
            val channel = streamRepository.getByUrl(url) ?: StreamSourceEntity(
                id = UUID.randomUUID().toString(),
                url = url,
                title = intent.getStringExtra("stream_name")?.takeIf { it.isNotBlank() } ?: url,
                mediaKind = mediaKindClassifier.resolve(intent.getStringExtra("stream_kind").orEmpty(), url),
                sourceOrigin = "MANUAL",
                sortIndex = 0,
                addedAt = System.currentTimeMillis(),
            )
            handleChannelClick(channel)
        }
    }

    private fun loadFaviconCoords() {
        lifecycleScope.launch {
            atlasSlicer.invalidate()
            faviconCoords = faviconStore.coords()
            previewCoords = channelPreviewStore.coords()
            logoCoords = streamLogoStore.coords()
            logStreamArtworkState()
            notifyAllAdaptersArtworkChanged()
        }
    }

    private suspend fun reloadPreviewTiles() {
        previewSlicer.invalidate()
        previewCoords = channelPreviewStore.coords()
        logStreamArtworkState()
        notifyAllAdaptersArtworkChanged()
    }

    private suspend fun reloadLogoTiles() {
        logoSlicer.invalidate()
        logoCoords = streamLogoStore.coords()
        logStreamArtworkState()
        notifyAllAdaptersArtworkChanged()
    }

    private fun notifyAllAdaptersArtworkChanged() {
        listAdapter.notifyDataSetChanged()
        pinnedListAdapter.notifyDataSetChanged()
        gridAdapter.notifyDataSetChanged()
        pinnedGridAdapter.notifyDataSetChanged()
    }

    private suspend fun logStreamArtworkState() {
        val previewKind = channelPreviewStore.payloadKind()
        val logoKind = streamLogoStore.payloadKind()
        Timber.i(
            "Streams artwork: favicon coords=%d, preview=%s/%d, logo=%s/%d",
            faviconCoords.size,
            previewKind,
            previewCoords.size,
            logoKind,
            logoCoords.size,
        )
    }

    private fun restoreBackgroundRadio() {
        if (!AudioPlaybackService.isRunning) return
        audioController.connectForStatus { player ->
            val item = player?.currentMediaItem ?: return@connectForStatus
            val url = item.requestMetadata.mediaUri?.toString() ?: item.localConfiguration?.uri?.toString()
                ?: return@connectForStatus
            lifecycleScope.launch {
                val source = streamRepository.getByUrl(url) ?: StreamSourceEntity(
                    id = url,
                    url = url,
                    title = item.mediaMetadata.title?.toString() ?: url,
                    mediaKind = "AUDIO",
                    sourceOrigin = "MANUAL",
                    sortIndex = 0,
                    addedAt = 0,
                )
                if (player.currentMediaItem == item) inlineAudioManager.attach(source, player)
            }
        }
    }

    private companion object {
        const val KEY_SECTION_DEVICES = "streams__devices"
    }
}
