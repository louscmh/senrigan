package io.github.louscmh.senrigan.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.compose.ui.geometry.Offset
import io.github.louscmh.senrigan.BuildConfig
import io.github.louscmh.senrigan.recognition.OcrEngine
import io.github.louscmh.senrigan.ocr.lens.LensLayout
import io.github.louscmh.senrigan.ocr.lens.LensNormalizer
import io.github.louscmh.senrigan.overlay.OverlaySession
import io.github.louscmh.senrigan.recognition.BlackCapture
import io.github.louscmh.senrigan.service.SenriganService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Debug builds only (src/debug; src/release has an empty stub). [saveCapture] backs the overlay's
 * "Save fixture" chip. [install] opens the overlay on a saved fixture instead of a live
 * screenshot (create the folder with run-as first, see docs/DEVELOPING.md › Debug builds):
 *
 *     adb shell run-as io.github.louscmh.senrigan.debug mkdir -p /sdcard/Android/data/io.github.louscmh.senrigan.debug/files/fixtures/<name>
 *     adb push fixtures/<name>/. /sdcard/Android/data/io.github.louscmh.senrigan.debug/files/fixtures/<name>/
 *     adb shell am broadcast -a io.github.louscmh.senrigan.debug.DEBUG_OVERLAY --es fixture <name> \
 *         [--ei tap_x <px> --ei tap_y <px>]
 *
 * The receiver is registered by the running service rather than declared in the manifest, because
 * Android doesn't deliver implicit broadcasts (no package named) to manifest receivers. Only
 * senders holding DUMP may send it, which the adb shell does and ordinary apps don't.
 */
object DebugHooks {
    private const val TAG = "SenriganDebug"

    fun install(service: SenriganService): () -> Unit {
        val action = service.packageName + ".DEBUG_OVERLAY"
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val name = intent.getStringExtra("fixture")
                if (name == null) {
                    Log.w(TAG, "missing --es fixture <name>")
                    return
                }
                val tap = if (intent.hasExtra("tap_x") && intent.hasExtra("tap_y")) {
                    Offset(intent.getIntExtra("tap_x", 0).toFloat(), intent.getIntExtra("tap_y", 0).toFloat())
                } else {
                    null
                }
                openFixture(service, name, tap)
            }
        }
        service.registerReceiver(receiver, IntentFilter(action), android.Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        // DUMP_ANKI: AnkiDroid note types → files/anki/notetypes.json (see AnkiDump).
        val ankiReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                service.scope.launch {
                    runCatching { withContext(Dispatchers.IO) { AnkiDump.dump(service) } }
                        .onSuccess { Log.i(TAG, "anki dump: adb pull ${it.path.replace("/storage/emulated/0", "/sdcard")}") }
                        .onFailure { Log.e(TAG, "anki dump failed", it) }
                }
            }
        }
        service.registerReceiver(ankiReceiver, IntentFilter(service.packageName + ".DUMP_ANKI"),
            android.Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        // DUMP_STATE: one log line (overlay, capture, bubble, guards, rotation) for adb checks.
        val stateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                Log.i(TAG, "state: ${service.debugState()}")
            }
        }
        service.registerReceiver(stateReceiver, IntentFilter(service.packageName + ".DUMP_STATE"),
            android.Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        // DEBUG_SET: the home screen's debug switches from adb,
        //   --es engine AUTO|LENS|MLKIT|OFFLINE|FAIL   --ez simulate_import true|false
        val setReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                intent.getStringExtra("engine")?.let { name ->
                    OcrEngine.entries.firstOrNull { it.name == name }?.let { OcrEngine.set(service, it) }
                }
                if (intent.hasExtra("simulate_import")) OcrEngine.setSimulateImport(service, intent.getBooleanExtra("simulate_import", false))
                Log.i(TAG, "debug set: engine=${OcrEngine.current(service)} simulateImport=${OcrEngine.simulateImport(service)}")
            }
        }
        service.registerReceiver(setReceiver, IntentFilter(service.packageName + ".DEBUG_SET"),
            android.Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        // ANKI_SELFTEST: checks the AnkiDroid provider calls end to end on a throwaway note in
        // senrigan-test (added, found, deleted again). Logs each step.
        val ankiTestReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                service.scope.launch(Dispatchers.IO) {
                    val log = { m: String -> Log.i(TAG, "anki selftest: $m") }
                    runCatching {
                        val anki = io.github.louscmh.senrigan.anki.AnkiDroid(service)
                        log("installed=${anki.isInstalled} permission=${anki.hasPermission}")
                        val mapping = io.github.louscmh.senrigan.anki.MiningSettings.activeMapping(service, anki)
                        log("note type=${mapping.noteType} roles=${mapping.roles}")
                        val model = anki.modelId(mapping.noteType)
                        val deck = anki.deckId(io.github.louscmh.senrigan.anki.Miner.TEST_DECK)
                        log("model=$model deck=$deck")
                        val png = java.io.File(java.io.File(service.cacheDir, "anki-media").apply { mkdirs() }, "senrigan_selftest.webp")
                        android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.WEBP_LOSSY, 80, png.outputStream())
                        val media = anki.addMedia(png, png.name).also { png.delete() }
                        log("media stored as $media")
                        val word = "senrigan-selftest-${System.currentTimeMillis()}"
                        val values = io.github.louscmh.senrigan.core.anki.NoteRole.entries.associateWith { "selftest" } +
                            mapOf(io.github.louscmh.senrigan.core.anki.NoteRole.TERM to word,
                                io.github.louscmh.senrigan.core.anki.NoteRole.READING to "せるふてすと",
                                io.github.louscmh.senrigan.core.anki.NoteRole.PICTURE to "<img src=\"$media\">")
                        val fields = mapping.fieldValues(values)
                        val note = anki.addNote(model, deck, fields, listOf("senrigan", "senrigan::selftest"))
                        log("added note $note")
                        val found = anki.findExisting(mapping.duplicateSearch(word, "せるふてすと")!!)
                        log("duplicate search → $found")
                        log("deleted=${anki.deleteNote(note)}")
                        log("after delete → ${anki.findExisting(mapping.duplicateSearch(word, "せるふてすと")!!)}")
                    }.onFailure { Log.e(TAG, "anki selftest failed", it) }
                }
            }
        }
        service.registerReceiver(ankiTestReceiver, IntentFilter(service.packageName + ".ANKI_SELFTEST"),
            android.Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        // ANKI_TEST_NOTES: logs the notes Senrigan mined into senrigan-test (fields shortened);
        // `--ez delete true` deletes them, `--es delete_ids 1,2` only those. Only that deck and the
        // senrigan tag, never other notes. `--ez decks true` also logs every deck's name (reads only).
        val testNotesReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val delete = intent.getBooleanExtra("delete", false)
                val deleteIds = intent.getStringExtra("delete_ids")?.split(',')?.mapNotNull { it.trim().toLongOrNull() }?.toSet().orEmpty()
                // `--es demo_audio <id>`: puts a placeholder [sound:] in that test note's WordAudio
                // (Senrigan note type), to see the play button before word audio exists.
                // `--es dump_id <id>`: writes that note's full fields to files/notes/<id>.txt.
                val dumpId = intent.getStringExtra("dump_id")?.toLongOrNull()
                val demoAudio = intent.getStringExtra("demo_audio")?.toLongOrNull()
                service.scope.launch(Dispatchers.IO) {
                    runCatching {
                        val anki = io.github.louscmh.senrigan.anki.AnkiDroid(service)
                        if (intent.getBooleanExtra("decks", false)) Log.i(TAG, "decks: " + anki.deckNames().joinToString(" | "))
                        val notes = anki.notes("\"deck:${io.github.louscmh.senrigan.anki.Miner.TEST_DECK}\" tag:senrigan")
                        Log.i(TAG, "test notes: ${notes.size}")
                        for ((id, fields) in notes) {
                            Log.i(TAG, "note $id: " + fields.joinToString(" | ") { it.take(160).replace("\n", " ") })
                            if (id == dumpId) {
                                // The whole note, one field per block, to pull and read:
                                // files/notes/<id>.txt in the app's external files dir.
                                val out = File(service.getExternalFilesDir("notes"), "$id.txt")
                                out.writeText(fields.joinToString("\n\n==== field ====\n"))
                                Log.i(TAG, "  dumped to $out")
                            }
                            if (delete || id in deleteIds) Log.i(TAG, "  deleted=${anki.deleteNote(id)}")
                            if (id == demoAudio) {
                                val i = io.github.louscmh.senrigan.core.anki.SenriganNoteType.FIELDS.indexOf("WordAudio")
                                if (fields.size == io.github.louscmh.senrigan.core.anki.SenriganNoteType.FIELDS.size) {
                                    val updated = fields.toMutableList().also { it[i] = "[sound:senrigan_demo.mp3]" }
                                    Log.i(TAG, "  demo audio set=${anki.updateNoteFields(id, updated)}")
                                }
                            }
                        }
                    }.onFailure { Log.e(TAG, "test notes failed", it) }
                }
            }
        }
        service.registerReceiver(testNotesReceiver, IntentFilter(service.packageName + ".ANKI_TEST_NOTES"),
            android.Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        // ANKI_MINED: the "already mined" check for --es term X --es reading Y in each scope, as the
        // panel runs it (Settings › Anki); logs the search and what it finds. Reads only.
        val minedReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val term = intent.getStringExtra("term") ?: return
                val reading = intent.getStringExtra("reading") ?: term
                service.scope.launch(Dispatchers.IO) {
                    runCatching {
                        val anki = io.github.louscmh.senrigan.anki.AnkiDroid(service)
                        val configured = io.github.louscmh.senrigan.anki.MiningSettings.configured(service)
                        val deck = io.github.louscmh.senrigan.settings.SettingsStore.get(service)[io.github.louscmh.senrigan.settings.Settings.Deck]
                        val M = io.github.louscmh.senrigan.core.anki.NoteMapping
                        for ((scope, search) in listOf(
                            "DECK" to M.duplicateSearch(configured, term, reading, deck = deck),
                            "NOTE_TYPES" to M.duplicateSearch(configured, term, reading),
                            "COLLECTION" to M.duplicateSearch(M.collectionMappings(anki.noteTypes()), term, reading),
                        )) {
                            val found = search?.let { anki.findExisting(it) }
                            Log.i(TAG, "mined $scope: ${found?.let { "note ${it.noteId} in ${it.deckName}" } ?: "not mined"} · ${search?.take(200)}")
                        }
                    }.onFailure { Log.e(TAG, "mined check failed", it) }
                }
            }
        }
        service.registerReceiver(minedReceiver, IntentFilter(service.packageName + ".ANKI_MINED"),
            android.Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        return {
            service.unregisterReceiver(minedReceiver)
            service.unregisterReceiver(testNotesReceiver)
            service.unregisterReceiver(ankiTestReceiver)
            service.unregisterReceiver(receiver)
            service.unregisterReceiver(ankiReceiver)
            service.unregisterReceiver(stateReceiver)
            service.unregisterReceiver(setReceiver)
        }
    }

    /**
     * "Save fixture" in the overlay: writes the capture to
     * `files/captures/capture-<yyyyMMdd-HHmmss>/` in the app's external files dir:
     * `screenshot.png` (full resolution), `lens.pb` (Lens's raw reply, if Lens read it) and
     * `meta.json`. Copy it into the repo and convert it there (prototype/README.md):
     *
     *     adb pull /sdcard/Android/data/io.github.louscmh.senrigan.debug/files/captures/<name> fixtures/<name>
     *     (cd prototype && .venv/bin/python proto.py import <name>)
     */
    fun saveCapture(service: SenriganService, session: OverlaySession) {
        if (session.screenshot.isRecycled) return
        // Copy now: closing the overlay recycles the screenshot while the PNG is being written.
        val pixels = session.screenshot.copy(Bitmap.Config.ARGB_8888, false)
        val raw = session.rawLens
        val ready = session.phase as? OverlaySession.Phase.Ready
        val name = "capture-" + CAPTURE_NAME.format(session.capturedAt.atZone(ZoneId.systemDefault()))
        val meta = buildJsonObject {
            put("app", service.packageName)
            put("app_version", BuildConfig.VERSION_NAME)
            put("captured_at", session.capturedAt.toString())
            put("source", session.source)
            put("foreground_package", session.foregroundPackage)
            put("engine", ready?.engine)
            put("engine_note", ready?.note)
            put("lens_pb", raw != null)
            putJsonObject("screen") {
                put("width", pixels.width)
                put("height", pixels.height)
                put("rotation", session.rotation * 90)
            }
            put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("android_sdk", Build.VERSION.SDK_INT)
        }
        service.scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(service.getExternalFilesDir("captures"), name)
                    check(dir.isDirectory || dir.mkdirs()) { "can't create $dir" }
                    File(dir, "screenshot.png").outputStream().use { pixels.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    raw?.let { File(dir, "lens.pb").writeBytes(it) }
                    File(dir, "meta.json").writeText(prettyJson.encodeToString(JsonObject.serializer(), meta) + "\n")
                    dir
                }.also { pixels.recycle() }
            }
            saved.onSuccess { dir ->
                session.fixtureSaved = true
                Log.i(TAG, "saved fixture: adb pull ${dir.path.replace("/storage/emulated/0", "/sdcard")} fixtures/$name")
                Toast.makeText(service, "Saved $name" + if (raw == null) " (no Lens reply)" else "", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Log.e(TAG, "save fixture", it)
                Toast.makeText(service, "Couldn't save: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val CAPTURE_NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    private val prettyJson = Json { prettyPrint = true }

    /** fixtures/<name>/ in the app's external files dir: screenshot.png + lens.json. */
    fun fixtureDir(context: Context, name: String) = File(context.getExternalFilesDir("fixtures"), name)

    private fun openFixture(service: SenriganService, name: String, tap: Offset?) {
        service.scope.launch {
            val dir = fixtureDir(service, name)
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val png = File(dir, "screenshot.png")
                    // A folder created by `adb push` belongs to the shell user and is unreadable here.
                    check(png.canRead()) { "can't read $png (missing, or its folder was created by adb push: create it with run-as first, see docs/DEVELOPING.md › Debug builds)" }
                    val bitmap = BitmapFactory.decodeFile(png.path) ?: error("$png is not a valid image")
                    // A black fixture (protected content) needs no lens.json: OCR is skipped, as live.
                    if (BlackCapture.isBlack(service, bitmap)) return@runCatching bitmap to null
                    val lens = Json.parseToJsonElement(File(dir, "lens.json").readText())
                    bitmap to LensNormalizer.normalize(LensLayout.fromLensJson(lens))
                }
            }
            loaded.onFailure { Log.e(TAG, "fixture $name", it) }
            val (bitmap, doc) = loaded.getOrNull() ?: return@launch
            // The receiver can outlive the binding (it's removed in onDestroy, which may come later than
            // onUnbind): adding the overlay window then fails with BadTokenException. Log and stop.
            if (!SenriganService.connected.value || SenriganService.instance !== service) {
                Log.w(TAG, "fixture $name: the service isn't bound; turn it on and send the broadcast again")
                bitmap.recycle()
                return@launch
            }
            val session = OverlaySession(bitmap, "fixture:$name")
            session.phase = doc?.let { OverlaySession.Phase.Ready(it, "fixture") } ?: OverlaySession.Phase.Black
            service.startSession(session)
            tap?.let { service.tapAt(session, it) }
        }
    }
}
