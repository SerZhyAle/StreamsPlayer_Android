package com.sza.streamsplayer.data.capture

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.sza.streamsplayer.core.playback.ListenRecordingSinkHolder
import com.sza.streamsplayer.util.CaptureFileNamer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * S0130 (the donor's S2881): everything a watch listening session must know about turning bytes into a saved
 * recording.
 *
 * A carry in this product's shape: the donor saves through its dictaphone's destination rules (a browsed
 * network resource, an FTP, SMB, SFTP or cloud upload), which this product does not have. Here the recording
 * is published into the shared Music collection, `Music/StreamsPlayer`, where a music player and the Files app
 * find it; where that cannot be written (Android 9 and older, which would need a storage permission this app
 * does not ask for, or a refused insert) the file stays in the app's own Music folder and the owner is told
 * so. Nothing leaves the phone.
 */
@Singleton
class ListenRecordingStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val sinkHolder: ListenRecordingSinkHolder,
) {

    /** What became of a recording, in the three shapes a surface has words for. */
    enum class Outcome { SAVED, SAVED_TO_FALLBACK, FAILED }

    /**
     * Arm the recording for the session about to play [streamUrl].
     *
     * Called before playback starts: the data source is opened inside that start and asks the holder
     * while it opens, so arming afterwards would record a session from its second half onwards.
     */
    fun begin(streamUrl: String) {
        // The watch serves self-delimiting ADTS frames, which this extension names truthfully - the bytes
        // are written through untouched, with no container to build.
        val name = CaptureFileNamer.shared.allocate(CaptureFileNamer.CaptureKind.AUDIO, ".aac")
        val directory = appMusicDirectory()
        directory.mkdirs()
        sinkHolder.arm(streamUrl, File(directory, name))
    }

    /**
     * Close the file and hand it back, or null when this session was not recording.
     *
     * Separate from [finish] because the order is fixed: the file is whole before playback is torn
     * down, and only then does the save begin.
     */
    fun endCapture(): File? = sinkHolder.closeAndTake()

    /** Save what [endCapture] returned. */
    suspend fun finish(recording: File): Outcome = withContext(Dispatchers.IO) {
        if (!recording.exists() || recording.length() == 0L) {
            // The session ended before a single frame arrived; an empty file is not a recording.
            Timber.i("The watch listening session left no audio to save")
            recording.delete()
            return@withContext Outcome.FAILED
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && publishToMusic(recording)) {
            recording.delete()
            Outcome.SAVED
        } else {
            // The file has no other copy; it stays in the app's own Music folder.
            Outcome.SAVED_TO_FALLBACK
        }
    }

    private fun appMusicDirectory(): File =
        context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: File(context.filesDir, Environment.DIRECTORY_MUSIC)

    /** Copies [recording] into `Music/StreamsPlayer` of the shared audio collection; false when it could not. */
    private fun publishToMusic(recording: File): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return false
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, recording.name)
            put(MediaStore.Audio.Media.MIME_TYPE, RECORDING_MIME_TYPE)
            put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$MUSIC_SUBFOLDER")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = try {
            resolver.insert(collection, values)
        } catch (e: IllegalArgumentException) {
            Timber.i(e, "The shared Music collection refused the watch recording")
            null
        } ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { output ->
                recording.inputStream().use { input -> input.copyTo(output) }
            } ?: throw IOException("No output stream for $uri")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            true
        } catch (e: IOException) {
            Timber.i(e, "Could not copy the watch recording into the shared Music collection")
            resolver.delete(uri, null, null)
            false
        }
    }

    private companion object {
        const val RECORDING_MIME_TYPE = "audio/aac"
        const val MUSIC_SUBFOLDER = "StreamsPlayer"
    }
}
