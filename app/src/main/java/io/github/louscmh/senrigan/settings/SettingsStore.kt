package io.github.louscmh.senrigan.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The one place settings are read from and written to: one SharedPreferences file ("settings"),
 * typed by [Setting]. Reads are synchronous and cheap (SharedPreferences keeps the file in
 * memory), so the service reads what it needs when it needs it (at capture, at tap) and changes
 * apply on the next use without a restart. Screens observe values with [flow] / [rememberSetting].
 *
 *     val store = SettingsStore.get(context)
 *     val dim = store[Settings.SpotlightDim]
 *     store[Settings.SpotlightDim] = 0.3f
 */
class SettingsStore internal constructor(internal val prefs: SharedPreferences) {
    operator fun <T : Any> get(setting: Setting<T>): T = setting.read(prefs)

    operator fun <T : Any> set(setting: Setting<T>, value: T) = prefs.edit { setting.write(this, value) }

    /** Back to the default (the value is removed, so a later default change applies). */
    fun reset(setting: Setting<*>) = prefs.edit { remove(setting.key) }

    /** The value now, then on every change. */
    fun <T : Any> flow(setting: Setting<T>): Flow<T> = callbackFlow {
        // SharedPreferences holds listeners weakly; this flow holds it while collected.
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == setting.key) trySend(get(setting)) // null: the file was cleared
        }
        // Listen first, then send the current value: a change in between isn't lost (repeats are
        // dropped by distinctUntilChanged).
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(get(setting))
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    companion object {
        const val FILE = "settings"

        @Volatile
        private var instance: SettingsStore? = null

        /** The app's store; the first call migrates older settings files (SettingsMigration). */
        fun get(context: Context): SettingsStore = instance ?: synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                val store = SettingsStore(app.getSharedPreferences(FILE, Context.MODE_PRIVATE))
                SettingsMigration.run(app, store)
                store.also { instance = it }
            }
        }
    }
}

/** A setting as Compose state: recomposes when it changes (here or anywhere else in the app). */
@Composable
fun <T : Any> rememberSetting(setting: Setting<T>): State<T> {
    val store = SettingsStore.get(LocalContext.current)
    val flow = remember(setting) { store.flow(setting) }
    return flow.collectAsState(store[setting])
}
