package com.sza.streamsplayer.ui.dialog

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.widget.doOnTextChanged
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import com.google.android.material.textfield.TextInputEditText
import com.sza.streamsplayer.R
import com.sza.streamsplayer.databinding.DialogSearchableOptionPickerBinding
import com.sza.streamsplayer.databinding.ItemSearchableOptionBinding
import com.sza.streamsplayer.ui.dialog.SearchableOptionPickerDialog.LeadingVisual
import com.sza.streamsplayer.ui.dialog.SearchableOptionPickerDialog.Option
import com.sza.streamsplayer.ui.icon.RecyclableIconTint
import com.sza.streamsplayer.ui.player.helpers.LanguageFlagFormatter
import java.util.Locale

/**
 * Reusable wiring behind the canonical single-choice picker ([SearchableOptionPickerDialog]):
 * conditional search-on-overflow, selected highlight + autoscroll, passive IME, case-insensitive
 * label filter.
 */
object SearchableOptionPickerController {

    private const val SELECTED_SCROLL_DIVISOR = 3

    data class SearchUi(
        val layout: View?,
        val input: TextInputEditText?,
        val emptyLabel: TextView?,
        val divider: View? = null,
    )

    fun attach(
        binding: DialogSearchableOptionPickerBinding,
        options: List<Option>,
        selectedId: String?,
        resetRow: Option?,
        columns: Int = 1,
        onPicked: (Option?) -> Unit,
    ) {
        attachViews(
            recyclerOptions = binding.recyclerOptions,
            searchUi = SearchUi(
                binding.layoutOptionSearch,
                binding.editOptionSearch,
                binding.tvOptionsEmpty,
                binding.dividerOptionSearch,
            ),
            options = options,
            selectedId = selectedId,
            resetRow = resetRow,
            columns = columns,
            onPicked = onPicked,
        )
    }

    fun attachViews(
        recyclerOptions: RecyclerView,
        searchUi: SearchUi? = null,
        options: List<Option>,
        selectedId: String?,
        resetRow: Option?,
        columns: Int = 1,
        onPicked: (Option?) -> Unit,
    ) {
        val editOptionSearch = searchUi?.input
        val tvOptionsEmpty = searchUi?.emptyLabel
        val rows = if (resetRow != null) listOf(resetRow) + options else options
        val adapter = OptionAdapter(selectedId) { option ->
            onPicked(if (resetRow != null && option.id == resetRow.id) null else option)
        }
        recyclerOptions.apply {
            layoutManager =
                if (columns > 1) GridLayoutManager(context, columns) else LinearLayoutManager(context)
            this.adapter = adapter
            isFocusable = true
        }
        adapter.submit(rows)

        editOptionSearch?.doOnTextChanged { text, _, _, _ ->
            val visibleCount = adapter.filter(text?.toString().orEmpty())
            tvOptionsEmpty?.isVisible = visibleCount == 0
        }

        val initialQuery = editOptionSearch?.text?.toString().orEmpty()
        if (initialQuery.isNotEmpty()) {
            tvOptionsEmpty?.isVisible = adapter.filter(initialQuery) == 0
        }

        scrollToSelected(recyclerOptions, rows, selectedId)
        val searchLayout = searchUi?.layout
        if (searchLayout != null) {
            applySearchVisibilityOnFit(recyclerOptions, searchLayout, searchUi.divider)
        }
    }

    fun reflowColumns(binding: DialogSearchableOptionPickerBinding, columns: Int) {
        val recyclerOptions = binding.recyclerOptions
        val currentManager = recyclerOptions.layoutManager
        if (columns > 1) {
            (currentManager as? GridLayoutManager)?.let { gridManager ->
                gridManager.spanCount = columns
            } ?: run {
                recyclerOptions.layoutManager = GridLayoutManager(recyclerOptions.context, columns)
            }
        } else if (currentManager is GridLayoutManager) {
            recyclerOptions.layoutManager = LinearLayoutManager(recyclerOptions.context)
        }
    }

    private fun scrollToSelected(recycler: RecyclerView, rows: List<Option>, selectedId: String?) {
        val target = selectedId ?: return
        val index = rows.indexOfFirst { it.id == target }
        if (index < 0) return
        recycler.post {
            val offset = recycler.height / SELECTED_SCROLL_DIVISOR
            (recycler.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(index, offset)
        }
    }

    private fun applySearchVisibilityOnFit(
        recycler: RecyclerView,
        searchLayout: View,
        divider: View?,
    ) {
        recycler.viewTreeObserver.addOnGlobalLayoutListener(
            object : ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    if (recycler.height == 0) return
                    recycler.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    val overflows = recycler.computeVerticalScrollRange() > recycler.height
                    searchLayout.isVisible = overflows
                    divider?.isVisible = overflows
                }
            },
        )
    }

    private object OptionDiffCallback : DiffUtil.ItemCallback<Option>() {
        override fun areItemsTheSame(oldItem: Option, newItem: Option): Boolean =
            oldItem.rowKey == newItem.rowKey

        override fun areContentsTheSame(oldItem: Option, newItem: Option): Boolean =
            oldItem == newItem
    }

    private class OptionAdapter(
        private val selectedId: String?,
        private val onClick: (Option) -> Unit,
    ) : ListAdapter<Option, OptionAdapter.OptionViewHolder>(OptionDiffCallback) {

        private var allItems: List<Option> = emptyList()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): OptionViewHolder {
            val itemBinding = ItemSearchableOptionBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false,
            )
            return OptionViewHolder(itemBinding, onClick)
        }

        override fun onBindViewHolder(holder: OptionViewHolder, position: Int) {
            val item = getItem(position)
            holder.bind(item, item.id == selectedId)
        }

        fun submit(items: List<Option>) {
            allItems = items
            submitList(items)
        }

        fun filter(query: String): Int {
            val normalized = query.trim().lowercase(Locale.getDefault())
            val filtered =
                if (normalized.isEmpty()) allItems else allItems.filter { it.matches(normalized) }
            submitList(filtered)
            return filtered.size
        }

        private fun Option.matches(query: String): Boolean =
            label.lowercase(Locale.getDefault()).contains(query)

        private class OptionViewHolder(
            private val binding: ItemSearchableOptionBinding,
            private val onClick: (Option) -> Unit,
        ) : RecyclerView.ViewHolder(binding.root) {

            fun bind(item: Option, selected: Boolean) {
                bindLeadingVisual(item)
                binding.tvOptionLabel.text = item.label
                binding.root.isSelected = selected
                binding.root.isActivated = selected
                binding.root.contentDescription = if (selected) {
                    "${item.label}, ${binding.root.context.getString(R.string.selected_label)}"
                } else {
                    item.label
                }
                binding.root.setOnClickListener { onClick(item) }
                binding.root.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_UP && keyCode in confirmKeyCodes) {
                        onClick(item)
                        true
                    } else {
                        false
                    }
                }
            }

            private fun bindLeadingVisual(item: Option) {
                val icon = binding.ivOptionIcon
                val flagView = binding.tvOptionFlag
                val leading = item.leading
                if (leading != null) {
                    flagView.isVisible = false
                    icon.isVisible = true
                    val applyTint = leading is LeadingVisual.IconRes && leading.tintIcon
                    RecyclableIconTint.apply(
                        icon,
                        if (applyTint) {
                            MaterialColors.getColor(icon, com.google.android.material.R.attr.colorOnSurfaceVariant)
                        } else {
                            null
                        },
                    )
                    when (leading) {
                        is LeadingVisual.IconDrawable -> icon.setImageDrawable(leading.drawable)
                        is LeadingVisual.IconRes -> icon.setImageResource(leading.resId)
                        is LeadingVisual.Thumbnail -> icon.setImageDrawable(null)
                    }
                    return
                }
                icon.isVisible = false
                val countryFlag = item.countryFlag
                if (countryFlag != null && LanguageFlagFormatter.applyCountryFlagGlyph(flagView, countryFlag)) {
                    flagView.isVisible = true
                } else {
                    flagView.text = ""
                    flagView.isVisible = false
                }
            }

            companion object {
                private val confirmKeyCodes = setOf(
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_SPACE,
                )
            }
        }
    }
}
