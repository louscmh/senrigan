package io.github.louscmh.senrigan.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.util.Log

/**
 * Plays one word clip from memory. A MediaPlayer exists only while a clip plays: it's released as
 * soon as the clip ends or fails, or on [stop] (memory budget: nothing stays allocated between
 * lookups). Asks for transient audio focus that lets the game duck rather than pause.
 * Main thread only.
 */
class ClipPlayer(context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var onEnd: (() -> Unit)? = null

    val isPlaying: Boolean get() = player != null

    /** Plays [bytes] (stopping anything playing); [onDone] runs when it ends, fails or is stopped. */
    fun play(bytes: ByteArray, onDone: () -> Unit = {}) {
        stop()
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .build()
        focus = request
        audioManager.requestAudioFocus(request)
        onEnd = onDone
        val p = MediaPlayer()
        player = p
        try {
            p.setAudioAttributes(attributes)
            p.setDataSource(BytesSource(bytes))
            p.setOnCompletionListener { stop() }
            p.setOnErrorListener { _, what, extra ->
                Log.w("Senrigan", "clip playback error $what/$extra")
                stop()
                true
            }
            p.setOnPreparedListener { it.start() }
            p.prepareAsync()
        } catch (e: Exception) {
            Log.w("Senrigan", "clip playback failed", e)
            stop()
        }
    }

    /** Stops and releases the player, gives the audio focus back. */
    fun stop() {
        player?.let { p ->
            player = null
            runCatching { p.reset() }
            p.release()
        }
        focus?.let { audioManager.abandonAudioFocusRequest(it) }
        focus = null
        onEnd?.let { done ->
            onEnd = null
            done()
        }
    }

    /** A clip in memory as a MediaPlayer data source (no temp file). */
    private class BytesSource(private val bytes: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= bytes.size) return -1
            val n = minOf(size.toLong(), bytes.size - position).toInt()
            System.arraycopy(bytes, position.toInt(), buffer, offset, n)
            return n
        }

        override fun getSize(): Long = bytes.size.toLong()
        override fun close() = Unit
    }
}
