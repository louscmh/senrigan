package io.github.louscmh.senrigan.core.audio

import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * JapanesePod101's dictionary audio, requested as Yomitan does (ext/js/media/audio-downloader.js,
 * `_getInfoJpod101` and `_isAudioBinaryValid`; GPL-3.0-or-later, commit 64b4eba):
 * `audiomp3.php?kanji=<term>&kana=<reading>`, only `kana` for a word written in kana alone.
 *
 * A word it doesn't have still gets HTTP 200 and a stand-in recording ("the audio for this clip
 * is currently not available"); it's recognised by its SHA-256, as Yomitan does, and reported as
 * [AudioResult.NotAvailable].
 */
class JapanesePod101(
    private val http: HttpGet,
    private val standInHashes: Set<String> = setOf(STAND_IN_SHA256),
) : AudioSource {
    override val displayName = "JapanesePod101"

    override fun fetch(term: String, reading: String): AudioResult {
        val reply = try {
            http.get(url(term, reading))
        } catch (e: IOException) {
            return AudioResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        if (reply.status != 200) return AudioResult.Failed("HTTP ${reply.status}")
        if (reply.body.isEmpty()) return AudioResult.NotAvailable
        if (sha256(reply.body) in standInHashes) return AudioResult.NotAvailable
        val type = reply.contentType?.substringBefore(';')?.trim()?.takeIf { it.startsWith("audio/") } ?: "audio/mpeg"
        return AudioResult.Clip(reply.body, type, displayName)
    }

    companion object {
        /** The "audio not available" stand-in (Yomitan's constant; checked against the live service 2026-12-02). */
        const val STAND_IN_SHA256 = "ae6398b5a27bc8c0a771df6c907ade794be15518174773c58c7c7ddd17098906"

        private const val BASE = "https://assets.languagepod101.com/dictionary/japanese/audiomp3.php"

        fun url(term: String, reading: String): String {
            var t = term
            var r = reading
            if (r == t && isEntirelyKana(t)) {
                r = t
                t = ""
            }
            val params = buildList {
                if (t.isNotEmpty()) add("kanji=" + enc(t))
                if (r.isNotEmpty()) add("kana=" + enc(r))
            }
            return BASE + "?" + params.joinToString("&")
        }

        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8)

        private fun isEntirelyKana(s: String) = s.isNotEmpty() && s.all { it in '぀'..'ゟ' || it in '゠'..'ヿ' }
    }
}
