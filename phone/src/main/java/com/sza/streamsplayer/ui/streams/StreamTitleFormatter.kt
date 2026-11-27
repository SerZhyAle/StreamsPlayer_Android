package com.sza.streamsplayer.ui.streams

import com.sza.streamsplayer.core.playback.NowPlayingMetadata

/**
 * Stream catalog titles sometimes arrive duplicated as `Name (Name)` (the producer repeats the
 * channel name inside a parenthetical that elsewhere carries a distinguishing variant). When the
 * parenthetical is identical to the head it is pure noise, so the suffix is dropped for display; when it
 * differs (e.g. a region/quality tag) it is kept. Pure + UI-only: the stored StreamSourceEntity.title
 * is never mutated, only what the row/tile renders.
 */
object StreamTitleFormatter {

    /** STRMOB-0178: the quoted-name limit a failure dialog keeps (the owner's example number). */
    private const val DIALOG_TITLE_LIMIT = 60

    /** STRMOB-0178: the truncation mark, in the house UI spelling of an ellipsis. */
    private const val DIALOG_TITLE_ELLIPSIS = ".."

    /**
     * Returns the title to display: if [title] is exactly `head (paren)` and `paren` equals `head`
     * (trimmed, case-insensitive), returns the trimmed head; otherwise returns [title] unchanged. Only the
     * trailing parenthetical is considered, and only a whole-head duplicate is suppressed, so a genuine
     * distinguishing suffix like `Euronews (FR)` is always preserved.
     */
    fun display(title: String): String {
        val trimmed = title.trim()
        if (!trimmed.endsWith(')')) return title
        val open = trimmed.lastIndexOf(" (")
        if (open <= 0) return title
        val head = trimmed.substring(0, open).trim()
        val paren = trimmed.substring(open + 2, trimmed.length - 1).trim()
        return if (head.isNotEmpty() && head.equals(paren, ignoreCase = true)) head else title
    }

    /**
     * The name a failure dialog may quote (STRMOB-0178). Catalog rows exist about 400 characters long,
     * and a dialog quoting one whole fills the screen before its question is read. A name up to
     * [maxChars] characters passes whole; a longer one is cut inside that window - back to a word
     * boundary when one falls there - and ends with the house ellipsis. Pure + UI-only, like [display]:
     * the stored title is never mutated, only what the dialog renders.
     */
    fun short(title: String, maxChars: Int = DIALOG_TITLE_LIMIT): String {
        val trimmed = title.trim()
        if (trimmed.length <= maxChars) return trimmed
        val cut = trimmed.take(maxChars)
        val boundary = cut.lastIndexOf(' ')
        val head = (if (boundary > 0) cut.substring(0, boundary) else cut).trimEnd()
        return "$head$DIALOG_TITLE_ELLIPSIS"
    }

    /**
     * The unified now-playing line shared by the inline mini-control and the active grid tile.
     * Reuses [display] for the station segment, then appends the live track as a single
     * string `station - Artist - Title`. With no track (null [meta] or blank track line) the station is
     * shown alone. The system notification still fills its separate Artist/Title fields from [meta].
     */
    fun nowPlayingLine(stationTitle: String, meta: NowPlayingMetadata?): String {
        val station = display(stationTitle)
        val track = meta?.trackLine()?.takeIf { it.isNotBlank() } ?: return station
        return "$station - $track"
    }
}
