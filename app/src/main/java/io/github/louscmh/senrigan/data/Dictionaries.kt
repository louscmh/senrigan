package io.github.louscmh.senrigan.data

import android.content.Context
import io.github.louscmh.senrigan.core.dict.DictionaryInfo
import io.github.louscmh.senrigan.core.dict.SqlDictionaryStore
import io.github.louscmh.senrigan.core.lookup.TermLookup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * The app's one dictionary database (`files/dictionaries.db`), shared by the import job, the home
 * screen and the overlay. Android's SQLiteDatabase is thread-safe, and WAL mode lets lookups read
 * while an import writes.
 */
class Dictionaries private constructor(context: Context) {
    private val dbFile = File(context.filesDir, "dictionaries.db")
    private val driver = AndroidSqlDriver.open(dbFile)
    val store = SqlDictionaryStore(driver)
    val lookup = TermLookup(store)

    private val _installed = MutableStateFlow<List<DictionaryInfo>>(emptyList())

    /** Installed dictionaries in priority order; call [refresh] after changing them. */
    val installed: StateFlow<List<DictionaryInfo>> = _installed

    init {
        refresh()
    }

    /** Re-read the dictionary list and pick the frequency dictionary (blocking; call off the main thread). */
    fun refresh() {
        val list = store.dictionaries()
        // Same rule as `senrigan-cli lookup --freq auto`: the first frequency-only dictionary.
        lookup.frequencyDictionaryId = list.firstOrNull { it.enabled && it.termCount == 0 && it.termMetaCount > 0 }?.id
        _installed.value = list
    }

    /** Turns a dictionary on or off for lookups (blocking). */
    fun setEnabled(id: Long, enabled: Boolean) {
        store.setEnabled(id, enabled)
        refresh()
    }

    /** New priority order, first = highest (every installed id, once; blocking). */
    fun setOrder(ids: List<Long>) {
        store.setPriorityOrder(ids)
        refresh()
    }

    /** Deletes a dictionary and reclaims its space (blocking, can take a while). */
    fun delete(id: Long) {
        store.deleteDictionary(id)
        refresh()
        store.compact()
    }

    /** Size of the database on disk, in bytes (WAL file included). */
    fun sizeBytes(): Long = listOf("", "-wal").sumOf { File(dbFile.path + it).length() }

    companion object {
        @Volatile
        private var instance: Dictionaries? = null

        /** Opens the database on first use (disk I/O: call off the main thread). */
        fun get(context: Context): Dictionaries =
            instance ?: synchronized(this) {
                instance ?: Dictionaries(context.applicationContext).also { instance = it }
            }
    }
}
