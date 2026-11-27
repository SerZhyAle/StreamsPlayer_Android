package com.sza.streamsplayer.ui.main.helpers

import android.app.Activity
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import com.sza.streamsplayer.R
import com.sza.streamsplayer.databinding.ViewStartupBrandFrameBinding
import timber.log.Timber

/**
 * STRMOB-0192: the phone's startup brand frame - the launcher icon with the product slogan
 * underneath, held over the main screen for one beat right after the platform starting window
 * hands over (ported by analogy from the donor's S2556 frame, the slogan in place of its clock).
 *
 * It exists because the platform starting window cannot host the line: that window is assembled
 * by the system from theme attributes and its icon slot accepts a picture, never live text, so a
 * localized slogan on the phone's startup can only be drawn by a surface the app owns. The
 * frame's background is the window background, the colour that window continues, so the two read
 * as one splash rather than two.
 *
 * The beat length matches the donor's frame; keeping it in one named constant here is what lets
 * it later become a setting without touching the composition.
 */
object StartupBrandFrameManager {

    private const val FRAME_DURATION_MS = 700L

    /**
     * Lays the frame over [activity]'s content and schedules its own removal. Safe to call twice -
     * the second call finds the first frame still attached and does nothing rather than stacking a
     * second one whose timer would outlive it.
     */
    fun attach(activity: Activity) {
        // The decor root rather than android.R.id.content: the platform starting window covers the
        // whole window, system bars included, so a frame that continues it has to sit at the same
        // level - anchored inside the content view it would start below the status bar and read as
        // a second screen.
        val host = activity.window.decorView as? ViewGroup ?: return
        // Direct children only, and by id rather than a tree-wide search: the frame is always a
        // child of the decor root, and this runs on the cold-start path where a full traversal of
        // an already-inflated main screen would be paid on every launch.
        val alreadyUp = (0 until host.childCount).any { host.getChildAt(it).id == R.id.startup_brand_frame }
        if (alreadyUp) return
        Timber.d("STRMOB-0192: startup brand frame attaches for one beat")

        val binding = ViewStartupBrandFrameBinding.inflate(activity.layoutInflater, host, false)
        val frame = binding.root
        // The starting window reached over the system bars; the frame continues it, so the bars
        // must carry the frame's background colour for the length of the beat - this activity's
        // window is not edge-to-edge (the player manages its own bar set), and its theme bar
        // colours would otherwise show as foreign strips under the frame. Painted here, restored
        // when the frame leaves; on a target that forces edge-to-edge the colours are ignored and
        // the full-window frame covers the zones by itself.
        val window = activity.window
        val previousStatusBarColor = window.statusBarColor
        val previousNavigationBarColor = window.navigationBarColor
        (frame.background as? ColorDrawable)?.color?.let { color ->
            window.statusBarColor = color
            window.navigationBarColor = color
        }
        host.addView(
            frame,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        // The parent is read at removal time, not captured now: the activity may be finishing by
        // then, and a detached view must make this a no-op rather than a crash.
        frame.postDelayed({
            (frame.parent as? ViewGroup)?.removeView(frame)
            window.statusBarColor = previousStatusBarColor
            window.navigationBarColor = previousNavigationBarColor
        }, FRAME_DURATION_MS)
    }
}
