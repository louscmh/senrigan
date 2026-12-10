package io.github.louscmh.senrigan.data

import android.content.Context
import io.github.louscmh.senrigan.core.audio.HttpGet
import io.github.louscmh.senrigan.core.audio.UrlConnectionHttp
import io.github.louscmh.senrigan.core.dict.DictionaryInfo
import io.github.louscmh.senrigan.core.dict.DictionaryUpdate
import io.github.louscmh.senrigan.core.dict.DictionaryUpdates
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Update checks for the Dictionaries screen: at most once a day when the screen opens, or when
 * the user asks. Never in the background (zero work while idle). The result is kept in
 * [Settings.DictionaryUpdates], so the screen shows it again without asking the network.
 */
object DictionaryUpdateCheck {
    const val MAX_AGE_MS = 24 * 60 * 60 * 1000L

    class Result(val checkedAtMillis: Long, val updates: List<DictionaryUpdate>) {
        /** The updates still pending for [installed] (an update that has been imported is gone). */
        fun pending(installed: List<DictionaryInfo>): List<DictionaryUpdate> = updates.filter { u ->
            installed.any { it.id == u.dictionaryId && it.index.revision != u.revision }
        }
    }

    fun cached(context: Context): Result? = decode(SettingsStore.get(context)[Settings.DictionaryUpdates])

    /** Checks unless [force] is false and the last check is less than a day old. */
    suspend fun check(
        context: Context,
        installed: List<DictionaryInfo>,
        force: Boolean,
        now: Long = System.currentTimeMillis(),
        http: HttpGet = UrlConnectionHttp(connectTimeoutMs = 8_000, readTimeoutMs = 10_000, maxBytes = 1024 * 1024, accept = "application/json, */*"),
    ): Result {
        cached(context)?.takeIf { !force && now - it.checkedAtMillis in 0 until MAX_AGE_MS }?.let { return it }
        val updates = withContext(Dispatchers.IO) { DictionaryUpdates(http).check(installed) }
        val result = Result(now, updates)
        SettingsStore.get(context)[Settings.DictionaryUpdates] = encode(result)
        return result
    }

    private fun encode(r: Result): String = JSONObject()
        .put("checkedAt", r.checkedAtMillis)
        .put("updates", JSONArray(r.updates.map {
            JSONObject().put("id", it.dictionaryId).put("title", it.title).put("revision", it.revision).put("url", it.downloadUrl)
        }))
        .toString()

    private fun decode(json: String): Result? = runCatching {
        if (json.isEmpty()) return null
        val o = JSONObject(json)
        val a = o.getJSONArray("updates")
        Result(o.getLong("checkedAt"), (0 until a.length()).map { i ->
            val u = a.getJSONObject(i)
            DictionaryUpdate(u.getLong("id"), u.getString("title"), u.getString("revision"), u.getString("url"))
        })
    }.getOrNull()
}
