package io.github.louscmh.senrigan.recognition

import android.content.Context
import androidx.core.content.edit
import io.github.louscmh.senrigan.BuildConfig

/**
 * Which OCR engine a capture uses. [AUTO] is the only choice in release builds: Lens first, ML
 * Kit on failure, timeout or when offline. Debug builds can force one engine from the home
 * screen, e.g. to test the ML Kit path without turning off Wi-Fi.
 */
enum class OcrEngine(val label: String) {
    AUTO("Auto"),
    LENS("Lens only"),
    MLKIT("ML Kit only"),

    /** ML Kit, reported as if Lens had been skipped for being offline (shows the offline chip). */
    OFFLINE("Simulate offline"),

    /** OCR throws: shows the "Couldn't read the screen" card with Retry. */
    FAIL("Simulate failure");

    companion object {
        private const val PREFS = "debug"
        private const val KEY = "ocr_engine"

        /**
         * The releaseCheck build (memory measurements) takes the engine from a global setting, so
         * the ML Kit path can be measured on an R8 build without going offline (wireless adb needs
         * the network): `adb shell settings put global senrigan_check_ocr_engine MLKIT`, and
         * `settings delete global senrigan_check_ocr_engine` afterwards (memcheck.py --engine).
         */
        const val CHECK_SETTING = "senrigan_check_ocr_engine"

        /** The engine for the next capture. Always [AUTO] in release builds. */
        fun current(context: Context): OcrEngine {
            // Both conditions are compile-time constants, so R8 drops all of this in release builds.
            if (BuildConfig.BUILD_TYPE == "releaseCheck") {
                val name = runCatching { android.provider.Settings.Global.getString(context.contentResolver, CHECK_SETTING) }.getOrNull()
                return entries.firstOrNull { it.name == name } ?: AUTO
            }
            if (!BuildConfig.DEBUG) return AUTO
            val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            return entries.firstOrNull { it.name == name } ?: AUTO
        }

        fun set(context: Context, engine: OcrEngine) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(KEY, engine.name) }
        }

        /** Debug: the panel shows a moving "importing" strip while the overlay is open. */
        fun simulateImport(context: Context): Boolean =
            BuildConfig.DEBUG && context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_IMPORT, false)

        fun setSimulateImport(context: Context, on: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY_IMPORT, on) }
        }

        private const val KEY_IMPORT = "simulate_import"
    }
}
