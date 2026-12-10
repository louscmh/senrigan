package io.github.louscmh.senrigan.overlay

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.louscmh.senrigan.ocr.OcrDocument
import io.github.louscmh.senrigan.panel.ImportProgress
import io.github.louscmh.senrigan.panel.PanelData
import io.github.louscmh.senrigan.ocr.tap.Run
import io.github.louscmh.senrigan.ocr.tap.TapMapper
import io.github.louscmh.senrigan.ocr.tap.TapResult

/**
 * One capture: the frozen screenshot and what's known about it so far. Compose state, so the
 * overlay redraws when OCR finishes. The screenshot bitmap is owned here and recycled by
 * [OverlayWindow] when the overlay closes.
 */
class OverlaySession(val screenshot: Bitmap, val source: String) {
    companion object {
        fun minedKey(term: String, reading: String) = "$term\u0000$reading"
    }

    sealed interface Phase {
        data object Loading : Phase

        /** [engine]: which OCR produced [doc] ("lens", "mlkit" or "fixture"), shown on debug builds. */
        class Ready(val doc: OcrDocument, val engine: String, val note: String? = null) : Phase {
            val runs: List<Run> = TapMapper.runs(doc)
        }

        class Failed(val message: String) : Phase

        /** The screenshot is black apart from the system bars (protected content): no OCR was run. */
        data object Black : Phase
    }

    var phase: Phase by mutableStateOf(Phase.Loading)

    /** The panel for the last tap that hit text (its entries already presented). Null = no panel. */
    var panel: PanelData? by mutableStateOf(null)

    /** The last tap that hit text: drives the highlight. */
    val tap: TapResult? get() = panel?.tap

    /**
     * Mined state per entry ([minedKey]), filled by OverlayMining: checked when an entry is shown,
     * updated after adding and undoing. Read it through OverlayMining.minedDeck.
     */
    val mined: androidx.compose.runtime.snapshots.SnapshotStateMap<String, String> = androidx.compose.runtime.mutableStateMapOf()

    /** Word audio per entry ([minedKey]) for this capture: drives the speaker button. */
    val audio: androidx.compose.runtime.snapshots.SnapshotStateMap<String, io.github.louscmh.senrigan.panel.AudioState> = androidx.compose.runtime.mutableStateMapOf()

    /** Fetches per entry ([minedKey]); a finished one holds its result (the session's clip cache, a few KB each). */
    val audioFetches = HashMap<String, kotlinx.coroutines.Deferred<io.github.louscmh.senrigan.core.audio.AudioResult>>()

    /** The panel's snackbar ("Added to <deck>" + Undo, or an error). */
    var snack: Snack? by mutableStateOf(null)

    /** A mining action is running (buttons wait). */
    var mining: Boolean by mutableStateOf(false)

    /** [undo]: the note just added (Undo deletes it), for the entry [term]/[reading]. */
    class Snack(
        val text: String,
        val undo: io.github.louscmh.senrigan.anki.Miner.Added? = null,
        val term: String = "",
        val reading: String = "",
        val id: Long = System.nanoTime(),
    )

    /** A dictionary import running while the overlay is open (the panel shows a strip). */
    var importing: ImportProgress? by mutableStateOf(null)

    /** The bubble's position in screen pixels: the overlay's exit control replaces it there. */
    var exitButton: android.graphics.Rect? = null

    /** When the screen was captured. */
    val capturedAt: java.time.Instant = java.time.Instant.now()

    /** Package of the app in the foreground at capture time (the game), if known. */
    var foregroundPackage: String? = null

    /** Display rotation at capture time (Surface.ROTATION_0…270). */
    var rotation: Int = 0

    /** Debug: set once "Save fixture" has written this capture. */
    var fixtureSaved: Boolean by mutableStateOf(false)

    /** Lens's raw protobuf reply, kept for the debug "save as fixture" action. */
    var rawLens: ByteArray? = null
}
