package io.github.louscmh.senrigan.data

import android.content.Context
import io.github.louscmh.senrigan.core.audio.HttpGet
import io.github.louscmh.senrigan.core.audio.HttpReply
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppUpdateCheckTest {
    private lateinit var context: Context
    private val store get() = SettingsStore.get(context)
    private var asked = 0

    private fun release(tag: String, draft: Boolean = false, prerelease: Boolean = false) =
        """{"tag_name": "$tag", "name": "Senrigan $tag", "html_url": "https://github.com/louscmh/senrigan/releases/tag/$tag",
           "draft": $draft, "prerelease": $prerelease, "assets": []}"""

    private fun replying(status: Int, body: String = "") = HttpGet { url ->
        asked++
        check(url == AppUpdateCheck.RELEASES_URL) { url }
        HttpReply(status, "application/json", body.toByteArray())
    }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        store[Settings.AppUpdate] = ""
        store[Settings.UpdateCheck] = true
    }

    private fun list(vararg releases: String) = releases.joinToString(",", "[", "]")
    private fun highest(vararg releases: String) = AppUpdateCheck.parseReleases(list(*releases)).latest?.tag
    private fun highestFinal(vararg releases: String) = AppUpdateCheck.parseReleases(list(*releases)).final?.tag
    private fun url(tag: String) = "https://github.com/louscmh/senrigan/releases/tag/$tag"

    /** What [installed] is offered when GitHub has [tags] (a suffix = published as a pre-release). */
    private fun offered(installed: String, vararg tags: String): String? {
        val found = AppUpdateCheck.parseReleases(list(*tags.map { release(it, prerelease = '-' in it) }.toTypedArray()))
        return AppUpdateCheck.available(AppUpdateCheck.Cached(0, found), installed)?.tag
    }

    @Test
    fun `reads the tag and page`() {
        val v101 = AppUpdateCheck.Release("v1.0.1", url("v1.0.1"))
        assertEquals(AppUpdateCheck.Latest(v101, v101), AppUpdateCheck.parseReleases(list(release("v1.0.1"))))
        assertEquals(AppUpdateCheck.Latest(null, null), AppUpdateCheck.parseReleases("[]"))
    }

    @Test
    fun `skips drafts but counts pre-releases`() {
        assertEquals("v1.0.0-beta", highest(release("v1.0.0-beta", prerelease = true)))
        assertEquals("v1.0.0-beta", highest(release("v1.0.0-beta.2", draft = true), release("v1.0.0-beta", prerelease = true)))
        assertNull(highest(release("v1.0.0", draft = true)))
    }

    @Test
    fun `picks the highest version, not the first or newest in the list`() {
        val beta = release("v1.0.0-beta", prerelease = true)
        val beta2 = release("v1.0.0-beta.2", prerelease = true)
        val beta10 = release("v1.0.0-beta.10", prerelease = true)
        val final = release("v1.0.0")
        assertEquals("v1.0.0-beta.2", highest(beta, beta2))
        assertEquals("v1.0.0-beta.2", highest(beta2, beta))
        assertEquals("v1.0.0-beta.10", highest(beta2, beta10, beta))
        assertEquals("v1.0.0", highest(beta2, final, beta))
        assertEquals("v1.0.0", highest(final, beta10))
        assertEquals("v1.0.10", highest(release("v1.0.9"), release("v1.0.10"), release("v1.0.2")))
        // The highest final release is kept too, for people not on a beta.
        assertEquals("v1.0.0", highestFinal(final, release("v1.1.0-beta", prerelease = true)))
        assertNull(highestFinal(beta, beta2))
    }

    @Test
    fun `skips tags that aren't versions and releases without a GitHub page`() {
        assertEquals("v1.0.0-beta", highest(
            release("nightly"),
            """{"tag_name": "v9.0.0", "html_url": "https://example.com/x", "draft": false, "prerelease": false}""",
            """{"name": "no tag"}""",
            release("v1.0.0-beta", prerelease = true),
        ))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a reply that isn't a list is an error`() {
        AppUpdateCheck.parseReleases("""{"message": "Not Found"}""")
    }

    @Test
    fun `offers only a release newer than the installed version`() {
        assertEquals("v1.0.0", offered("1.0.0-beta", "v1.0.0"))
        assertEquals("v1.0.10", offered("1.0.9", "v1.0.10"))
        assertNull(offered("1.0.0-beta", "v1.0.0-beta"))
        assertNull(offered("1.0.1", "v1.0.0"))
        assertNull(offered("1.0.0"))
        assertNull(AppUpdateCheck.available(null, "1.0.0"))
    }

    @Test
    fun `a pre-release is offered only to someone on a pre-release`() {
        // On a final release: betas aren't offered, a newer final release still is.
        assertNull(offered("1.0.0", "v1.1.0-beta"))
        assertNull(offered("1.0.0", "v1.0.0", "v1.1.0-beta"))
        assertEquals("v1.0.1", offered("1.0.0", "v1.0.1", "v1.1.0-beta"))
        // On a beta: the next beta, and the final release, whichever is higher.
        assertEquals("v1.0.0-beta.3", offered("1.0.0-beta.2", "v1.0.0-beta.3"))
        assertEquals("v1.0.0", offered("1.0.0-beta.2", "v1.0.0"))
        assertEquals("v1.0.0", offered("1.0.0-beta.2", "v1.0.0-beta.3", "v1.0.0"))
        assertEquals("v1.1.0-beta", offered("1.0.0-beta.2", "v1.0.0", "v1.1.0-beta"))
    }

    @Test
    fun `asks at most once a day and keeps the answer`() = runBlocking {
        val http = replying(200, list(release("v1.0.1")))
        AppUpdateCheck.checkIfDue(context, now = 1_000, http = http)
        assertEquals(1, asked)
        assertEquals("v1.0.1", AppUpdateCheck.cached(context)?.found?.latest?.tag)
        assertEquals("v1.0.1", AppUpdateCheck.cached(context)?.found?.final?.tag)

        AppUpdateCheck.checkIfDue(context, now = 1_000 + AppUpdateCheck.MAX_AGE_MS - 1, http = http)
        assertEquals(1, asked)
        AppUpdateCheck.checkIfDue(context, now = 1_000 + AppUpdateCheck.MAX_AGE_MS, http = http)
        assertEquals(2, asked)
        assertEquals(1_000 + AppUpdateCheck.MAX_AGE_MS, AppUpdateCheck.cached(context)?.checkedAtMillis)
    }

    @Test
    fun `asks nothing while the setting is off`() = runBlocking {
        store[Settings.UpdateCheck] = false
        AppUpdateCheck.checkIfDue(context, now = 1_000, http = replying(200, list(release("v1.0.1"))))
        assertEquals(0, asked)
        assertNull(AppUpdateCheck.cached(context))
    }

    @Test
    fun `no release published yet is an answer, an error is not`() = runBlocking {
        AppUpdateCheck.checkIfDue(context, now = 1_000, http = replying(200, "[]"))
        assertEquals(AppUpdateCheck.Cached(1_000, AppUpdateCheck.Latest(null, null)), AppUpdateCheck.cached(context))
        store[Settings.AppUpdate] = ""
        AppUpdateCheck.checkIfDue(context, now = 1_000, http = replying(404, """{"message": "Not Found"}"""))
        assertEquals(AppUpdateCheck.Cached(1_000, AppUpdateCheck.Latest(null, null)), AppUpdateCheck.cached(context))

        store[Settings.AppUpdate] = ""
        AppUpdateCheck.checkIfDue(context, now = 1_000, http = replying(403, """{"message": "API rate limit exceeded"}"""))
        AppUpdateCheck.checkIfDue(context, now = 1_000, http = { asked++; throw IOException("offline") })
        AppUpdateCheck.checkIfDue(context, now = 1_000, http = replying(200, "not json"))
        assertNull(AppUpdateCheck.cached(context)) // nothing kept: the next start asks again
        assertEquals(5, asked)
    }

    @Test
    fun `a clock set back counts as due`() {
        assertEquals(true, AppUpdateCheck.isDue(AppUpdateCheck.Cached(5_000, AppUpdateCheck.Latest(null, null)), now = 1_000))
    }
}
