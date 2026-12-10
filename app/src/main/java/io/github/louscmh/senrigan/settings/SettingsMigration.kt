package io.github.louscmh.senrigan.settings

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/**
 * Brings older settings into the store, once per version (Settings.StoreVersion).
 *
 * v1 (phase 5): before it, settings lived in separate files: "panel" (panel positions), "bubble"
 * (bubble side and height) and "mining" (deck, note type mappings, setup). Their values move here
 * and the old files are deleted. An install that had any of them, or a dictionary database, is
 * an existing user: onboarding counts as done for them. The debug file ("debug": OCR engine,
 * simulate import) stays as it is.
 */
internal object SettingsMigration {
    const val VERSION = 1

    fun run(context: Context, store: SettingsStore) {
        if (store[Settings.StoreVersion] >= VERSION) return
        val old = listOf("panel", "bubble", "mining").associateWith { context.getSharedPreferences(it, Context.MODE_PRIVATE) }
        val existingUser = old.values.any { it.all.isNotEmpty() } || File(context.filesDir, "dictionaries.db").exists()
        val panel = old.getValue("panel")
        val bubble = old.getValue("bubble")
        val mining = old.getValue("mining")
        copy(store, Settings.PanelLandscape, panel, "landscape")
        copy(store, Settings.PanelPortrait, panel, "portrait")
        if (bubble.contains("right")) store[Settings.BubbleOnRight] = bubble.getBoolean("right", true)
        if (bubble.contains("y")) store[Settings.BubbleY] = bubble.getFloat("y", 0.5f)
        mining.getString("deck", null)?.let { store[Settings.Deck] = it }
        mining.getString("active", null)?.let { store[Settings.ActiveNoteType] = it }
        if (mining.contains("setup")) store[Settings.AnkiSetupVersion] = mining.getInt("setup", 0)
        // The mappings list; before it existed, a single mapping ("mapping").
        val list = mining.getString("mappings", null)
        val single = mining.getString("mapping", null)
        when {
            list != null -> store[Settings.NoteMappings] = list
            single != null -> store[Settings.NoteMappings] = "[$single]"
        }
        if (existingUser) store[Settings.OnboardingDone] = true
        store[Settings.StoreVersion] = VERSION
        for (name in old.keys) context.deleteSharedPreferences(name)
    }

    /** An enum stored by name in an old file: copied when it's a known name. */
    private fun <E : Enum<E>> copy(store: SettingsStore, setting: EnumSetting<E>, from: SharedPreferences, key: String) {
        val name = from.getString(key, null) ?: return
        store.prefs.edit().putString(setting.key, name).commit()
        // An unknown name reads as the default; normalize it to that.
        if (store[setting].name != name) store.reset(setting)
    }
}
