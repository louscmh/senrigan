package io.github.louscmh.senrigan.recognition

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Point as AndroidPoint
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import io.github.louscmh.senrigan.ocr.OcrDocument
import io.github.louscmh.senrigan.ocr.lens.EncodedImage
import io.github.louscmh.senrigan.ocr.lens.LensClient
import io.github.louscmh.senrigan.ocr.lens.LensNormalizer
import io.github.louscmh.senrigan.ocr.mlkit.MlKitBlock
import io.github.louscmh.senrigan.ocr.mlkit.MlKitElement
import io.github.louscmh.senrigan.ocr.mlkit.MlKitLine
import io.github.louscmh.senrigan.ocr.mlkit.MlKitNormalizer
import io.github.louscmh.senrigan.ocr.mlkit.MlKitSymbol
import io.github.louscmh.senrigan.ocr.mlkit.MlKitText
import io.github.louscmh.senrigan.ocr.mlkit.Point
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** An OCR result: the document, which engine made it, and Lens's raw reply (for "save as fixture"). */
class Recognition(val doc: OcrDocument, val engine: String, val rawLens: ByteArray? = null, val note: String? = null)

/**
 * Screenshot → ocr.json. Google Lens first; ML Kit (on the phone) when Lens fails or takes longer
 * than the Lens timeout (Settings.LensTimeoutMs, read at each capture), and straight away when the
 * phone is offline.
 */
class Recognizer(
    private val context: Context,
    private val lensTimeoutMillis: () -> Long = {
        io.github.louscmh.senrigan.settings.SettingsStore.get(context)[io.github.louscmh.senrigan.settings.Settings.LensTimeoutMs].toLong()
    },
) {
    /**
     * ML Kit's client keeps its model in memory (about 42 MB) until it's closed, so it's closed
     * after [MLKIT_IDLE_MS] without an ML Kit capture and created again for the next one. Not
     * right away: several offline captures in a row then reuse the loaded model. Used from the
     * main thread only (the service's scope is the main scope).
     */
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val mlkit = IdleClient(
        idleMillis = MLKIT_IDLE_MS,
        schedule = { delay, callback ->
            val runnable = Runnable { callback() }
            mainHandler.postDelayed(runnable, delay);
            { mainHandler.removeCallbacks(runnable) }
        },
        create = { TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()) },
        close = { it.close(); Log.i(TAG, "ML Kit client closed after ${MLKIT_IDLE_MS / 1000} s idle or at shutdown") },
    )

    /**
     * Recognize [screenshot]. A working copy at Lens's upload size is made before the first
     * suspension, so the caller may recycle the screenshot (overlay closed) while OCR is still
     * running; the copy is left to the garbage collector.
     */
    suspend fun recognize(screenshot: Bitmap, scope: CoroutineScope, engine: OcrEngine = OcrEngine.AUTO): Recognition {
        val timeout = lensTimeoutMillis()
        val lens = LensClient(timeoutMillis = timeout.toInt()) // stateless: one per capture, with the current timeout
        val fullW = screenshot.width
        val fullH = screenshot.height
        val (w, h) = LensClient.uploadSize(fullW, fullH)
        val work = if (w == fullW && h == fullH) screenshot.copy(Bitmap.Config.ARGB_8888, false)
        else Bitmap.createScaledBitmap(screenshot, w, h, true)

        if (engine == OcrEngine.FAIL) throw java.io.IOException("simulated OCR failure (debug)")
        if (engine == OcrEngine.MLKIT) return Recognition(runMlKit(work, fullW, fullH), "mlkit", note = "forced")
        if (engine == OcrEngine.OFFLINE) return Recognition(runMlKit(work, fullW, fullH), "mlkit", note = "offline")
        if (engine == OcrEngine.AUTO && !isOnline()) return Recognition(runMlKit(work, fullW, fullH), "mlkit", note = "offline")
        val jpeg = withContext(Dispatchers.Default) {
            ByteArrayOutputStream().use { out ->
                work.compress(Bitmap.CompressFormat.JPEG, LensClient.JPEG_QUALITY, out)
                out.toByteArray()
            }
        }
        suspend fun runLens() = withContext(Dispatchers.IO) {
            val result = lens.recognize(EncodedImage(jpeg, w, h), fullW, fullH)
            Recognition(LensNormalizer.normalize(result.layout), "lens", result.rawResponse)
        }
        // Forced Lens: no fallback, so a failure shows up as an error in the overlay.
        if (engine == OcrEngine.LENS) return runLens().let { Recognition(it.doc, it.engine, it.rawLens, note = "forced") }

        // Lens runs as its own job so the timeout can give up on it without waiting: a blocking
        // HTTP read can't be interrupted, so it's left to finish (or time out) on its own.
        val lensJob = scope.async { runCatching { runLens() } }
        val lensResult = withTimeoutOrNull(timeout) { lensJob.await() }
        lensResult?.getOrNull()?.let { return it }
        lensJob.cancel()
        val why = lensResult?.exceptionOrNull()?.let { "Lens failed: ${it.message}" } ?: "Lens timed out"
        Log.w(TAG, why)
        return Recognition(runMlKit(work, fullW, fullH), "mlkit", note = why)
    }

    /** ML Kit on [work]; its coordinates are scaled back to the [fullW] × [fullH] screenshot. */
    private suspend fun runMlKit(work: Bitmap, fullW: Int, fullH: Int): OcrDocument {
        // Main thread for the client's bookkeeping; ML Kit does the recognition on its own threads.
        val text = withContext(Dispatchers.Main.immediate) {
            mlkit.use { client ->
                suspendCancellableCoroutine<Text> { cont ->
                    client.process(InputImage.fromBitmap(work, 0))
                        .addOnSuccessListener { cont.resume(it) }
                        .addOnFailureListener { cont.resumeWithException(it) }
                }
            }
        }
        val scale = fullW.toDouble() / work.width
        return withContext(Dispatchers.Default) { MlKitNormalizer.normalize(text.toPlain(fullW, fullH, scale)) }
    }

    private fun isOnline(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** Service shutdown: closes the ML Kit client if one is loaded (and doesn't create one). */
    fun close() = mlkit.close()

    companion object {
        private const val TAG = "SenriganOcr"

        /** How long the ML Kit client is kept after its last capture. */
        const val MLKIT_IDLE_MS = 60_000L

        /** ML Kit's objects → plain data for :ocr's MlKitNormalizer, points multiplied by [scale]. */
        fun Text.toPlain(width: Int, height: Int, scale: Double) = MlKitText(width, height, textBlocks.map { b ->
            fun Array<AndroidPoint>.toPoints() = takeIf { it.size == 4 }?.map { Point(it.x * scale, it.y * scale) }
            MlKitBlock(b.lines.mapNotNull { l ->
                val corners = l.cornerPoints?.toPoints() ?: return@mapNotNull null
                MlKitLine(l.text, corners, l.elements.mapNotNull { e ->
                    val ec = e.cornerPoints?.toPoints() ?: return@mapNotNull null
                    MlKitElement(e.text, ec, e.symbols.mapNotNull { s -> s.cornerPoints?.toPoints()?.let { MlKitSymbol(s.text, it) } })
                })
            })
        })
    }
}
