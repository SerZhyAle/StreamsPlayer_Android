package com.sza.streamsplayer.ui.streams.helpers

import android.view.View
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.core.os.ConfigurationCompat
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.streamsplayer.R
import com.sza.streamsplayer.databinding.DialogStreamsFilterBinding
import com.sza.streamsplayer.domain.usecase.streams.ObserveStreamCollectionsUseCase
import com.sza.streamsplayer.ui.common.help.DialogHelpEntryManager
import com.sza.streamsplayer.ui.dialog.DialogKeyboardDelegate
import com.sza.streamsplayer.ui.dialog.SearchableOptionPickerDialog
import com.sza.streamsplayer.ui.streams.StreamsViewModel
import java.util.Locale

/**
 * Hosts the streams filter dialog (ported from FMS_A). Presents the All/Audio/Video/Own/Recent
 * media-kind toggle, curated collection row, category/language columns, topic and country rows
 * opening [SearchableOptionPickerDialog], and Pinned-only via [SettingsToggleRow] (BOOLEAN-OPTION 2.0).
 */
class StreamsFilterDialogManager(
    private val activity: FragmentActivity,
) {

    fun show(
        state: StreamsViewModel.StreamsUiState,
        onApply: (
            collectionId: String?,
            category: String?,
            topic: String?,
            language: String?,
            country: String?,
            mediaKind: StreamsViewModel.MediaKindFilter,
            pinnedOnly: Boolean,
        ) -> Unit,
    ) {
        val binding = DialogStreamsFilterBinding.inflate(activity.layoutInflater)
        var collection = state.filter.collectionId
        var category = state.filter.category
        var topic = state.filter.topic
        var language = state.filter.language
        var country = state.filter.country
        var mediaKind = state.filter.mediaKind
        var pinnedOnly = state.filter.pinnedOnly

        fun renderValues() {
            binding.tvCollectionValue.text = collectionLabel(state.collections, collection)
            binding.tvCategoryValue.text = StreamCategoryOptionMapper.label(activity, category)
                ?: activity.getString(R.string.streams_filter_all)
            binding.tvTopicValue.text = StreamTopicRubricCatalog.label(activity, topic)
                ?: activity.getString(R.string.streams_filter_all)
            binding.tvLanguageValue.text = languageLabel(language)
            binding.tvCountryValue.text = countryLabel(country)
        }

        fun applyFilters() {
            renderValues()
            onApply(collection, category, topic, language, country, mediaKind, pinnedOnly)
        }
        renderValues()
        binding.rowCollection.isVisible = state.collections.isNotEmpty()
        binding.rowTopic.isVisible = state.facets.topics.isNotEmpty()
        renderFacetAvailability(binding, state.facets)
        binding.toggleMediaKind.check(mediaKindButtonId(binding, mediaKind))
        binding.rowPinnedOnly.setCheckedSilently(pinnedOnly)

        val fragmentManager = activity.supportFragmentManager
        fragmentManager.setFragmentResultListener(KEY_COLLECTION, activity) { _, bundle ->
            collection = bundle.getString(SearchableOptionPickerDialog.RESULT_OPTION_ID)
            applyFilters()
        }
        fragmentManager.setFragmentResultListener(KEY_CATEGORY, activity) { _, bundle ->
            category = bundle.getString(SearchableOptionPickerDialog.RESULT_OPTION_ID)
            applyFilters()
        }
        fragmentManager.setFragmentResultListener(KEY_TOPIC, activity) { _, bundle ->
            topic = bundle.getString(SearchableOptionPickerDialog.RESULT_OPTION_ID)
            applyFilters()
        }
        fragmentManager.setFragmentResultListener(KEY_LANGUAGE, activity) { _, bundle ->
            language = bundle.getString(SearchableOptionPickerDialog.RESULT_OPTION_ID)
            applyFilters()
        }
        fragmentManager.setFragmentResultListener(KEY_COUNTRY, activity) { _, bundle ->
            country = bundle.getString(SearchableOptionPickerDialog.RESULT_OPTION_ID)
            applyFilters()
        }

        binding.rowCollection.setOnClickListener {
            val options = collectionOptions(state.collections)
            openPicker(R.string.streams_filter_collection, options, collection, KEY_COLLECTION, TAG_COLLECTION)
        }
        binding.rowCategory.setOnClickListener {
            val options = StreamCategoryOptionMapper.categoryOptions(activity, state.facets.categories)
            openPicker(R.string.streams_filter_category, options, category, KEY_CATEGORY, TAG_CATEGORY)
        }
        binding.rowTopic.setOnClickListener {
            val options = StreamLanguageOptionMapper.rubricOptions(activity, state.facets.topics)
            openPicker(R.string.streams_filter_topic, options, topic, KEY_TOPIC, TAG_TOPIC)
        }
        binding.rowLanguage.setOnClickListener {
            val options = StreamLanguageOptionMapper.languageOptions(activity, state.facets.languages)
            openPicker(R.string.streams_filter_language, options, language, KEY_LANGUAGE, TAG_LANGUAGE)
        }
        binding.rowCountry.setOnClickListener {
            val options = StreamCountryOptionMapper.countryOptions(activity, state.facets.countries)
            openPicker(R.string.streams_filter_country, options, country, KEY_COUNTRY, TAG_COUNTRY)
        }

        binding.toggleMediaKind.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            mediaKind = mediaKindOf(binding, checkedId)
            applyFilters()
        }

        binding.rowPinnedOnly.setOnCheckedChangeListener { isChecked ->
            pinnedOnly = isChecked
            applyFilters()
        }

        buildDialog(binding) {
            collection = null
            category = null
            topic = null
            language = null
            country = null
            mediaKind = StreamsViewModel.MediaKindFilter.ALL
            pinnedOnly = false
            binding.toggleMediaKind.check(binding.btnMediaAll.id)
            binding.rowPinnedOnly.setCheckedSilently(false)
            applyFilters()
        }.show()
    }

    private fun renderFacetAvailability(
        binding: DialogStreamsFilterBinding,
        facets: StreamsViewModel.StreamsFacets,
    ) {
        setRowAvailable(binding.rowCategory, facets.categories.isNotEmpty())
        setRowAvailable(binding.rowLanguage, facets.languages.isNotEmpty())
        setRowAvailable(binding.rowCountry, facets.countries.isNotEmpty())
    }

    private fun setRowAvailable(row: View, available: Boolean) {
        row.isEnabled = available
        row.alpha = if (available) 1f else DISABLED_ROW_ALPHA
    }

    private fun openPicker(
        @StringRes titleRes: Int,
        options: List<SearchableOptionPickerDialog.Option>,
        selectedId: String?,
        requestKey: String,
        tag: String,
    ) {
        SearchableOptionPickerDialog.newInstance(
            title = activity.getString(titleRes),
            options = options,
            selectedId = selectedId,
            requestKey = requestKey,
        ).show(activity.supportFragmentManager, tag)
    }

    private fun buildDialog(
        binding: DialogStreamsFilterBinding,
        onClear: () -> Unit,
    ): AlertDialog {
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.streams_filter)
            .setView(binding.root)
            .setNeutralButton(R.string.streams_filter_clear, null)
            .setPositiveButton(R.string.ok, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { onClear() }
            DialogHelpEntryManager.installButton(dialog, "dialog_streams_filter")
        }
        DialogKeyboardDelegate.applyTo(dialog, onHelp = null, helpSurfaceId = "dialog_streams_filter") {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.performClick()
        }
        return dialog
    }

    private fun mediaKindButtonId(
        binding: DialogStreamsFilterBinding,
        mediaKind: StreamsViewModel.MediaKindFilter,
    ): Int = when (mediaKind) {
        StreamsViewModel.MediaKindFilter.AUDIO -> binding.btnMediaAudio.id
        StreamsViewModel.MediaKindFilter.VIDEO -> binding.btnMediaVideo.id
        StreamsViewModel.MediaKindFilter.OWN -> binding.btnMediaOwn.id
        StreamsViewModel.MediaKindFilter.RECENT -> binding.btnMediaRecent.id
        StreamsViewModel.MediaKindFilter.ALL -> binding.btnMediaAll.id
    }

    private fun mediaKindOf(
        binding: DialogStreamsFilterBinding,
        checkedId: Int,
    ): StreamsViewModel.MediaKindFilter = when (checkedId) {
        binding.btnMediaAudio.id -> StreamsViewModel.MediaKindFilter.AUDIO
        binding.btnMediaVideo.id -> StreamsViewModel.MediaKindFilter.VIDEO
        binding.btnMediaOwn.id -> StreamsViewModel.MediaKindFilter.OWN
        binding.btnMediaRecent.id -> StreamsViewModel.MediaKindFilter.RECENT
        else -> StreamsViewModel.MediaKindFilter.ALL
    }

    private fun collectionOptions(
        collections: List<ObserveStreamCollectionsUseCase.StreamCollection>,
    ): List<SearchableOptionPickerDialog.Option> {
        val locale = collectionLocale()
        return collections.map { collection ->
            SearchableOptionPickerDialog.Option(
                id = collection.id,
                label = StreamCollectionNameResolver.resolve(collection.id, collection.namesJson, locale),
            )
        }
    }

    private fun collectionLabel(
        collections: List<ObserveStreamCollectionsUseCase.StreamCollection>,
        collectionId: String?,
    ): String {
        val collection = collections.firstOrNull { it.id == collectionId }
            ?: return activity.getString(R.string.streams_filter_all)
        return StreamCollectionNameResolver.resolve(collection.id, collection.namesJson, collectionLocale())
    }

    private fun collectionLocale(): Locale =
        ConfigurationCompat.getLocales(activity.resources.configuration).get(0) ?: Locale.getDefault()

    private fun languageLabel(language: String?): String =
        if (language == null) {
            activity.getString(R.string.streams_filter_all)
        } else {
            StreamLanguageOptionMapper.languageOptions(activity, listOf(language)).firstOrNull()?.label ?: language
        }

    private fun countryLabel(country: String?): String =
        if (country == null) {
            activity.getString(R.string.streams_filter_all)
        } else {
            StreamCountryOptionMapper.countryOptions(activity, listOf(country)).firstOrNull()?.label ?: country
        }

    private companion object {
        const val DISABLED_ROW_ALPHA = 0.38f

        const val KEY_COLLECTION = "streams_filter_collection_pick"
        const val KEY_CATEGORY = "streams_filter_category_pick"
        const val KEY_TOPIC = "streams_filter_topic_pick"
        const val KEY_LANGUAGE = "streams_filter_language_pick"
        const val KEY_COUNTRY = "streams_filter_country_pick"

        const val TAG_COLLECTION = "streams_collection_picker"
        const val TAG_CATEGORY = "streams_category_picker"
        const val TAG_TOPIC = "streams_topic_picker"
        const val TAG_LANGUAGE = "streams_language_picker"
        const val TAG_COUNTRY = "streams_country_picker"
    }
}
