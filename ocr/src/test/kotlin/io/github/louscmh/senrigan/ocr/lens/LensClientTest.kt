package io.github.louscmh.senrigan.ocr.lens

import io.github.louscmh.senrigan.ocr.Fixtures
import io.github.louscmh.senrigan.ocr.jsonDiff
import io.github.louscmh.senrigan.ocr.lens.proto.CenterRotatedBox
import io.github.louscmh.senrigan.ocr.lens.proto.CoordinateType
import io.github.louscmh.senrigan.ocr.lens.proto.Geometry
import io.github.louscmh.senrigan.ocr.lens.proto.LensOverlayFilterType
import io.github.louscmh.senrigan.ocr.lens.proto.LensOverlayObjectsResponse
import io.github.louscmh.senrigan.ocr.lens.proto.LensOverlayServerError
import io.github.louscmh.senrigan.ocr.lens.proto.LensOverlayServerRequest
import io.github.louscmh.senrigan.ocr.lens.proto.LensOverlayServerResponse
import io.github.louscmh.senrigan.ocr.lens.proto.Platform
import io.github.louscmh.senrigan.ocr.lens.proto.Surface
import io.github.louscmh.senrigan.ocr.lens.proto.Text
import io.github.louscmh.senrigan.ocr.lens.proto.TextLayout
import io.github.louscmh.senrigan.ocr.lens.proto.WritingDirection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class LensClientTest {
    companion object {
        @JvmStatic
        fun fixtures() = Fixtures.names

        /**
         * A saved lens.json as the protobuf it came from (the inverse of protobuf's JSON printer
         * for the fields we use), so the live decoding path can be checked against fixtures.
         */
        fun protoFromLensJson(root: JsonElement): TextLayout {
            fun JsonElement.o(k: String) = (this as JsonObject)[k]
            fun JsonElement.arr(k: String) = (o(k) as? JsonArray).orEmpty()
            fun JsonElement.str(k: String) = o(k)?.jsonPrimitive?.content
            fun JsonElement.geometry(): Geometry? = o("geometry")?.o("bounding_box")?.let { bb ->
                fun f(k: String) = bb.o(k)?.jsonPrimitive?.float ?: 0f
                Geometry(bounding_box = CenterRotatedBox(f("center_x"), f("center_y"), f("width"), f("height"), f("rotation_z"),
                    CoordinateType.valueOf(bb.str("coordinate_type") ?: "COORDINATE_TYPE_UNSPECIFIED")))
            }
            val paragraphs = root.o("objects_response")?.o("text")?.o("text_layout")?.arr("paragraphs").orEmpty()
            return TextLayout(paragraphs = paragraphs.map { p ->
                TextLayout.Paragraph(
                    geometry = p.geometry(),
                    writing_direction = WritingDirection.valueOf(p.str("writing_direction") ?: "DEFAULT_WRITING_DIRECTION_LEFT_TO_RIGHT"),
                    lines = p.arr("lines").map { l ->
                        TextLayout.Line(geometry = l.geometry(), words = l.arr("words").map { w ->
                            TextLayout.Word(plain_text = w.str("plain_text").orEmpty(), text_separator = w.str("text_separator").orEmpty(), geometry = w.geometry())
                        })
                    },
                )
            })
        }
    }

    private val image = EncodedImage(byteArrayOf(1, 2, 3), 1280, 720)

    @Test
    fun `request carries the image and Chromium's client context`() {
        val bytes = LensClient(language = "ja").buildRequest(image, uuid = 42, nowMicros = 1_000_000)
        val req = LensOverlayServerRequest.ADAPTER.decode(bytes).objects_request!!
        val id = req.request_context!!.request_id!!
        assertEquals(42L, id.uuid)
        assertEquals(1, id.sequence_id)
        assertEquals(1, id.image_sequence_id)
        assertEquals(1_000_000L, id.time_usec)
        assertEquals("", id.mime_type)
        val ctx = req.request_context!!.client_context!!
        assertEquals(Platform.PLATFORM_WEB, ctx.platform)
        assertEquals(Surface.SURFACE_CHROMIUM, ctx.surface)
        assertEquals("ja", ctx.locale_context!!.language)
        assertEquals(listOf(LensOverlayFilterType.AUTO_FILTER), ctx.client_filters!!.filter.map { it.filter_type })
        assertArrayEquals(byteArrayOf(1, 2, 3), req.image_data!!.payload!!.image_bytes.toByteArray())
        assertEquals(1280 to 720, req.image_data!!.image_metadata!!.let { it.width to it.height })
    }

    @Test
    fun `upload size follows Chromium's downscale rule`() {
        assertEquals(1600 to 900, LensClient.uploadSize(1600, 900))     // 1.44 MP: kept
        assertEquals(1600 to 993, LensClient.uploadSize(1753, 1088))   // 1.9 MP and wider than 1600
        assertEquals(1600 to 720, LensClient.uploadSize(3200, 1440))
        assertEquals(1000 to 1500, LensClient.uploadSize(1000, 1500))  // 1.5 MP exactly: kept
        assertEquals(1600 to 800, LensClient.uploadSize(2000, 1000))
    }

    @Test
    fun `server error becomes an exception`() {
        val raw = LensOverlayServerResponse.ADAPTER.encode(
            LensOverlayServerResponse(error = LensOverlayServerError(error_type = LensOverlayServerError.ErrorType.MISSING_REQUEST)),
        )
        val e = assertThrows<LensException> { LensClient.parseResponse(raw, 100, 100) }
        assertTrue("MISSING_REQUEST" in e.message!!)
        assertThrows<LensException> { LensClient.parseResponse(byteArrayOf(0x0a, 0x7f), 100, 100) }
    }

    @Test
    fun `empty response is an empty layout`() {
        val raw = LensOverlayServerResponse.ADAPTER.encode(LensOverlayServerResponse())
        assertEquals(LensLayout(100, 50, emptyList()), LensClient.parseResponse(raw, 100, 50))
    }

    @ParameterizedTest
    @MethodSource("fixtures")
    fun `protobuf response gives the same ocr json as the saved lens json`(name: String) {
        val json = Fixtures.json(name, "lens.json")
        val layout = LensLayout.fromLensJson(json)
        val raw = LensOverlayServerResponse.ADAPTER.encode(
            LensOverlayServerResponse(objects_response = LensOverlayObjectsResponse(text = Text(text_layout = protoFromLensJson(json)))),
        )
        val fromProto = LensClient.parseResponse(raw, layout.imageWidth, layout.imageHeight)
        // proto3 can't tell a missing separator from an empty one; the normalizer treats both alike.
        assertEquals(layout.withoutEmptySeparators(), fromProto.withoutEmptySeparators())
        val diff = jsonDiff(Fixtures.json(name, "ocr.json"), Json.parseToJsonElement(LensNormalizer.normalize(fromProto).toJson()), 0.01)
        assertTrue(diff.isEmpty(), diff.take(10).joinToString("\n"))
    }

    private fun LensLayout.withoutEmptySeparators() = copy(paragraphs = paragraphs.map { p ->
        p.copy(lines = p.lines.map { l -> l.copy(words = l.words.map { w -> w.copy(separator = w.separator?.ifEmpty { null }) }) })
    })
}
