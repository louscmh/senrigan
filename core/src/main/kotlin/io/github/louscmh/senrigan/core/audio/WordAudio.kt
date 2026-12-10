package io.github.louscmh.senrigan.core.audio

/**
 * Word audio: a clip of a term being read, from one of several sources tried in order (milestone
 * 3). Only JapanesePod101 exists now; another source (Jisho, a local audio collection) is another
 * [AudioSource] in the list.
 */
interface AudioSource {
    /** Shown on the review page ("JapanesePod101"). */
    val displayName: String

    /** Blocking network or disk I/O: call off the main thread. */
    fun fetch(term: String, reading: String): AudioResult
}

sealed interface AudioResult {
    /** A clip: [bytes] as served, [mimeType] e.g. audio/mpeg, from [source]. */
    class Clip(val bytes: ByteArray, val mimeType: String, val source: String) : AudioResult {
        /** File extension for Anki's media folder. */
        val extension: String get() = when {
            "ogg" in mimeType -> "ogg"
            "wav" in mimeType -> "wav"
            "aac" in mimeType || "mp4" in mimeType || "m4a" in mimeType -> "m4a"
            else -> "mp3"
        }
    }

    /** The source answered and has no clip for this word. */
    data object NotAvailable : AudioResult

    /** Couldn't ask (network, HTTP error, timeout): trying again may work. */
    class Failed(val reason: String) : AudioResult
}

/** Tries [sources] in order: the first clip wins; "not available" only if every source says so. */
class WordAudio(private val sources: List<AudioSource>) {
    fun fetch(term: String, reading: String): AudioResult {
        var failure: AudioResult.Failed? = null
        for (source in sources) {
            when (val r = source.fetch(term, reading)) {
                is AudioResult.Clip -> return r
                is AudioResult.Failed -> if (failure == null) failure = r
                AudioResult.NotAvailable -> Unit
            }
        }
        return failure ?: AudioResult.NotAvailable
    }

    companion object {
        /** The default sources, in order. */
        fun default(http: HttpGet = UrlConnectionHttp()) = WordAudio(listOf(JapanesePod101(http)))
    }
}
