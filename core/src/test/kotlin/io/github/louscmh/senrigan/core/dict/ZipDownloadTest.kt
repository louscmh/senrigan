package io.github.louscmh.senrigan.core.dict

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress

class ZipDownloadTest {
    @TempDir
    lateinit var tmp: File

    private val body = ByteArray(700_000) { (it % 251).toByte() }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/redirect") { ex -> ex.responseHeaders.add("Location", "/file.zip"); ex.sendResponseHeaders(302, -1); ex.close() }
        createContext("/file.zip") { ex -> ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) } }
        createContext("/missing") { ex -> ex.sendResponseHeaders(404, -1); ex.close() }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"

    @AfterEach
    fun stop() = server.stop(0)

    @Test
    fun `follows a redirect and streams to the file with progress`() {
        val out = File(tmp, "d.zip")
        val seen = mutableListOf<Pair<Long, Long>>()
        ZipDownload(allowHttp = true).download("$base/redirect", out) { done, total -> seen += done to total }
        assertArrayEquals(body, out.readBytes())
        assertEquals(0L to body.size.toLong(), seen.first())
        assertEquals(body.size.toLong() to body.size.toLong(), seen.last())
        assertTrue(seen.size >= 3)
    }

    @Test
    fun `refuses plain http, too large files and errors, leaving no partial file`() {
        val out = File(tmp, "d.zip")
        assertThrows<IOException> { ZipDownload().download("$base/file.zip", out) }
        assertThrows<IOException> { ZipDownload(maxBytes = 100_000, allowHttp = true).download("$base/file.zip", out) }
        assertThrows<IOException> { ZipDownload(allowHttp = true).download("$base/missing", out) }
        assertFalse(out.exists())
    }

    @Test
    fun `throwing from progress stops the download`() {
        val out = File(tmp, "d.zip")
        assertThrows<IllegalStateException> {
            ZipDownload(allowHttp = true).download("$base/file.zip", out) { done, _ -> check(done < 300_000) { "cancelled" } }
        }
        assertFalse(out.exists())
    }
}
