package com.sza.streamsplayer.ui.streams

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.Menu
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.sza.streamsplayer.R
import com.sza.streamsplayer.core.menu.StreamMenuAction
import com.sza.streamsplayer.data.local.db.StreamSourceEntity
import com.sza.streamsplayer.databinding.ItemStreamGridCellBinding
import com.sza.streamsplayer.domain.usecase.streams.RecordStreamPlayOutcomeUseCase
import com.sza.streamsplayer.ui.common.recycler.notifyChangedRuns
import com.sza.streamsplayer.ui.player.helpers.LanguageFlagFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Renders the stream catalog as 16:9 grid tiles (ported from FMS_A). Layers captured live frames
 * ([frameProvider] / [requestCapture]) over SP's preview/logo/favicon atlases and country-flag/kind
 * fallbacks. Includes long-press pin toggle and mouse right-click overflow menu (INPUT-PARITY).
 */
@Suppress("LongParameterList")
class StreamGridAdapter(
    private val onPlay: (StreamSourceEntity) -> Unit,
    private val onPin: (StreamSourceEntity) -> Unit,
    private val onRemove: (StreamSourceEntity) -> Unit,
    private val onMoveUp: (StreamSourceEntity) -> Unit = {},
    private val onMoveDown: (StreamSourceEntity) -> Unit = {},
    private val onMoveToTop: (StreamSourceEntity) -> Unit = {},
    private val onAddShortcut: (StreamSourceEntity) -> Unit,
    private val onEdit: (StreamSourceEntity) -> Unit,
    private val onShareLink: (StreamSourceEntity) -> Unit,
    private val onAboutChannel: (StreamSourceEntity) -> Unit = {},
    private val onSendToWatch: (StreamSourceEntity) -> Unit = {},
    private val onOpenOnWatch: (StreamSourceEntity) -> Unit = {},
    private val wearSendAvailable: () -> Boolean = { false },
    private val frameProvider: (url: String) -> Bitmap?,
    private val requestCapture: (url: String) -> Unit,
    private val faviconResolver: (String) -> Int? = { null },
    private val faviconTileLoader: suspend (Int) -> Bitmap? = { null },
    private val atlasPreviewLoader: suspend (url: String) -> Bitmap? = { null },
    private val logoTileLoader: suspend (url: String) -> Bitmap? = { null },
    private val faviconScope: CoroutineScope? = null,
) : ListAdapter<StreamSourceEntity, StreamGridAdapter.VH>(DIFF) {

    private var playingId: String? = null
    private var nowPlayingLine: String? = null

    var playOutcomes: Map<String, String> = emptyMap()
        set(value) {
            if (field == value) return
            val previous = field
            field = value
            notifyChangedRuns(StreamAdapterPayloads.STATUS) { item -> previous[item.id] != value[item.id] }
        }

    fun setNowPlaying(id: String?, track: String?) {
        if (playingId == id && nowPlayingLine == track) return
        val previousIndex = currentList.indexOfFirst { it.id == playingId }
        playingId = id
        nowPlayingLine = track
        if (previousIndex != RecyclerView.NO_POSITION && previousIndex >= 0) {
            notifyItemChanged(previousIndex)
        }
        val currentIndex = currentList.indexOfFirst { it.id == id }
        if (currentIndex != RecyclerView.NO_POSITION && currentIndex >= 0 && currentIndex != previousIndex) {
            notifyItemChanged(currentIndex)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemStreamGridCellBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onBindViewHolder(holder: VH, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            onBindViewHolder(holder, position)
            return
        }
        val item = getItem(position)
        payloads.forEach { payload ->
            when (payload) {
                StreamAdapterPayloads.STATUS -> holder.bindStatusOnly(playOutcomes[item.id])
                StreamAdapterPayloads.PIN -> holder.bindPinOnly(item.pinned)
            }
        }
    }

    override fun onViewRecycled(holder: VH) {
        holder.cancelFaviconLoad()
    }

    fun repaintUrl(url: String) {
        val index = currentList.indexOfFirst { it.url == url }
        if (index != RecyclerView.NO_POSITION && index >= 0) notifyItemChanged(index)
    }

    inner class VH(private val binding: ItemStreamGridCellBinding) : RecyclerView.ViewHolder(binding.root) {

        private var boundUrl: String? = null
        private var faviconJob: Job? = null

        fun cancelFaviconLoad() {
            faviconJob?.cancel()
            faviconJob = null
        }

        fun bind(source: StreamSourceEntity) {
            val context = binding.root.context
            boundUrl = source.url
            cancelFaviconLoad()
            val stationTitle = StreamTitleFormatter.display(source.title)
            val activeTrack = nowPlayingLine?.takeIf { source.id == playingId && it.isNotBlank() }
            binding.tvTitle.text = if (activeTrack != null) "$stationTitle - $activeTrack" else stationTitle
            bindPlayStatus(playOutcomes[source.id])
            val isLive = source.sourceOrigin == StreamMenuBinder.ORIGIN_LIVE_BROADCAST
            if (isLive) {
                binding.tvPinBadge.text = context.getString(R.string.stream_source_live_badge)
                binding.tvPinBadge.isVisible = true
            } else {
                binding.tvPinBadge.text = context.getString(R.string.streams_pinned_badge)
                binding.tvPinBadge.isVisible = source.pinned
            }
            binding.root.setOnClickListener { onPlay(source) }
            binding.root.setOnLongClickListener {
                if (isLive) {
                    false
                } else {
                    it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onPin(source)
                    true
                }
            }
            bindSecondaryClickOverflow()
            bindOverflowMenu(source)

            val frame = frameProvider(source.url)
            if (frame != null) {
                showArtwork(frame)
                binding.root.contentDescription = context.getString(R.string.streams_grid_cell_cd, source.title)
            } else {
                showKindPlaceholder(source.mediaKind)
                showCountryFlagFallback(source.country)
                binding.root.contentDescription = context.getString(R.string.streams_grid_no_frame_cd, source.title)
                if (isCaptureableVideo(source)) {
                    bindAtlasPreview(source.url, source.title)
                    requestCapture(source.url)
                } else {
                    bindLogo(source.url, source.title)
                }
            }
            if (activeTrack != null) {
                binding.root.contentDescription = "${binding.root.contentDescription} - $activeTrack"
            }
        }

        private fun bindSecondaryClickOverflow() {
            binding.root.setOnGenericMotionListener { _, event ->
                if (event.action == MotionEvent.ACTION_BUTTON_PRESS &&
                    event.buttonState == MotionEvent.BUTTON_SECONDARY
                ) {
                    binding.btnGridOverflow.performClick()
                    true
                } else {
                    false
                }
            }
        }

        private fun bindOverflowMenu(source: StreamSourceEntity) {
            binding.btnGridOverflow.setOnClickListener { anchor ->
                PopupMenu(anchor.context, anchor).apply {
                    buildStreamMenu(menu, source) { true }
                    setOnMenuItemClickListener { item -> onStreamActionSelected(item.itemId, source) }
                    show()
                }
            }
        }

        private fun bindFavicon(url: String) {
            val scope = faviconScope
            val index = faviconResolver(url)
            if (scope == null || index == null) return
            faviconJob = scope.launch {
                val tile = faviconTileLoader(index)
                if (boundUrl != url) return@launch
                if (tile != null) showIcon(tile)
            }
        }

        private fun showCountryFlagFallback(country: String?) {
            val code = country?.trim()?.takeIf { it.isNotBlank() } ?: return
            if (!LanguageFlagFormatter.applyCountryFlagGlyph(binding.tvTileFlag, code)) return
            binding.ivFrame.setImageDrawable(null)
            binding.tvTileFlag.isVisible = true
        }

        private fun showArtwork(bitmap: Bitmap) {
            binding.tvTileFlag.isVisible = false
            binding.ivFrame.setPadding(0, 0, 0, 0)
            binding.ivFrame.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            ImageViewCompat.setImageTintList(binding.ivFrame, null)
            binding.ivFrame.setImageBitmap(bitmap)
        }

        private fun showIcon(bitmap: Bitmap) {
            binding.tvTileFlag.isVisible = false
            val view = binding.ivFrame
            val pad = view.resources.getDimensionPixelSize(R.dimen.stream_grid_placeholder_padding)
            view.setPadding(pad, pad, pad, pad)
            view.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            ImageViewCompat.setImageTintList(view, null)
            view.setImageBitmap(bitmap)
        }

        private fun showLogo(bitmap: Bitmap) {
            binding.tvTileFlag.isVisible = false
            val view = binding.ivFrame
            val pad = view.resources.getDimensionPixelSize(R.dimen.stream_grid_logo_padding)
            view.setPadding(pad, pad, pad, pad)
            view.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            ImageViewCompat.setImageTintList(view, null)
            view.setImageBitmap(bitmap)
        }

        private fun showKindPlaceholder(mediaKind: String) {
            binding.tvTileFlag.isVisible = false
            val view = binding.ivFrame
            val pad = view.resources.getDimensionPixelSize(R.dimen.stream_grid_placeholder_padding)
            view.setPadding(pad, pad, pad, pad)
            view.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            view.setImageResource(if (mediaKind == "AUDIO") R.drawable.ic_audio else R.drawable.ic_video)
            ImageViewCompat.setImageTintList(
                view,
                ColorStateList.valueOf(
                    com.google.android.material.color.MaterialColors.getColor(
                        view,
                        com.google.android.material.R.attr.colorOnSurfaceVariant,
                    )
                )
            )
        }

        private fun bindAtlasPreview(url: String, title: String) {
            val scope = faviconScope ?: return bindFavicon(url)
            faviconJob = scope.launch {
                val tile = atlasPreviewLoader(url)
                if (boundUrl != url) return@launch
                if (tile != null) {
                    showArtwork(tile)
                    binding.root.contentDescription =
                        binding.root.context.getString(R.string.streams_grid_cell_cd, title)
                } else {
                    bindLogo(url, title)
                }
            }
        }

        private fun bindLogo(url: String, title: String) {
            val scope = faviconScope ?: return bindFavicon(url)
            faviconJob = scope.launch {
                val tile = logoTileLoader(url)
                if (boundUrl != url) return@launch
                if (tile != null) {
                    showLogo(tile)
                    binding.root.contentDescription =
                        binding.root.context.getString(R.string.streams_grid_cell_cd, title)
                } else {
                    bindFavicon(url)
                }
            }
        }

        fun bindStatusOnly(outcome: String?) = bindPlayStatus(outcome)

        fun bindPinOnly(pinned: Boolean) {
            binding.tvPinBadge.isVisible = pinned
        }

        private fun bindPlayStatus(outcome: String?) {
            val (iconRes, colorRes, descRes) = when (outcome) {
                RecordStreamPlayOutcomeUseCase.OUTCOME_OK ->
                    Triple(R.drawable.ic_check_circle, R.color.stream_status_ok, R.string.stream_status_ok)
                RecordStreamPlayOutcomeUseCase.OUTCOME_FAIL ->
                    Triple(
                        R.drawable.ic_stream_status_failed,
                        R.color.stream_status_failed,
                        R.string.stream_status_failed,
                    )
                RecordStreamPlayOutcomeUseCase.OUTCOME_ENDED ->
                    Triple(R.drawable.ic_stop, R.color.stream_status_unknown, R.string.stream_status_ended)
                RecordStreamPlayOutcomeUseCase.OUTCOME_UNKNOWN ->
                    Triple(
                        R.drawable.ic_stream_status_unknown,
                        R.color.stream_status_unknown,
                        R.string.stream_status_unconfirmed,
                    )
                else ->
                    Triple(
                        R.drawable.ic_stream_status_unknown,
                        R.color.stream_status_unknown,
                        R.string.stream_status_unknown,
                    )
            }
            val context = binding.ivGridStatus.context
            binding.ivGridStatus.setImageResource(iconRes)
            ImageViewCompat.setImageTintList(
                binding.ivGridStatus,
                ColorStateList.valueOf(ContextCompat.getColor(context, colorRes))
            )
            binding.ivGridStatus.contentDescription = context.getString(descRes)
        }
    }

    private fun isCaptureableVideo(source: StreamSourceEntity): Boolean =
        source.mediaKind == "VIDEO" &&
            (source.url.startsWith("http://") || source.url.startsWith("https://"))

    private fun buildStreamMenu(
        menu: Menu,
        source: StreamSourceEntity,
        canRun: (StreamMenuAction) -> Boolean,
    ) {
        val pinnedRows = currentList.filter { it.pinned }
        val facts = StreamMenuBinder.factsOf(source, pinnedRows, wearSendAvailable())
        StreamMenuBinder.build(menu, source, pinnedRows, facts, canRun)
    }

    private fun onStreamActionSelected(itemId: Int, source: StreamSourceEntity): Boolean {
        val action = StreamMenuAction.byMenuItemId(itemId) ?: return false
        route(action, source)
        return true
    }

    private fun route(action: StreamMenuAction, source: StreamSourceEntity) {
        when (action) {
            StreamMenuAction.TOGGLE_PIN -> onPin(source)
            StreamMenuAction.MOVE_UP -> onMoveUp(source)
            StreamMenuAction.MOVE_DOWN -> onMoveDown(source)
            StreamMenuAction.MOVE_TO_TOP -> onMoveToTop(source)
            StreamMenuAction.ADD_SHORTCUT -> onAddShortcut(source)
            StreamMenuAction.EDIT -> onEdit(source)
            StreamMenuAction.SEND_TO_WATCH -> onSendToWatch(source)
            StreamMenuAction.OPEN_ON_WATCH -> onOpenOnWatch(source)
            StreamMenuAction.ABOUT_CHANNEL -> onAboutChannel(source)
            StreamMenuAction.SHARE_LINK -> onShareLink(source)
            StreamMenuAction.REMOVE -> onRemove(source)
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<StreamSourceEntity>() {
            override fun areItemsTheSame(oldItem: StreamSourceEntity, newItem: StreamSourceEntity) =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: StreamSourceEntity, newItem: StreamSourceEntity) =
                oldItem == newItem

            override fun getChangePayload(oldItem: StreamSourceEntity, newItem: StreamSourceEntity): Any? =
                streamRowChangePayload(oldItem, newItem)
        }
    }
}
