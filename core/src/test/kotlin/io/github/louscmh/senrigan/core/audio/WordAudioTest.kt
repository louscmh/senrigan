package io.github.louscmh.senrigan.core.audio

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class WordAudioTest {
    /** A saved reply from tools/audio-fixtures (gitignored); null when not downloaded. */
    private fun saved(name: String): ByteArray? = javaClass.getResource("/audio/local/$name")?.readBytes()

    private fun savedOrSkip(name: String): ByteArray {
        val bytes = saved(name)
        assumeTrue(bytes != null, "audio fixture $name missing: run tools/audio-fixtures/fetch.sh")
        return bytes!!
    }

    private fun serving(status: Int, body: ByteArray, type: String? = "audio/mpeg") = HttpGet { HttpReply(status, type, body) }

    @Test
    fun `URL as Yomitan builds it`() {
        val base = "https://assets.languagepod101.com/dictionary/japanese/audiomp3.php"
        assertEquals("$base?kanji=%E8%A1%8C%E3%81%8F&kana=%E3%81%84%E3%81%8F", JapanesePod101.url("行く", "いく"))
        // Written in kana alone: only kana.
        assertEquals("$base?kana=%E3%81%82%E3%81%9D%E3%81%93", JapanesePod101.url("あそこ", "あそこ"))
        assertEquals("$base?kana=%E3%82%A4%E3%83%9E%E3%82%A4%E3%83%81", JapanesePod101.url("イマイチ", "イマイチ"))
        // Katakana term with a hiragana reading: both.
        assertEquals("$base?kanji=%E3%82%A4%E3%83%9E%E3%82%A4%E3%83%81&kana=%E3%81%84%E3%81%BE%E3%81%84%E3%81%A1", JapanesePod101.url("イマイチ", "いまいち"))
    }

    @Test
    fun `saved real clip is a clip, saved stand-in is no audio`() {
        val real = savedOrSkip("jpod101-iku.mp3")
        val standIn = savedOrSkip("jpod101-standin.mp3")
        val clip = JapanesePod101(serving(200, real)).fetch("行く", "いく")
        assertInstanceOf(AudioResult.Clip::class.java, clip)
        clip as AudioResult.Clip
        assertArrayEquals(real, clip.bytes)
        assertEquals("audio/mpeg", clip.mimeType)
        assertEquals("mp3", clip.extension)
        assertEquals("JapanesePod101", clip.source)
        assertSame(AudioResult.NotAvailable, JapanesePod101(serving(200, standIn)).fetch("霜鍔卿", "しもつばきょう"))
        assertEquals(JapanesePod101.STAND_IN_SHA256, JapanesePod101.sha256(standIn))
    }

    @Test
    fun `stand-in detection by hash, without the saved files`() {
        val fake = "not really audio".toByteArray()
        val source = JapanesePod101(serving(200, fake), standInHashes = setOf(JapanesePod101.sha256(fake)))
        assertSame(AudioResult.NotAvailable, source.fetch("x", "x"))
        assertInstanceOf(AudioResult.Clip::class.java, JapanesePod101(serving(200, fake)).fetch("x", "x"))
    }

    @Test
    fun `errors are failures, an empty body is no audio`() {
        assertSame(AudioResult.NotAvailable, JapanesePod101(serving(200, ByteArray(0))).fetch("x", "x"))
        val http500 = JapanesePod101(serving(500, ByteArray(10))).fetch("x", "x")
        assertEquals("HTTP 500", (http500 as AudioResult.Failed).reason)
        val offline = JapanesePod101(HttpGet { throw IOException("Unable to resolve host") }).fetch("x", "x")
        assertEquals("Unable to resolve host", (offline as AudioResult.Failed).reason)
        // A non-audio content type is taken as MP3 (the service sends audio/mpeg).
        val odd = JapanesePod101(serving(200, byteArrayOf(1, 2), "text/html")).fetch("x", "x") as AudioResult.Clip
        assertEquals("audio/mpeg", odd.mimeType)
    }

    @Test
    fun `sources are tried in order, the first clip wins`() {
        fun source(result: AudioResult) = object : AudioSource {
            override val displayName = "s"
            var calls = 0
            override fun fetch(term: String, reading: String): AudioResult { calls++; return result }
        }
        val clip = AudioResult.Clip(byteArrayOf(1), "audio/mpeg", "second")
        val none = source(AudioResult.NotAvailable)
        val second = source(clip)
        val third = source(AudioResult.NotAvailable)
        assertSame(clip, WordAudio(listOf(none, second, third)).fetch("a", "b"))
        assertEquals(0, third.calls)
        // A failure is reported only when no source had a clip; "not available" only if all say so.
        val failed = AudioResult.Failed("offline")
        assertSame(failed, WordAudio(listOf(source(failed), source(AudioResult.NotAvailable))).fetch("a", "b"))
        assertSame(AudioResult.NotAvailable, WordAudio(listOf(source(AudioResult.NotAvailable))).fetch("a", "b"))
    }

    /** Opt-in, needs the network: SENRIGAN_AUDIO_LIVE=1 ./gradlew :core:test --tests '*WordAudioTest*' */
    @Test
    fun `live JapanesePod101`() {
        assumeTrue(System.getenv("SENRIGAN_AUDIO_LIVE") == "1", "live audio test: set SENRIGAN_AUDIO_LIVE=1")
        val audio = WordAudio.default()
        val clip = audio.fetch("行く", "いく")
        assertInstanceOf(AudioResult.Clip::class.java, clip, "行く: $clip")
        assertTrue((clip as AudioResult.Clip).bytes.size > 500)
        assertSame(AudioResult.NotAvailable, audio.fetch("霜鍔卿", "しもつばきょう"))
    }
}
