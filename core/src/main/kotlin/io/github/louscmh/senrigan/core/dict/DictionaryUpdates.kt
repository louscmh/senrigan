package io.github.louscmh.senrigan.core.dict

import io.github.louscmh.senrigan.core.audio.HttpGet
import kotlinx.serialization.json.Json

/** A newer build of an installed dictionary: its latest index.json says so. */
data class DictionaryUpdate(val dictionaryId: Long, val title: String, val revision: String, val downloadUrl: String)

/**
 * Checks installed dictionaries for updates: fetches each one's latest index.json (its own
 * update address, or its catalog entry's) and compares the revision. A different revision is an
 * update, as revisions are free-form strings (dates, version numbers) that can't be ordered in
 * general. Small requests, made only when the user opens the Dictionaries screen or asks.
 */
class DictionaryUpdates(private val http: HttpGet) {

    /** Updates for [installed]; dictionaries that can't be checked (no address, network error) are left out. */
    fun check(installed: List<DictionaryInfo>): List<DictionaryUpdate> = installed.mapNotNull { d ->
        val url = DictionaryCatalog.indexUrlFor(d) ?: return@mapNotNull null
        val latest = runCatching { fetchIndex(url) }.getOrNull() ?: return@mapNotNull null
        update(d, latest)
    }

    fun fetchIndex(url: String): DictionaryIndex {
        val reply = http.get(url)
        if (reply.status != 200) throw java.io.IOException("$url: HTTP ${reply.status}")
        return DictionaryImporter.parseIndex(Json.parseToJsonElement(reply.body.decodeToString()))
    }

    companion object {
        /** The update [latest] offers for [d], or null when it's the same revision or has nowhere to download from. */
        fun update(d: DictionaryInfo, latest: DictionaryIndex): DictionaryUpdate? {
            if (latest.revision == d.index.revision) return null
            val download = latest.downloadUrl ?: d.index.downloadUrl ?: DictionaryCatalog.entryFor(d)?.downloadUrl ?: return null
            if (!download.startsWith("https://")) return null
            return DictionaryUpdate(d.id, latest.title, latest.revision, download)
        }
    }
}
