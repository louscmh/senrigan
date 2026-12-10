package io.github.louscmh.senrigan.core.audio

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** One HTTP GET, behind an interface so tests can serve saved replies. */
fun interface HttpGet {
    /** Follows redirects. Throws IOException when the request can't be made. */
    fun get(url: String): HttpReply
}

class HttpReply(val status: Int, val contentType: String?, val body: ByteArray)

/**
 * [HttpGet] over HttpURLConnection (JVM and Android alike). Redirects are followed, also from
 * one host to another (JapanesePod101 redirects to its CDN), but only over https.
 */
class UrlConnectionHttp(
    private val connectTimeoutMs: Int = 3_000,
    private val readTimeoutMs: Int = 4_000,
    private val maxBytes: Int = 2 * 1024 * 1024,
    private val accept: String = "audio/*",
) : HttpGet {
    override fun get(url: String): HttpReply {
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            val conn = URI(current).toURL().openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = connectTimeoutMs
                conn.readTimeout = readTimeoutMs
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("Accept", accept)
                val status = conn.responseCode
                if (status in 300..399) {
                    val location = conn.getHeaderField("Location") ?: throw IOException("redirect without Location")
                    current = URI(current).resolve(location).toString()
                    if (!current.startsWith("https://")) throw IOException("refusing non-https redirect")
                    return@repeat
                }
                val stream = if (status >= 400) conn.errorStream else conn.inputStream
                val body = stream?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > maxBytes) throw IOException("reply larger than $maxBytes bytes")
                    }
                    out.toByteArray()
                } ?: ByteArray(0)
                return HttpReply(status, conn.contentType, body)
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("too many redirects")
    }

    private companion object {
        const val MAX_REDIRECTS = 4
    }
}
