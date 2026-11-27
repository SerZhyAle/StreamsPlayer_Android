package com.sza.streamsplayer.wear.ui.common

import android.graphics.Bitmap
import com.sza.streamsplayer.wear.domain.model.WearThumbnail
import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The caption-placement rule of the watch file browser, read without a composition.
 *
 * The grid asks two questions in sequence - is this file audio, and has its picture resolved - and
 * only the pair decides where the name is drawn, so both are exercised here together.
 *
 * S0103: the donor derives `overReadyPicture` from `captionOverCover(mimeType)`, a rule of the file browser grid that the
 * port cut (the sorter-only `ui/browse` package). The cases below state the answer of that rule directly - audio is
 * `true`, any other kind `false` - and the case of the rule itself (`a file with no mime type is not treated as audio`)
 * stays with the donor.
 */
class ThumbnailCellTest {

    private val ready = WearThumbnail.Ready(mockk<Bitmap>(relaxed = true))

    @Test
    fun `ready audio cover carries the caption`() {
        val layout = CellCaption(overGroupIcon = true, overReadyPicture = true)

        assertTrue(layout.overlaysPicture(ready))
    }

    @Test
    fun `ready non-audio thumbnail keeps the caption below it`() {
        val layout = CellCaption(overGroupIcon = true, overReadyPicture = false)

        assertFalse(layout.overlaysPicture(ready))
    }

    @Test
    fun `audio without a cover keeps the caption on its group glyph`() {
        val layout = CellCaption(overGroupIcon = true, overReadyPicture = true)

        assertTrue(layout.overlaysPicture(WearThumbnail.Loading))
        assertTrue(layout.overlaysPicture(WearThumbnail.Unavailable))
    }

    @Test
    fun `a screen that asked for neither overlay keeps every caption below the cell`() {
        val layout = CellCaption()

        assertFalse(layout.overlaysPicture(ready))
        assertFalse(layout.overlaysPicture(WearThumbnail.Unavailable))
    }
}
