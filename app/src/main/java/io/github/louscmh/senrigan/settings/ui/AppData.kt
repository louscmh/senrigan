package io.github.louscmh.senrigan.settings.ui

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.work.WorkInfo
import io.github.louscmh.senrigan.anki.AnkiDroid
import io.github.louscmh.senrigan.anki.MiningSettings
import io.github.louscmh.senrigan.core.anki.NoteMapping
import io.github.louscmh.senrigan.data.Dictionaries
import io.github.louscmh.senrigan.data.MinedWord
import io.github.louscmh.senrigan.data.MiningLog
import io.github.louscmh.senrigan.data.importJobs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The settings screens' data, kept for the life of the process, so a screen opens with the last
 * known values instead of empty placeholders that fill in a moment later (design/theme.md ›
 * No pop-in). Loading starts when the app opens; MainActivity holds its first frame until [ready]
 * (or a short timeout). The values stay fresh by themselves: the mining log's change counter, the
 * dictionary list's flow and WorkManager's job flow; screens call [refresh] on resume.
 *
 * Small data only: the service runs in this process and counts against its memory budget (no app
 * icons or other bitmaps here).
 */
class AppData private constructor(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The dictionary database, once open. */
    val dictionaries: StateFlow<Dictionaries?> get() = _dictionaries
    private val _dictionaries = MutableStateFlow<Dictionaries?>(null)

    /** Size of the dictionary database on disk, re-read whenever the list changes. */
    val dictionarySize: StateFlow<Long?> get() = _dictionarySize
    private val _dictionarySize = MutableStateFlow<Long?>(null)

    /** The whole mining log, newest first (null until first read). */
    val mined: StateFlow<List<MinedWord>?> get() = _mined
    private val _mined = MutableStateFlow<List<MinedWord>?>(null)

    /**
     * Dictionary download and import jobs. Observed only while a screen collects them (and 5 s
     * after), but the last list is kept, so the next screen starts from it.
     */
    val jobs: StateFlow<List<WorkInfo>> = importJobs(app).stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** What the Anki screen shows once connected: the mining note type, the choices, the checked types. */
    data class Anki(
        val mapping: NoteMapping,
        val noteTypes: List<Pair<String, List<String>>>,
        val decks: List<String>,
        val checked: List<NoteMapping>,
    )

    /** Last read from AnkiDroid (null until read, or while not connected). */
    val anki: StateFlow<Anki?> get() = _anki
    private val _anki = MutableStateFlow<Anki?>(null)

    /** Home's first frame has its data: the dictionary list and the mining log. */
    val ready: Boolean get() = _dictionaries.value != null && _mined.value != null

    init {
        scope.launch {
            val d = runCatching { Dictionaries.get(app) }.getOrNull() ?: return@launch
            _dictionaries.value = d
            d.installed.collect { _dictionarySize.value = d.sizeBytes() }
        }
        // Every add or undo, from the service or the review page (same process).
        scope.launch { MiningLog.changes.collect { readMined() } }
        scope.launch { readAnki() }
    }

    /** Re-reads what can change without a signal: the day, for the counts (home, on resume). */
    fun refresh() {
        scope.launch { readMined() }
    }

    private fun readMined() {
        _mined.value = runCatching { MiningLog.get(app).recent() }.getOrDefault(_mined.value ?: emptyList())
    }

    /**
     * Reads AnkiDroid's note types and decks (blocking). Runs the same setup as mining
     * ([MiningSettings.activeMapping]): it may create Senrigan's note type, which the list then includes.
     */
    fun readAnki(): Result<Anki?> = runCatching {
        val anki = AnkiDroid(app)
        if (!anki.isInstalled || !anki.hasPermission) return@runCatching null
        val mapping = MiningSettings.activeMapping(app, anki)
        Anki(mapping, anki.noteTypes(), anki.deckNames(), MiningSettings.configured(app))
    }.onSuccess { _anki.value = it }

    /** After the user changes the mapping or the checked types on the Anki screen. */
    fun setAnki(value: Anki?) { _anki.value = value }

    companion object {
        @Volatile
        private var instance: AppData? = null

        fun get(context: Context): AppData = instance ?: synchronized(this) {
            instance ?: AppData(context).also { instance = it }
        }

        /** Tests: Robolectric gives every test a fresh app, so forget the old one. */
        @VisibleForTesting
        fun closeForTests() = synchronized(this) { instance?.scope?.cancel(); instance = null }
    }
}
