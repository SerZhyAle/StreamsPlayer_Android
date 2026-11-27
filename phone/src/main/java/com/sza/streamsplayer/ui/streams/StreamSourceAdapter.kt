package com.sza.streamsplayer.ui.streams

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import com.sza.streamsplayer.R
import com.sza.streamsplayer.core.menu.StreamMenuAction
import com.sza.streamsplayer.data.local.db.StreamSourceEntity
import com.sza.streamsplayer.databinding.ItemStreamSourceBinding
import com.sza.streamsplayer.domain.usecase.streams.RecordStreamPlayOutcomeUseCase
import com.sza.streamsplayer.ui.browse.InlinePlaybackAnimator
import com.sza.streamsplayer.ui.common.recycler.notifyChangedRuns
import com.sza.streamsplayer.ui.player.helpers.LanguageFlagFormatter
import com.sza.streamsplayer.ui.streams.helpers.StreamTopicRubricCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Renders the stream catalog in list mode (ported from FMS_A). Row tap launches playback ([onPlay]);
 * the pin button or long-press toggles pin/unpin ([onPin]); mouse right-click and the 3-dot button
 * open the overflow menu built by [StreamMenuBinder].
 */
@Suppress("LongParameterList")
class StreamSourceAdapter(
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
    private val faviconResolver: (String) -> Int? = { null },
    private val faviconTileLoader: suspend (Int) -> Bitmap? = { null },
    private val faviconScope: CoroutineScope? = null,
) : ListAdapter<StreamSourceEntity, StreamSourceAdapter.VH>(DIFF) {

    private var playingId: String? = null
    private var playingPaused = false

    var playOutcomes: Map<String, String> = emptyMap()
        set(value) {
            if (field == value) return
            val previous = field
            field = value
            notifyChangedRuns(StreamAdapterPayloads.STATUS) { item -> previous[item.id] != value[item.id] }
        }

    fun setPlayingId(id: String?) {
        if (playingId == id) return
        val previous = playingId
        playingId = id
        playingPaused = false
        currentList.forEachIndexed { index, item ->
            if (item.id == previous || item.id == id) notifyItemChanged(index)
        }
    }

    fun setPlayingPaused(paused: Boolean) {
        if (playingPaused == paused) return
        playingPaused = paused
        currentList.forEachIndexed { index, item ->
            if (item.id == playingId) notifyItemChanged(index)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemStreamSourceBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(getItem(position), getItem(position).id == playingId)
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
        holder.stopPlaybackAnimation()
        holder.cancelFaviconLoad()
    }

    inner class VH(private val binding: ItemStreamSourceBinding) : RecyclerView.ViewHolder(binding.root) {
        private val playbackAnimator = InlinePlaybackAnimator(binding.ivKind)
        private var boundUrl: String? = null
        private var faviconJob: Job? = null

        fun stopPlaybackAnimation() = playbackAnimator.stopAll()

        fun cancelFaviconLoad() {
            faviconJob?.cancel()
            faviconJob = null
        }

        fun bind(source: StreamSourceEntity, isPlaying: Boolean) {
            binding.tvTitle.text = StreamTitleFormatter.display(source.title)
            binding.tvUrl.text = source.url
            binding.ivKind.setImageResource(kindIcon(source.mediaKind))
            binding.ivKind.contentDescription = binding.root.context.getString(kindLabel(source.mediaKind))
            bindFavicon(source)
            bindPlayStatus(playOutcomes[source.id])
            val paused = isPlaying && playingPaused
            binding.tvNowPlaying.setText(if (paused) R.string.streams_paused else R.string.streams_now_playing)
            binding.tvNowPlaying.visibility = if (isPlaying) View.VISIBLE else View.GONE
            if (isPlaying && !paused) playbackAnimator.startNote() else playbackAnimator.stopNote()
            val isLive = source.sourceOrigin == StreamMenuBinder.ORIGIN_LIVE_BROADCAST
            if (isLive) {
                binding.tvGeo.text = binding.root.context.getString(R.string.stream_source_live_badge)
                binding.tvGeo.contentDescription = binding.root.context.getString(R.string.stream_source_live_badge)
                binding.tvGeo.visibility = View.VISIBLE
            } else {
                bindGeoChip(binding.tvGeo, source.access)
            }
            bindChip(binding.tvTopic, StreamTopicRubricCatalog.label(binding.root.context, source.topic))
            bindChip(binding.tvCountry, countryChipText(binding.tvCountry, source.country))
            bindChip(binding.tvLanguage, source.language)
            val anyChipVisible = listOf(
                binding.tvGeo,
                binding.tvTopic,
                binding.tvCountry,
                binding.tvLanguage,
            ).any { it.isVisible }
            binding.chipRow.visibility = if (anyChipVisible) View.VISIBLE else View.GONE
            bindPinState(source.pinned)
            binding.btnPin.isVisible = !isLive
            binding.btnOverflow.nextFocusLeftId = if (isLive) R.id.streamRow else R.id.btnPin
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
            binding.root.setOnGenericMotionListener { _, event ->
                if (event.action == MotionEvent.ACTION_BUTTON_PRESS &&
                    event.buttonState == MotionEvent.BUTTON_SECONDARY
                ) {
                    binding.btnOverflow.performClick()
                    true
                } else {
                    false
                }
            }
            binding.btnPin.setOnClickListener {
                if (!isLive) onPin(source)
            }
            binding.btnOverflow.setOnClickListener { anchor -> showOverflowMenu(source, anchor) }
        }

        private fun showOverflowMenu(source: StreamSourceEntity, anchor: View) {
            PopupMenu(anchor.context, anchor).apply {
                buildStreamMenu(menu, source) { it != StreamMenuAction.TOGGLE_PIN }
                setOnMenuItemClickListener { item -> onStreamActionSelected(item.itemId, source) }
                show()
            }
        }

        private fun bindFavicon(source: StreamSourceEntity) {
            val url = source.url
            boundUrl = url
            cancelFaviconLoad()
            binding.ivFavicon.setImageDrawable(null)
            ImageViewCompat.setImageTintList(binding.ivFavicon, null)
            binding.ivFavicon.visibility = View.GONE
            binding.tvFaviconFlag.visibility = View.GONE
            val scope = faviconScope
            val index = faviconResolver(url)
            if (scope == null || index == null) {
                showFaviconFallback(source)
                return
            }
            faviconJob = scope.launch {
                val tile = faviconTileLoader(index)
                if (boundUrl != url) return@launch
                if (tile != null) {
                    binding.tvFaviconFlag.visibility = View.GONE
                    ImageViewCompat.setImageTintList(binding.ivFavicon, null)
                    binding.ivFavicon.setImageBitmap(tile)
                    binding.ivFavicon.visibility = View.VISIBLE
                } else {
                    showFaviconFallback(source)
                }
            }
        }

        private fun showFaviconFallback(source: StreamSourceEntity) {
            val code = source.country?.trim()?.takeIf { it.isNotBlank() }
            if (code != null && LanguageFlagFormatter.applyCountryFlagGlyph(binding.tvFaviconFlag, code)) {
                binding.ivFavicon.visibility = View.GONE
                binding.tvFaviconFlag.visibility = View.VISIBLE
                return
            }
            binding.tvFaviconFlag.visibility = View.GONE
            val view = binding.ivFavicon
            view.setImageResource(if (source.mediaKind == "AUDIO") R.drawable.ic_audio else R.drawable.ic_video)
            ImageViewCompat.setImageTintList(
                view,
                ColorStateList.valueOf(
                    MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnSurfaceVariant)
                )
            )
            view.visibility = View.VISIBLE
        }

        fun bindStatusOnly(outcome: String?) = bindPlayStatus(outcome)

        fun bindPinOnly(pinned: Boolean) = bindPinState(pinned)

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
            val context = binding.ivPlayStatus.context
            binding.ivPlayStatus.setImageResource(iconRes)
            ImageViewCompat.setImageTintList(
                binding.ivPlayStatus,
                ColorStateList.valueOf(ContextCompat.getColor(context, colorRes))
            )
            binding.ivPlayStatus.contentDescription = context.getString(descRes)
        }

        private fun bindPinState(pinned: Boolean) {
            binding.btnPin.setImageResource(if (pinned) R.drawable.ic_pin else R.drawable.ic_pin_outline)
            binding.btnPin.contentDescription = binding.btnPin.context.getString(
                if (pinned) R.string.streams_unpin else R.string.streams_pin_to_top
            )
            val attr = if (pinned) {
                androidx.appcompat.R.attr.colorPrimary
            } else {
                androidx.appcompat.R.attr.colorControlNormal
            }
            ImageViewCompat.setImageTintList(
                binding.btnPin,
                ColorStateList.valueOf(MaterialColors.getColor(binding.btnPin, attr))
            )
        }

        private fun countryChipText(view: TextView, country: String?): CharSequence? {
            val code = country?.trim()?.takeIf { it.isNotBlank() } ?: return null
            return LanguageFlagFormatter.compactCountryCodeLabel(view, code)
        }

        private fun bindGeoChip(view: TextView, access: String?) {
            val trimmed = access?.trim()
            if (trimmed.isNullOrEmpty()) {
                view.visibility = View.GONE
                return
            }
            val context = view.context
            if (trimmed.equals(ACCESS_GEO, ignoreCase = true)) {
                view.text = context.getString(R.string.stream_access_geo)
                view.contentDescription = context.getString(R.string.stream_access_geo_desc)
            } else {
                view.text = context.getString(R.string.stream_access_restricted)
                view.contentDescription = context.getString(R.string.stream_access_restricted_desc)
            }
            view.visibility = View.VISIBLE
        }

        private fun bindChip(view: TextView, value: CharSequence?) {
            if (value.isNullOrBlank()) {
                view.visibility = View.GONE
            } else {
                view.text = value
                view.visibility = View.VISIBLE
            }
        }
    }

    private fun kindIcon(mediaKind: String): Int = when (mediaKind) {
        "AUDIO" -> R.drawable.ic_audio
        else -> R.drawable.ic_video
    }

    private fun kindLabel(mediaKind: String): Int = when (mediaKind) {
        "AUDIO" -> R.string.streams_edit_type_audio
        else -> R.string.streams_edit_type_video
    }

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
        const val ACCESS_GEO = "geo"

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
