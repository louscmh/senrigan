package io.github.louscmh.senrigan.core.dict

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.random.Random

/**
 * Compresses glossary JSON for storage: raw DEFLATE per row, primed with a per-dictionary
 * "preset dictionary" (up to 32 KB of sample glossaries from the same dictionary).
 *
 * Each row is small (tens of bytes to ~10 KB), so plain per-row DEFLATE can't learn much.
 * The preset gives it the repeated structure up front: structured-content tags, style keys,
 * common English words. On the real dictionaries this shrinks glossaries ~8x
 * (JMdict 145 → ~23 MB, Jitendex 446 → ~49 MB).
 *
 * Stored format: one header byte, then the payload.
 *   0 = UTF-8 JSON as-is (used when compression wouldn't save anything)
 *   1 = raw DEFLATE of the UTF-8 JSON, using the dictionary's preset
 *
 * `java.util.zip` is available on Android too, so the app can read what the JVM wrote.
 * Instances aren't thread-safe (the Deflater is reused); use one per writer/thread.
 */
class GlossaryCodec(private val preset: ByteArray?) {
    private val deflater by lazy { Deflater(LEVEL, /* nowrap = */ true) }

    fun encode(json: String): ByteArray {
        val raw = json.encodeToByteArray()
        deflater.reset()
        preset?.let { deflater.setDictionary(it) }
        deflater.setInput(raw)
        deflater.finish()
        val out = ByteArrayOutputStream(raw.size / 2 + 16)
        out.write(DEFLATE.toInt())
        val buf = ByteArray(8192)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            out.write(buf, 0, n)
        }
        return if (out.size() < raw.size + 1) out.toByteArray() else byteArrayOf(RAW) + raw
    }

    fun decode(blob: ByteArray): String = when (blob[0]) {
        RAW -> blob.decodeToString(1, blob.size)
        DEFLATE -> {
            // One Inflater per thread, reset between rows: allocating a native inflater per
            // row roughly doubled lookup latency.
            val inflater = INFLATER.get()
            inflater.reset()
            // Raw DEFLATE has no header to request the dictionary, so set it up front.
            preset?.let { inflater.setDictionary(it) }
            inflater.setInput(blob, 1, blob.size - 1)
            val out = ByteArrayOutputStream(blob.size * 4)
            val buf = BUFFER.get()
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw IllegalStateException("Truncated or corrupt glossary blob")
                }
                out.write(buf, 0, n)
            }
            out.toString(Charsets.UTF_8.name())
        }
        else -> throw IllegalStateException("Unknown glossary encoding ${blob[0]}")
    }

    companion object {
        private const val RAW: Byte = 0
        private const val DEFLATE: Byte = 1
        private const val LEVEL = 6

        private val INFLATER: ThreadLocal<Inflater> = ThreadLocal.withInitial { Inflater(/* nowrap = */ true) }
        private val BUFFER: ThreadLocal<ByteArray> = ThreadLocal.withInitial { ByteArray(16 * 1024) }

        /** DEFLATE's window is 32 KB; anything earlier in the preset is never referenced. */
        const val MAX_PRESET_BYTES = 32 * 1024

        /**
         * Builds a preset from sample glossaries: shuffled (fixed seed, so imports are
         * reproducible) and packed up to 32 KB. Returns null if there are no samples.
         */
        fun buildPreset(samples: List<String>): ByteArray? {
            if (samples.isEmpty()) return null
            val shuffled = samples.shuffled(Random(1))
            val out = ByteArrayOutputStream(MAX_PRESET_BYTES)
            for (s in shuffled) {
                val bytes = s.encodeToByteArray()
                if (out.size() + bytes.size > MAX_PRESET_BYTES) {
                    if (out.size() == 0) out.write(bytes, bytes.size - MAX_PRESET_BYTES, MAX_PRESET_BYTES)
                    break
                }
                out.write(bytes)
            }
            return out.toByteArray()
        }
    }
}
