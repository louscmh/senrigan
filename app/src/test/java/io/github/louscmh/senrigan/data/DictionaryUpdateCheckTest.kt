package io.github.louscmh.senrigan.data

import android.content.Context
import io.github.louscmh.senrigan.core.audio.HttpGet
import io.github.louscmh.senrigan.core.audio.HttpReply
import io.github.louscmh.senrigan.core.dict.DictionaryCatalog
import io.github.louscmh.senrigan.core.dict.DictionaryIndex
import io.github.louscmh.senrigan.core.dict.DictionaryInfo
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DictionaryUpdateCheckTest {
    private lateinit var context: Context
    private val jmdict = DictionaryCatalog.entries.single { it.id == "jmdict" }
    private var asked = 0
    private val http = HttpGet { url ->
        asked++
        check(url == jmdict.indexUrl) { url }
        HttpReply(200, "application/json", """{"title": "JMdict [2026-12-08]", "revision": "JMdict.2026-12-08", "format": 3}""".toByteArray())
    }

    private fun jmdictInstalled(revision: String) = DictionaryInfo(
        7, DictionaryIndex("JMdict [x]", revision, 3, author = "yomitan-import"),
        priority = 0, enabled = true, termCount = 1, termMetaCount = 0, tagCount = 0, importedAtMillis = 0,
    )

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        SettingsStore.get(context)[Settings.DictionaryUpdates] = ""
    }

    @Test
    fun `checks at most once a day unless forced, and keeps the result`() = runBlocking {
        val installed = listOf(jmdictInstalled("JMdict.2026-11-26"))
        val first = DictionaryUpdateCheck.check(context, installed, force = false, now = 1_000, http = http)
        assertEquals(1, asked)
        assertEquals(listOf("JMdict.2026-12-08"), first.updates.map { it.revision })
        assertEquals(jmdict.downloadUrl, first.updates.single().downloadUrl) // from the catalog: the reply has none

        DictionaryUpdateCheck.check(context, installed, force = false, now = 1_000 + DictionaryUpdateCheck.MAX_AGE_MS - 1, http = http)
        assertEquals(1, asked)
        DictionaryUpdateCheck.check(context, installed, force = true, now = 2_000, http = http)
        assertEquals(2, asked)
        DictionaryUpdateCheck.check(context, installed, force = false, now = 2_000 + DictionaryUpdateCheck.MAX_AGE_MS, http = http)
        assertEquals(3, asked)

        val cached = DictionaryUpdateCheck.cached(context)!!
        assertEquals(2_000 + DictionaryUpdateCheck.MAX_AGE_MS, cached.checkedAtMillis)
        assertEquals(first.updates, cached.updates)
    }

    @Test
    fun `an update that has been imported is no longer pending`() = runBlocking {
        val result = DictionaryUpdateCheck.check(context, listOf(jmdictInstalled("JMdict.2026-11-26")), force = true, http = http)
        assertEquals(1, result.pending(listOf(jmdictInstalled("JMdict.2026-11-26"))).size)
        assertEquals(0, result.pending(listOf(jmdictInstalled("JMdict.2026-12-08"))).size)
        assertEquals(0, result.pending(emptyList()).size)
    }
}
