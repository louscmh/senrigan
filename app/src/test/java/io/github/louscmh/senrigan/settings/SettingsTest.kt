package io.github.louscmh.senrigan.settings

import android.content.Context
import io.github.louscmh.senrigan.anki.Miner
import io.github.louscmh.senrigan.anki.MiningSettings
import io.github.louscmh.senrigan.panel.LandscapePosition
import io.github.louscmh.senrigan.panel.PortraitPosition
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsTest {
    private lateinit var context: Context
    private lateinit var store: SettingsStore

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        store = SettingsStore(context.getSharedPreferences("settings-test-${System.nanoTime()}", Context.MODE_PRIVATE))
    }

    @Test
    fun `defaults when nothing is stored`() {
        assertEquals(0.25f, store[Settings.SpotlightDim])
        assertEquals(4_000, store[Settings.LensTimeoutMs])
        assertEquals(330, store[Settings.PanelWidthDp])
        assertEquals(LandscapePosition.AUTO, store[Settings.PanelLandscape])
        assertEquals(DuplicateScope.NOTE_TYPES, store[Settings.DuplicateCheck])
        assertEquals(Miner.Picture.FULL, store[Settings.DefaultPicture])
        assertEquals(Miner.TEST_DECK, store[Settings.Deck])
        assertEquals(VolumeKeyTrigger.OFF, store[Settings.VolumeKey])
        assertFalse(store[Settings.AutoplayAudio])
        assertFalse(store[Settings.EdgeSwipes])
        assertEquals(emptySet<String>(), store[Settings.BubbleApps])
    }

    @Test
    fun `values round-trip, numbers are clamped into range, reset restores the default`() {
        store[Settings.SpotlightDim] = 0.4f
        assertEquals(0.4f, store[Settings.SpotlightDim])
        store[Settings.SpotlightDim] = 0.9f
        assertEquals(0.5f, store[Settings.SpotlightDim])
        store[Settings.PanelWidthDp] = 100
        assertEquals(280, store[Settings.PanelWidthDp])
        store[Settings.DefaultPicture] = Miner.Picture.CROP
        assertEquals(Miner.Picture.CROP, store[Settings.DefaultPicture])
        store[Settings.BubbleApps] = setOf("com.example.game")
        assertEquals(setOf("com.example.game"), store[Settings.BubbleApps])
        store.reset(Settings.SpotlightDim)
        assertEquals(0.25f, store[Settings.SpotlightDim])
    }

    @Test
    fun `bad stored values read as the default`() {
        store.prefs.edit()
            .putString(Settings.SpotlightDim.key, "not a float")      // wrong type
            .putString(Settings.PanelLandscape.key, "SIDEWAYS")       // unknown enum name
            .putInt(Settings.LensTimeoutMs.key, 60_000)               // outside the range
            .commit()
        assertEquals(0.25f, store[Settings.SpotlightDim])
        assertEquals(LandscapePosition.AUTO, store[Settings.PanelLandscape])
        assertEquals(10_000, store[Settings.LensTimeoutMs])
    }

    @Test
    fun `every key is unique and every default is inside its range`() {
        val all = Settings::class.java.declaredFields.filter { Setting::class.java.isAssignableFrom(it.type) }
            .map { it.isAccessible = true; it.get(Settings) as Setting<*> }
        assertTrue(all.size > 20)
        assertEquals(all.size, all.map { it.key }.toSet().size)
        // Ranges are checked when each setting is created (init blocks); reading them all proves it.
        all.forEach { store[it] }
    }

    @Test
    fun `flow emits the value now and on every change`() = runBlocking {
        val seen = java.util.Collections.synchronizedList(mutableListOf<Float>())
        val first = kotlinx.coroutines.CompletableDeferred<Unit>()
        val job = launch(kotlinx.coroutines.Dispatchers.IO) {
            store.flow(Settings.SpotlightDim).collect { seen.add(it); first.complete(Unit) }
        }
        // The listener is registered before the first value is sent, so after it changes arrive.
        withTimeout(5_000) { first.await() }
        store[Settings.SpotlightDim] = 0.1f
        store[Settings.SpotlightDim] = 0.2f
        withTimeout(5_000) { while (seen.size < 3) delay(10) }
        job.cancel()
        assertEquals(listOf(0.25f, 0.1f, 0.2f), seen.toList())
        assertEquals(0.2f, store.flow(Settings.SpotlightDim).first())
    }

    @Test
    fun `migration moves the old files in and deletes them`() {
        context.getSharedPreferences("panel", Context.MODE_PRIVATE).edit()
            .putString("landscape", "LEFT").putString("portrait", "BOTTOM").commit()
        context.getSharedPreferences("bubble", Context.MODE_PRIVATE).edit()
            .putBoolean("right", false).putFloat("y", 0.3f).commit()
        // An older Senrigan's single mapping (before the list) plus a deck.
        val single = """{"noteType":"Sentence miner","fields":["Word","Sentence"],"roles":{"TERM":"Word","SENTENCE":"Sentence"}}"""
        context.getSharedPreferences("mining", Context.MODE_PRIVATE).edit()
            .putString("mapping", single).putString("deck", "日本語::Mining").putInt("setup", 1).commit()

        SettingsMigration.run(context, store)

        assertEquals(LandscapePosition.LEFT, store[Settings.PanelLandscape])
        assertEquals(PortraitPosition.BOTTOM, store[Settings.PanelPortrait])
        assertFalse(store[Settings.BubbleOnRight])
        assertEquals(0.3f, store[Settings.BubbleY])
        assertEquals("日本語::Mining", store[Settings.Deck])
        assertEquals(1, store[Settings.AnkiSetupVersion])
        assertEquals("[$single]", store[Settings.NoteMappings])
        assertTrue("an existing install skips onboarding", store[Settings.OnboardingDone])
        assertEquals(SettingsMigration.VERSION, store[Settings.StoreVersion])
        for (name in listOf("panel", "bubble", "mining")) {
            assertTrue(context.getSharedPreferences(name, Context.MODE_PRIVATE).all.isEmpty())
        }
        // Runs once: a second run changes nothing.
        store[Settings.Deck] = "other"
        SettingsMigration.run(context, store)
        assertEquals("other", store[Settings.Deck])
    }

    @Test
    fun `a fresh install gets defaults and onboarding`() {
        File(context.filesDir, "dictionaries.db").delete()
        SettingsMigration.run(context, store)
        assertFalse(store[Settings.OnboardingDone])
        assertEquals(LandscapePosition.AUTO, store[Settings.PanelLandscape])
        assertEquals(SettingsMigration.VERSION, store[Settings.StoreVersion])
    }

    @Test
    fun `mining settings read and write through the store`() {
        // MiningSettings uses the app's store (the singleton), so this checks it end to end.
        val app = SettingsStore.get(context)
        MiningSettings.setDeck(context, "Deck A")
        assertEquals("Deck A", app[Settings.Deck])
        assertEquals("Deck A", MiningSettings.deck(context))
        app[Settings.NoteMappings] = """[{"noteType":"T","fields":["Word"],"roles":{"TERM":"Word"}}]"""
        assertEquals(listOf("T"), MiningSettings.configured(context).map { it.noteType })
        app[Settings.NoteMappings] = "not json"
        assertEquals(emptyList<Any>(), MiningSettings.configured(context))
    }
}
