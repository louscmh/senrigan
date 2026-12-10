package io.github.louscmh.senrigan.data

import android.content.Context
import io.github.louscmh.senrigan.core.audio.HttpGet
import io.github.louscmh.senrigan.core.audio.UrlConnectionHttp
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * "Is there a newer Senrigan?": GitHub's releases, asked at most once a day when the app
 * opens (never in the background), without an account, only while [Settings.UpdateCheck] is on.
 * The answer is kept in [Settings.AppUpdate], so the home screen shows it from its first frame.
 * Offline or any API error: nothing happens, and the next start tries again. Opening the release
 * page is all the app does with it (no download, no install).
 */
object AppUpdateCheck {
    /** The newest 20 releases, pre-releases included (unlike /releases/latest, which skips them). */
    const val RELEASES_URL = "https://api.github.com/repos/louscmh/senrigan/releases?per_page=20"
    const val MAX_AGE_MS = 24 * 60 * 60 * 1000L

    /** A published release: its tag ("v1.0.1") and its page on GitHub. */
    data class Release(val tag: String, val url: String)

    /**
     * The highest releases on GitHub: [latest] of all of them (betas included), [final] of
     * those without a suffix. Both null: none published.
     */
    data class Latest(val latest: Release?, val final: Release?)

    /** The last answer and when it was asked. */
    data class Cached(val checkedAtMillis: Long, val found: Latest)

    /**
     * The release to offer for [installed] (its versionName), or null. A pre-release is offered
     * only to someone already on one: a beta user gets the next beta or the final release,
     * whichever is higher; someone on a final release only gets a higher final release.
     */
    fun available(cached: Cached?, installed: String): Release? {
        val found = cached?.found ?: return null
        val candidate = if (AppVersion.isPreRelease(installed)) found.latest else found.final
        return candidate?.takeIf { AppVersion.isNewer(it.tag, installed) }
    }

    fun isDue(cached: Cached?, now: Long): Boolean = cached == null || now - cached.checkedAtMillis !in 0 until MAX_AGE_MS

    /**
     * One release from GitHub's list → the release, or null for a draft, a tag that isn't a
     * version, or one without a page. Pre-releases (the betas) count.
     */
    fun parseRelease(o: JsonObject): Release? {
        fun text(key: String) = o[key]?.jsonPrimitive?.contentOrNull
        if (o["draft"]?.jsonPrimitive?.booleanOrNull == true) return null
        val tag = text("tag_name")?.takeIf { AppVersion.parse(it) != null } ?: return null
        val url = text("html_url")?.takeIf { it.startsWith("https://github.com/") } ?: return null
        return Release(tag, url)
    }

    /**
     * GitHub's reply to [RELEASES_URL] (a JSON array) → the highest versions in it by semantic
     * versioning (1.0.0-beta < 1.0.0-beta.2 < 1.0.0), not the newest by date. Whether a release
     * is a pre-release is read from its version (a suffix), like the installed one's. Throws when
     * the reply isn't a list, so it counts as an error, not as "no release".
     */
    fun parseReleases(json: String): Latest {
        val releases = Json.parseToJsonElement(json).jsonArray.mapNotNull { (it as? JsonObject)?.let(::parseRelease) }
        val byVersion = Comparator<Release> { a, b -> AppVersion.compare(a.tag, b.tag)!! } // parseRelease kept only versions
        return Latest(releases.maxWithOrNull(byVersion), releases.filterNot { AppVersion.isPreRelease(it.tag) }.maxWithOrNull(byVersion))
    }

    /** One request: the highest releases (both null when none is published), or a failure. */
    fun fetch(http: HttpGet): Result<Latest> = runCatching {
        val reply = http.get(RELEASES_URL)
        when (reply.status) {
            200 -> parseReleases(reply.body.decodeToString())
            404 -> Latest(null, null) // the repository isn't there (yet)
            else -> error("GitHub replied ${reply.status}")
        }
    }

    fun encode(c: Cached): String = buildJsonObject {
        put("checkedAt", c.checkedAtMillis)
        c.found.latest?.let { put("tag", it.tag); put("url", it.url) }
        c.found.final?.let { put("finalTag", it.tag); put("finalUrl", it.url) }
    }.toString()

    fun decode(json: String): Cached? = runCatching {
        if (json.isEmpty()) return null
        val o = Json.parseToJsonElement(json) as JsonObject
        fun release(tagKey: String, urlKey: String): Release? {
            val tag = o[tagKey]?.jsonPrimitive?.contentOrNull ?: return null
            val url = o[urlKey]?.jsonPrimitive?.contentOrNull ?: return null
            return Release(tag, url)
        }
        Cached(o.getValue("checkedAt").jsonPrimitive.longOrNull!!, Latest(release("tag", "url"), release("finalTag", "finalUrl")))
    }.getOrNull()

    fun cached(context: Context): Cached? = decode(SettingsStore.get(context)[Settings.AppUpdate])

    /** Asks GitHub if the check is on and the last answer is a day old; quietly does nothing otherwise. */
    suspend fun checkIfDue(
        context: Context,
        now: Long = System.currentTimeMillis(),
        http: HttpGet = UrlConnectionHttp(connectTimeoutMs = 5_000, readTimeoutMs = 8_000, maxBytes = 1024 * 1024, accept = "application/vnd.github+json"),
    ) {
        val store = SettingsStore.get(context)
        if (!store[Settings.UpdateCheck] || !isDue(cached(context), now)) return
        val found = withContext(Dispatchers.IO) { fetch(http) }.getOrElse { return }
        store[Settings.AppUpdate] = encode(Cached(now, found))
    }
}
