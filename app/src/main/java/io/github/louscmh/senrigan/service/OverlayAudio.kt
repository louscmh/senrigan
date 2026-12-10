package io.github.louscmh.senrigan.service

import android.content.Context
import io.github.louscmh.senrigan.audio.ClipPlayer
import io.github.louscmh.senrigan.core.audio.AudioResult
import io.github.louscmh.senrigan.core.audio.WordAudio
import io.github.louscmh.senrigan.overlay.OverlaySession
import io.github.louscmh.senrigan.panel.AudioState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Word audio in the overlay (milestone 3): fetches a clip once per entry and capture (the
 * session keeps it; it goes when the overlay closes), plays it from the panel's speaker, and
 * hands it to mining. One player for the service; released after each clip and when the overlay
 * closes. Main thread, except the fetch itself.
 */
class OverlayAudio(context: Context, private val scope: CoroutineScope) {
    private val sources = WordAudio.default()
    private val player = ClipPlayer(context)

    /**
     * Speaker tap: play the clip (fetching it first), or stop it if it's playing. [toggle] false
     * (autoplay on lookup): a clip already playing just keeps playing.
     */
    fun play(session: OverlaySession, term: String, reading: String, toggle: Boolean = true) {
        val key = OverlaySession.minedKey(term, reading)
        when (session.audio[key]) {
            AudioState.LOADING, AudioState.NONE -> return
            AudioState.PLAYING -> { if (toggle) player.stop(); return }
            else -> Unit
        }
        scope.launch {
            when (val r = fetch(session, term, reading).await()) {
                is AudioResult.Clip -> {
                    session.audio[key] = AudioState.PLAYING
                    player.play(r.bytes) { if (session.audio[key] == AudioState.PLAYING) session.audio[key] = AudioState.READY }
                }
                is AudioResult.Failed -> session.snack = OverlaySession.Snack("Couldn't fetch the word audio (${r.reason})")
                AudioResult.NotAvailable -> Unit
            }
        }
    }

    /**
     * For quick add: the clip if it arrives within [timeoutMs] (the fetch goes on in the
     * background and is cached either way), and if not, why: for the snackbar.
     */
    suspend fun clipFor(session: OverlaySession, term: String, reading: String, timeoutMs: Long = QUICK_ADD_TIMEOUT_MS): Pair<AudioResult.Clip?, String?> {
        val result = withTimeoutOrNull(timeoutMs) { fetch(session, term, reading).await() }
        return when (result) {
            is AudioResult.Clip -> result to null
            AudioResult.NotAvailable -> null to "no audio on ${sourceName()}"
            is AudioResult.Failed -> null to "audio failed"
            null -> null to "audio timed out"
        }
    }

    /** The cached clip, if the entry's audio was fetched already (the review page starts from it). */
    fun cached(session: OverlaySession, term: String, reading: String): AudioResult? {
        val d = session.audioFetches[OverlaySession.minedKey(term, reading)] ?: return null
        return if (d.isCompleted) runCatching { d.getCompleted() }.getOrNull() else null
    }

    fun sourceName(): String = "JapanesePod101"

    /** Stops playback and releases the player (the overlay closed). */
    fun stop() = player.stop()

    /** One fetch per entry and capture; a failed one is forgotten so the next tap retries. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun fetch(session: OverlaySession, term: String, reading: String): Deferred<AudioResult> {
        val key = OverlaySession.minedKey(term, reading)
        session.audioFetches[key]?.let { return it }
        session.audio[key] = AudioState.LOADING
        val d = scope.async(Dispatchers.IO) { sources.fetch(term, reading) }
        session.audioFetches[key] = d
        d.invokeOnCompletion {
            scope.launch {
                val r = runCatching { d.getCompleted() }.getOrNull()
                session.audio[key] = when (r) {
                    is AudioResult.Clip -> if (session.audio[key] == AudioState.PLAYING) AudioState.PLAYING else AudioState.READY
                    AudioResult.NotAvailable -> AudioState.NONE
                    else -> AudioState.FAILED.also { session.audioFetches.remove(key) }
                }
            }
        }
        return d
    }

    companion object {
        /** Quick add waits this long for the clip, then adds the card without it. */
        const val QUICK_ADD_TIMEOUT_MS = 3_000L
    }
}
