package io.github.louscmh.senrigan.settings

import io.github.louscmh.senrigan.anki.Miner
import io.github.louscmh.senrigan.panel.LandscapePosition
import io.github.louscmh.senrigan.panel.PortraitPosition

/**
 * Every setting, in one place (phase 5, milestone 1): key, type, default and range. Read and
 * written through [SettingsStore]; the settings screens (milestone 2 on) are built from these.
 * Grouped as in the settings mockups. "From milestone N": declared now, read once that
 * milestone builds the feature; until then the default is what the app does.
 *
 * Keys are stable: renaming one loses users' values (add a migration step instead).
 */
object Settings {
    // ---- Trigger ----
    val BubbleSizeDp = IntSetting("bubble.size_dp", 48, 36..72)
    val BubbleOpacity = FloatSetting("bubble.opacity", 0.7f, 0.3f..1f)
    /** Where the bubble sits: the right or left edge, and how far down (0 = top, 1 = bottom). Set by dragging it. */
    val BubbleOnRight = BoolSetting("bubble.right", true)
    val BubbleY = FloatSetting("bubble.y", 0.5f, 0f..1f)
    /** What a tap and a long press on the bubble do (Settings › Trigger › Bubble). */
    val BubbleTap = enumSetting("bubble.tap", BubbleAction.CAPTURE)
    val BubbleLongPress = enumSetting("bubble.long_press", BubbleAction.NOTHING)
    /** Show the bubble in every app, or only in [BubbleApps] (packages). */
    val BubbleShownIn = enumSetting("bubble.apps_mode", BubbleAppsMode.ALL)
    val BubbleApps = StringSetSetting("bubble.apps", emptySet())
    /** Off by default; on, the service also receives key events (docs/DEVELOPING.md › Performance budgets). */
    val VolumeKey = enumSetting("trigger.volume_key", VolumeKeyTrigger.OFF)

    // ---- Overlay ----
    /** How much the frozen screen is dimmed outside the tappable lines (design/panel.md › Overlay). */
    val SpotlightDim = FloatSetting("overlay.spotlight_dim", 0.25f, 0f..0.5f)
    /** From milestone 4. */
    val EdgeSwipes = BoolSetting("overlay.edge_swipes", false)
    /** How long Lens may take before offline OCR takes over. */
    val LensTimeoutMs = IntSetting("ocr.lens_timeout_ms", 4_000, 2_000..10_000)
    val PanelLandscape = enumSetting("panel.landscape", LandscapePosition.AUTO)
    val PanelPortrait = enumSetting("panel.portrait", PortraitPosition.AUTO)
    /** From milestone 2: the side panel's width in landscape. */
    val PanelWidthDp = IntSetting("panel.width_dp", 330, 280..420)
    /** From milestone 2: the panel's text size, as a factor. */
    val PanelTextScale = FloatSetting("panel.text_scale", 1f, 0.85f..1.3f)

    // ---- Anki ----
    val Deck = StringSetting("anki.deck", Miner.TEST_DECK)
    val DefaultPicture = enumSetting("anki.default_picture", Miner.Picture.FULL)
    /** From milestone 2; NOTE_TYPES (every configured note type, collection-wide) is today's behaviour. */
    val DuplicateCheck = enumSetting("anki.duplicate_scope", DuplicateScope.NOTE_TYPES)

    // ---- Audio ----
    /** From milestone 2. */
    val AutoplayAudio = BoolSetting("audio.autoplay", false)

    // ---- System ----
    /** Ask GitHub for a newer release, at most once a day when the app opens (AppUpdateCheck). */
    val UpdateCheck = BoolSetting("app.update_check", true)

    // ---- App state (no settings UI; kept here so everything persisted is in one store) ----
    /** The configured note types' field mappings, as JSON (MiningSettings reads and writes it). */
    val NoteMappings = StringSetting("anki.mappings", "[]")
    /** The note type new cards go to ("" = not set up yet). */
    val ActiveNoteType = StringSetting("anki.active_note_type", "")
    /** Which first-use Anki setup steps have run (MiningSettings). */
    val AnkiSetupVersion = IntSetting("anki.setup_version", 0, 0..Int.MAX_VALUE)
    /** The last dictionary update check, as JSON (DictionaryUpdateCheck reads and writes it; "" = never). */
    val DictionaryUpdates = StringSetting("dict.updates", "")
    /** The last app update check, as JSON (AppUpdateCheck reads and writes it; "" = never). */
    val AppUpdate = StringSetting("app.update", "")
    /** From milestone 5: false until onboarding is finished; existing installs are migrated to true. */
    val OnboardingDone = BoolSetting("app.onboarding_done", false)
    /** The store's own version, for [SettingsMigration]. */
    internal val StoreVersion = IntSetting("meta.version", 0, 0..Int.MAX_VALUE)
}

enum class BubbleAppsMode { ALL, SELECTED }

enum class VolumeKeyTrigger(val up: Boolean, val long: Boolean) {
    OFF(false, false), UP_DOUBLE(true, false), UP_LONG(true, true), DOWN_DOUBLE(false, false), DOWN_LONG(false, true)
}

/** What a gesture on the bubble does. */
enum class BubbleAction(val label: String) {
    CAPTURE("Look up text on screen"),
    HIDE_UNTIL_APP_SWITCH("Hide until I switch apps"),
    OPEN_SETTINGS("Open Senrigan settings"),
    NOTHING("Nothing"),
}

/** Where "already mined" looks (design/mining-note.md › Duplicate check). */
enum class DuplicateScope { DECK, NOTE_TYPES, COLLECTION }
