package io.github.louscmh.senrigan.ocr.lens

import io.github.louscmh.senrigan.ocr.lens.proto.AppliedFilter
import io.github.louscmh.senrigan.ocr.lens.proto.AppliedFilters
import io.github.louscmh.senrigan.ocr.lens.proto.CenterRotatedBox
import io.github.louscmh.senrigan.ocr.lens.proto.CoordinateType
import io.github.louscmh.senrigan.ocr.lens.proto.ImageData
import io.github.louscmh.senrigan.ocr.lens.proto.ImageMetadata
import io.github.louscmh.senrigan.ocr.lens.proto.ImagePayload
import io.github.louscmh.senrigan.ocr.lens.proto.LensOverlayClientContext
import io.github.louscmh.senrigan.ocr.lens.proto.LensOverlayFilterType
import io.github.louscmh.senrigan.ocr.lens.proto.LensOverlayObjectsRequest
import io.github.louscmh.senrigan.ocr.lens.proto.LensOverlayRequestContext
import io.github.louscmh.senrigan.ocr.lens.proto.LensOverlayRequestId
import io.github.louscmh.senrigan.ocr.lens.proto.LensOverlayServerRequest
import io.github.louscmh.senrigan.ocr.lens.proto.LensOverlayServerResponse
import io.github.louscmh.senrigan.ocr.lens.proto.LensRenderingEnvironment
import io.github.louscmh.senrigan.ocr.lens.proto.LocaleContext
import io.github.louscmh.senrigan.ocr.lens.proto.Platform
import io.github.louscmh.senrigan.ocr.lens.proto.RenderingContext
import io.github.louscmh.senrigan.ocr.lens.proto.Surface
import io.github.louscmh.senrigan.ocr.lens.proto.TextLayout
import io.github.louscmh.senrigan.ocr.lens.proto.WritingDirection
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlin.random.Random

/** An image already encoded for upload (JPEG at [LensClient.JPEG_QUALITY] in the app). */
class EncodedImage(val bytes: ByteArray, val width: Int, val height: Int, val mimeType: String = "image/jpeg")

/** A Lens reply: the raw protobuf (saved as lens.pb by "save as fixture") and its text layout. */
class LensResult(val rawResponse: ByteArray, val layout: LensLayout)

class LensException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Google Lens OCR over the same unofficial protobuf endpoint as Chrome's Lens overlay, ported from
 * chrome-lens-py 4.0.0 (MIT, see THIRD_PARTY_NOTICES.md). One blocking HTTP call per image; the app runs it on
 * a background thread with its own overall timeout (Lens is skipped when offline).
 *
 * Uses HttpURLConnection so it runs unchanged on the JVM and on Android.
 */
class LensClient(
    private val endpoint: String = ENDPOINT,
    private val apiKey: String = API_KEY,
    private val timeoutMillis: Int = 4_000,
    private val language: String = "ja",
    private val region: String = "US",
    private val timeZone: String = "America/New_York",
) {
    /**
     * Send [image] and read the text layout. [originalWidth] × [originalHeight] is the screenshot's
     * size before any downscaling: Lens boxes are normalized, so they map back onto the original.
     */
    fun recognize(image: EncodedImage, originalWidth: Int, originalHeight: Int): LensResult {
        val body = buildRequest(image)
        val conn = URI(endpoint).toURL().openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = timeoutMillis
            conn.readTimeout = timeoutMillis
            conn.setRequestProperty("Content-Type", "application/x-protobuf")
            conn.setRequestProperty("X-Goog-Api-Key", apiKey)
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            val status = conn.responseCode
            if (status != 200) {
                val detail = conn.errorStream?.use { it.readBytes().decodeToString().take(200) }.orEmpty()
                throw LensException("Lens HTTP $status $detail".trim())
            }
            val raw = conn.inputStream.use { it.readBytes() }
            return LensResult(raw, parseResponse(raw, originalWidth, originalHeight))
        } catch (e: LensException) {
            throw e
        } catch (e: IOException) {
            throw LensException("Lens request failed: ${e.message}", e)
        } finally {
            conn.disconnect()
        }
    }

    /** The serialized LensOverlayServerRequest (mirrors chrome-lens-py's objects request). */
    fun buildRequest(
        image: EncodedImage,
        uuid: Long = Random.nextLong(0, Long.MAX_VALUE),
        nowMicros: Long = System.currentTimeMillis() * 1000,
    ): ByteArray {
        val request = LensOverlayServerRequest(
            objects_request = LensOverlayObjectsRequest(
                request_context = LensOverlayRequestContext(
                    request_id = LensOverlayRequestId(
                        uuid = uuid,
                        sequence_id = 1,
                        image_sequence_id = 1,
                        time_usec = nowMicros,
                        // Chromium states the type only for WebP uploads; JPEG is the default.
                        mime_type = if (image.mimeType == "image/jpeg") "" else image.mimeType,
                    ),
                    client_context = LensOverlayClientContext(
                        platform = Platform.PLATFORM_WEB,
                        surface = Surface.SURFACE_CHROMIUM,
                        locale_context = LocaleContext(language = language, region = region, time_zone = timeZone),
                        // Chromium always sends exactly one filter.
                        client_filters = AppliedFilters(filter = listOf(AppliedFilter(filter_type = LensOverlayFilterType.AUTO_FILTER))),
                        rendering_context = RenderingContext(rendering_environment = LensRenderingEnvironment.RENDERING_ENV_LENS_OVERLAY),
                    ),
                ),
                image_data = ImageData(
                    payload = ImagePayload(image_bytes = image.bytes.toByteString()),
                    image_metadata = ImageMetadata(width = image.width, height = image.height),
                ),
            ),
        )
        return LensOverlayServerRequest.ADAPTER.encode(request)
    }

    companion object {
        /** The only endpoint known to serve Lens (what Chromium's lens overlay talks to). */
        const val ENDPOINT = "https://lensfrontend-pa.googleapis.com/v1/crupload"

        /**
         * Chromium's public Lens key, the one open-source Lens clients (chrome-lens-py among them)
         * use. Not a private secret: it isn't tied to an account and nothing is billed to it.
         */
        const val API_KEY = "AIzaSyDr2UxVnv_U85AbhhY8XSHSIavUW0DC-sY" // gitleaks:allow

        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        /** Chromium's kLensOverlayImageCompressionQuality. */
        const val JPEG_QUALITY = 40

        private const val MAX_AREA = 1_500_000
        private const val MAX_WIDTH = 1600
        private const val MAX_HEIGHT = 1600

        /**
         * Upload size for a [width] × [height] image: Chromium shrinks only when the image is both
         * large (area > 1.5 MP) and oversized (wider or taller than 1600 px), keeping the aspect.
         */
        fun uploadSize(width: Int, height: Int): Pair<Int, Int> {
            if (width.toLong() * height <= MAX_AREA || (width <= MAX_WIDTH && height <= MAX_HEIGHT)) return width to height
            val scale = minOf(MAX_WIDTH.toDouble() / width, MAX_HEIGHT.toDouble() / height)
            return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
        }

        /** Decode a raw response; throws [LensException] for a server error or a missing layout. */
        fun parseResponse(raw: ByteArray, width: Int, height: Int): LensLayout {
            val response = try {
                LensOverlayServerResponse.ADAPTER.decode(raw)
            } catch (e: IOException) {
                throw LensException("unreadable Lens response", e)
            }
            response.error?.let { throw LensException("Lens error ${it.error_type}") }
            val layout = response.objects_response?.text?.text_layout ?: TextLayout()
            return layoutOf(layout, width, height)
        }

        /** The protobuf text layout as a [LensLayout] (same shape as one read from lens.json). */
        fun layoutOf(layout: TextLayout, width: Int, height: Int) = LensLayout(width, height, layout.paragraphs.map { p ->
            LensParagraph(
                box = p.geometry?.bounding_box?.toNormBox() ?: throw LensException("Lens paragraph without geometry"),
                vertical = p.writing_direction == WritingDirection.WRITING_DIRECTION_TOP_TO_BOTTOM,
                lines = p.lines.map { l ->
                    LensLine(
                        box = l.geometry?.bounding_box?.toNormBox() ?: throw LensException("Lens line without geometry"),
                        words = l.words.map { w -> LensWord(w.plain_text, w.text_separator, w.geometry?.bounding_box?.toNormBox()) },
                    )
                },
            )
        })

        private fun CenterRotatedBox.toNormBox(): NormBox {
            if (coordinate_type != CoordinateType.NORMALIZED && coordinate_type != CoordinateType.COORDINATE_TYPE_UNSPECIFIED) {
                throw LensException("unsupported Lens coordinate type $coordinate_type")
            }
            return NormBox(center_x.exact(), center_y.exact(), width.exact(), height.exact(), rotation_z.exact())
        }

        /**
         * A float as the shortest decimal that reads back as it, then as a double. Saved lens.json
         * fixtures store Lens's floats that way (protobuf's JSON printer), so live responses and
         * fixtures produce the same pixel boxes.
         */
        private fun Float.exact(): Double = toString().toDouble()
    }
}
