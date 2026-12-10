package io.github.louscmh.senrigan.anki

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import io.github.louscmh.senrigan.audio.ClipPlayer
import io.github.louscmh.senrigan.core.anki.NoteRole
import io.github.louscmh.senrigan.core.audio.AudioResult
import io.github.louscmh.senrigan.core.audio.WordAudio
import io.github.louscmh.senrigan.panel.AudioState
import io.github.louscmh.senrigan.panel.PanelSnackbar
import io.github.louscmh.senrigan.panel.ReviewAudio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.louscmh.senrigan.panel.ReviewData
import io.github.louscmh.senrigan.panel.ReviewPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The card review / edit page, as an activity over the game. Not in the overlay: the accessibility
 * overlay is drawn above the keyboard, so its text fields couldn't be typed into. The overlay
 * hides while this is up and comes back when it closes with Add or Back. Leaving it any other way
 * (Home, recents) means leaving the game too: the overlay closes and the bubble comes back, so
 * neither ever stays hidden.
 *
 * Gets its draft and the pictures (full and cropped, already cut from the screenshot, so it
 * doesn't depend on the overlay's screenshot staying alive) through [start]; owns the pictures.
 */
class ReviewActivity : ComponentActivity() {
    class Request(
        val data: ReviewData,
        val pictures: Map<Miner.Picture, Bitmap>,
        /** The capture's display rotation (Surface.ROTATION_*): the page opens in it, so the overlay (closed by a rotation) survives. */
        val rotation: Int,
        /**
         * Called once on the main thread: the note added (or null), the last draft, and whether
         * the user left the page some other way than Add or Back (Home, recents, another app).
         */
        val onDone: (added: Miner.Added?, draft: Miner.Draft, left: Boolean) -> Unit,
    )

    private var request: Request? = null
    private var added: Miner.Added? = null
    private var draft: Miner.Draft? = null
    private var left = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val req = pending.also { pending = null }
        if (req == null) return finish() // recreated after process death: nothing to review
        request = req
        draft = req.data.draft
        requestedOrientation = when (req.rotation) {
            android.view.Surface.ROTATION_90 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            android.view.Surface.ROTATION_180 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            android.view.Surface.ROTATION_270 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        enableEdgeToEdge()
        val miner = Miner(this)
        val player = ClipPlayer(this).also { clipPlayer = it }
        val previews = req.pictures.mapValues { it.value.asImageBitmap() }
        setContent {
            var data by remember { mutableStateOf(req.data) }
            var busy by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(error) { if (error != null) { delay(6_000); error = null } }
            // Word audio: as the overlay knew it, else fetched here (for the term as currently edited).
            var audioState by remember {
                mutableStateOf(
                    when (req.data.audioKnown) {
                        is AudioResult.Clip -> AudioState.READY
                        AudioResult.NotAvailable -> AudioState.NONE
                        is AudioResult.Failed -> AudioState.FAILED
                        null -> AudioState.LOADING
                    },
                )
            }
            fun findAudio() {
                audioState = AudioState.LOADING
                val d = data.draft
                lifecycleScope.launch {
                    val r = withContext(Dispatchers.IO) { WordAudio.default().fetch(d.term, d.reading) }
                    when (r) {
                        is AudioResult.Clip -> { data = data.copy(draft = data.draft.copy(audio = r)); draft = data.draft; audioState = AudioState.READY }
                        AudioResult.NotAvailable -> audioState = AudioState.NONE
                        is AudioResult.Failed -> audioState = AudioState.FAILED
                    }
                }
            }
            LaunchedEffect(Unit) { if (req.data.audioKnown == null && req.data.fields.containsKey(NoteRole.WORD_AUDIO)) findAudio() }
            val reviewAudio = ReviewAudio(
                state = audioState,
                onPlay = {
                    val clip = data.draft.audio
                    if (audioState == AudioState.PLAYING) player.stop()
                    else if (clip != null) {
                        audioState = AudioState.PLAYING
                        player.play(clip.bytes) { if (audioState == AudioState.PLAYING) audioState = AudioState.READY }
                    }
                },
                onRemove = {
                    player.stop()
                    data = data.copy(draft = data.draft.copy(audio = null)); draft = data.draft
                    audioState = AudioState.READY // "removed": the row offers to add it back
                },
                onFind = ::findAudio,
            )
            Box(Modifier.fillMaxSize()) {
                ReviewPage(
                    data, previews, busy,
                    onChange = { d -> data = data.copy(draft = d); draft = d },
                    onBack = ::finish,
                    audio = reviewAudio,
                    onAdd = {
                        busy = true
                        lifecycleScope.launch {
                            try {
                                val d = data.draft
                                // add() stores and recycles the bitmap it gets: hand it a copy.
                                val picture = req.pictures[d.picture]?.let { it.copy(it.config ?: Bitmap.Config.ARGB_8888, false) }
                                added = miner.add(d, picture)
                                finish()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                android.util.Log.w("Senrigan", "mining failed", e)
                                error = e.message ?: "Couldn't add the card"
                            } finally {
                                busy = false
                            }
                        }
                    },
                )
                error?.let {
                    Box(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(16.dp).widthIn(max = 480.dp)) {
                        PanelSnackbar(it, onUndo = null)
                    }
                }
            }
        }
    }

    private var clipPlayer: ClipPlayer? = null

    // Leaving (Home, recents, another app) closes it, like Back: the overlay is waiting hidden.
    override fun onStop() {
        super.onStop()
        clipPlayer?.stop()
        if (!isChangingConfigurations && !isFinishing) {
            left = true
            finish()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        clipPlayer?.stop()
        if (isChangingConfigurations) return
        val req = request ?: return
        request = null
        req.onDone(added, draft ?: req.data.draft, left)
        req.pictures.values.forEach { it.recycle() }
    }

    companion object {
        @Volatile
        private var pending: Request? = null

        fun start(context: Context, request: Request) {
            pending?.pictures?.values?.forEach { it.recycle() } // an earlier one never started
            pending = request
            context.startActivity(
                Intent(context, ReviewActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            )
        }
    }
}
