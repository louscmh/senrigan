package io.github.louscmh.senrigan.core.dict

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/**
 * Downloads a dictionary zip to [File], streaming (never in memory), over https only, also after
 * redirects (GitHub's release links redirect to its asset host). [allowHttp] is for tests
 * against a local server.
 */
class ZipDownload(
    private val maxBytes: Long = 300L * 1024 * 1024,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 30_000,
    private val allowHttp: Boolean = false,
) {
    /**
     * [progress] gets (bytes so far, total or -1 if unknown) about every 256 KB; throwing from it
     * (e.g. on cancel) stops the download. A partial [out] is deleted on failure.
     */
    fun download(url: String, out: File, progress: (Long, Long) -> Unit = { _, _ -> }) {
        var current = url
        checkScheme(current)
        try {
            repeat(MAX_REDIRECTS + 1) {
                val conn = URI(current).toURL().openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = connectTimeoutMs
                    conn.readTimeout = readTimeoutMs
                    conn.instanceFollowRedirects = false
                    val status = conn.responseCode
                    if (status in 300..399) {
                        val location = conn.getHeaderField("Location") ?: throw IOException("redirect without Location")
                        current = URI(current).resolve(location).toString()
                        checkScheme(current)
                        return@repeat
                    }
                    if (status != 200) throw IOException("HTTP $status")
                    val total = conn.contentLengthLong
                    if (total > maxBytes) throw IOException("download is ${total / 1_000_000} MB, more than ${maxBytes / 1_000_000} MB")
                    conn.inputStream.use { input ->
                        out.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var reported = 0L
                            progress(0, total)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                done += n
                                if (done > maxBytes) throw IOException("download larger than ${maxBytes / 1_000_000} MB")
                                if (done - reported >= REPORT_BYTES) { reported = done; progress(done, total) }
                            }
                            progress(done, total)
                        }
                    }
                    return
                } finally {
                    conn.disconnect()
                }
            }
            throw IOException("too many redirects")
        } catch (e: Throwable) {
            out.delete()
            throw e
        }
    }

    private fun checkScheme(url: String) {
        if (!url.startsWith("https://") && !(allowHttp && url.startsWith("http://"))) throw IOException("refusing a non-https address: $url")
    }

    private companion object {
        const val MAX_REDIRECTS = 5
        const val REPORT_BYTES = 256 * 1024L
    }
}
