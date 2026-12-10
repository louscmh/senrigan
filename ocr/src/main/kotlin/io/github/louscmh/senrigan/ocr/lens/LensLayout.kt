package io.github.louscmh.senrigan.ocr.lens

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * The part of a Lens response the normalizer needs: paragraph → line → word, each with a box in
 * normalized (0..1) image coordinates. Both the live protobuf response and saved lens.json
 * fixtures are read into this, so they go through exactly the same normalizer.
 */
data class LensLayout(val imageWidth: Int, val imageHeight: Int, val paragraphs: List<LensParagraph>) {
    companion object {
        /**
         * A saved lens.json: `{"capture": {"image_size": [w, h], …}, "objects_response": …}`, where
         * objects_response is the protobuf as JSON with the original field names (proto3 JSON
         * omits fields at their default value, so every number defaults to 0).
         */
        fun fromLensJson(root: JsonElement): LensLayout {
            val size = root.obj("capture")!!.getValue("image_size").jsonArray
            val paragraphs = root.obj("objects_response")?.obj("text")?.obj("text_layout")
                ?.get("paragraphs")?.jsonArray.orEmpty()
            return LensLayout(size[0].jsonPrimitive.int, size[1].jsonPrimitive.int, paragraphs.map { p ->
                LensParagraph(
                    box = p.geometry() ?: error("Lens paragraph without geometry"),
                    vertical = p.string("writing_direction") == "WRITING_DIRECTION_TOP_TO_BOTTOM",
                    lines = p.array("lines").map { l ->
                        LensLine(
                            box = l.geometry() ?: error("Lens line without geometry"),
                            words = l.array("words").map { w ->
                                LensWord(w.string("plain_text").orEmpty(), w.string("text_separator"), w.geometry())
                            },
                        )
                    },
                )
            })
        }

        private fun JsonElement.obj(key: String): JsonObject? = (this as? JsonObject)?.get(key) as? JsonObject
        private fun JsonElement.string(key: String): String? = (this as JsonObject)[key]?.jsonPrimitive?.content
        private fun JsonElement.array(key: String): JsonArray = (this as JsonObject)[key] as? JsonArray ?: JsonArray(emptyList())

        private fun JsonElement.geometry(): NormBox? {
            val bb = obj("geometry")?.obj("bounding_box") ?: return null
            fun num(k: String) = bb[k]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val type = bb[COORDINATE_TYPE]?.jsonPrimitive?.content ?: "NORMALIZED"
            require(type == "NORMALIZED") { "unsupported Lens coordinate type $type" }
            return NormBox(num("center_x"), num("center_y"), num("width"), num("height"), num("rotation_z"))
        }

        private const val COORDINATE_TYPE = "coordinate_type"
    }
}

data class LensParagraph(val box: NormBox, val vertical: Boolean, val lines: List<LensLine>)

data class LensLine(val box: NormBox, val words: List<LensWord>)

/** [separator]: what follows the word (`""` inside Japanese text, `" "` after a line's last word). */
data class LensWord(val text: String, val separator: String?, val box: NormBox?)

/** A Lens bounding box: center and size as fractions of the image, rotation in radians. */
data class NormBox(val centerX: Double, val centerY: Double, val width: Double, val height: Double, val rotationZ: Double)
