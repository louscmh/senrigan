package io.github.louscmh.senrigan.service

import android.content.Context
import android.util.Log
import io.github.louscmh.senrigan.anki.AnkiDroid
import io.github.louscmh.senrigan.anki.AnkiPermissionActivity
import io.github.louscmh.senrigan.anki.Miner
import io.github.louscmh.senrigan.anki.ReviewActivity
import io.github.louscmh.senrigan.core.present.EntryView
import io.github.louscmh.senrigan.overlay.OverlaySession
import io.github.louscmh.senrigan.overlay.OverlayWindow
import io.github.louscmh.senrigan.panel.ReviewData
import io.github.louscmh.senrigan.panel.noMatchText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The overlay's mining actions (phase 4, milestone 2): the mined-state check, quick add with Undo,
 * and the review page (ReviewActivity). All AnkiDroid I/O runs off the main thread (in [Miner]); results land in
 * the session's Compose state, so the panel redraws.
 *
 * The first time, AnkiDroid's permission is asked for: the overlay is hidden (it sits above the
 * system dialog), the dialog shows over the game, then the overlay comes back and the action
 * continues if it was granted.
 */
class OverlayMining(
    private val context: Context,
    private val scope: CoroutineScope,
    private val overlay: () -> OverlayWindow,
    private val audio: OverlayAudio,
) {
    private val miner by lazy { Miner(context) }

    private fun live(session: OverlaySession) = overlay().session === session

    /** An entry was shown in the panel: look up whether it's mined (once per entry and capture). */
    fun checkMined(session: OverlaySession, entry: EntryView) {
        val key = OverlaySession.minedKey(entry.term, entry.reading)
        if (session.mined.containsKey(key) || !miner.anki.hasPermission) return
        session.mined[key] = UNKNOWN // checking; not shown as mined
        scope.launch {
            val existing = miner.existing(entry.term, entry.reading)
            session.mined[key] = existing?.let { it.deckName.orEmpty() } ?: NOT_MINED
        }
    }

    /** The deck an entry's note is in ("" = deck unknown), or null if not mined (or not checked yet). */
    fun minedDeck(session: OverlaySession, term: String, reading: String): String? =
        session.mined[OverlaySession.minedKey(term, reading)]?.takeIf { it != UNKNOWN && it != NOT_MINED }

    fun quickAdd(session: OverlaySession, entry: EntryView) = withAnki(session) {
        val draft = draft(session, entry) ?: return@withAnki
        send(session, draft, withAudio = true)
    }

    /**
     * Opens the review page for [entry]; null = "Mine anyway" (no match: the tapped text, no
     * definition). It's an activity (ReviewActivity): the overlay hides until it closes.
     */
    fun openReview(session: OverlaySession, entry: EntryView?) = withAnki(session) {
        val draft = draft(session, entry) ?: return@withAnki
        val mapping = try {
            miner.mapping()
        } catch (e: AnkiDroid.AnkiException) {
            session.snack = OverlaySession.Snack(e.message ?: "No mining note type")
            return@withAnki
        }
        if (!live(session) || session.screenshot.isRecycled) return@withAnki
        // The word audio as far as it's known (played already, or "none"): the page fetches the rest.
        val known = if (entry != null) audio.cached(session, draft.term, draft.reading) else io.github.louscmh.senrigan.core.audio.AudioResult.NotAvailable
        val data = ReviewData(
            draft.copy(audio = known as? io.github.louscmh.senrigan.core.audio.AudioResult.Clip),
            mapping.noteType, mapping.roles, io.github.louscmh.senrigan.anki.MiningSettings.deck(context),
            minedDeck = minedDeck(session, draft.term, draft.reading),
            audioKnown = known,
            audioSource = audio.sourceName(),
        )
        overlay().setHidden(true)
        ReviewActivity.start(context, ReviewActivity.Request(data, miner.pictures(draft, session.screenshot), session.rotation) { added, sent, left ->
            // Left with Home or recents: the game isn't in front any more, close the overlay.
            if (left && live(session)) overlay().dismiss() else overlay().setHidden(false)
            if (added != null && live(session)) {
                session.mined[OverlaySession.minedKey(sent.term, sent.reading)] = added.deck
                session.snack = OverlaySession.Snack("Added to ${added.deck}", added, sent.term, sent.reading)
            }
        })
    }

    fun undo(session: OverlaySession, added: Miner.Added, term: String, reading: String) {
        scope.launch {
            session.snack = null
            val ok = runCatching { miner.undo(added) }.getOrDefault(false)
            // Still mined if another note for it exists elsewhere.
            val existing = miner.existing(term, reading)
            session.mined[OverlaySession.minedKey(term, reading)] = existing?.let { it.deckName.orEmpty() } ?: NOT_MINED
            if (!ok) session.snack = OverlaySession.Snack("Couldn't undo: the note may already be gone")
        }
    }

    private fun draft(session: OverlaySession, entry: EntryView?): Miner.Draft? {
        val ready = session.phase as? OverlaySession.Phase.Ready ?: return null
        val tap = session.panel?.tap ?: return null
        if (session.screenshot.isRecycled) return null
        return miner.draft(entry, tap, ready.doc, session.screenshot, session.foregroundPackage, session.capturedAt, noMatchText(tap))
    }

    /**
     * Adds [draft]; on success the entry turns mined and the snackbar offers Undo. [withAudio]:
     * fetch the word audio first (cached if played already), waiting at most
     * OverlayAudio.QUICK_ADD_TIMEOUT_MS; without it the card goes in anyway and the snackbar says why.
     */
    private suspend fun send(session: OverlaySession, draft: Miner.Draft, withAudio: Boolean = false): Boolean {
        if (session.mining) return false
        session.mining = true
        try {
            // Cut the picture now, on the main thread, while the screenshot is surely alive.
            val picture = if (session.screenshot.isRecycled) null else miner.picture(draft, session.screenshot)
            var sent = draft
            var audioNote: String? = null
            if (withAudio && draft.entry != null) {
                val (clip, note) = audio.clipFor(session, draft.term, draft.reading)
                sent = draft.copy(audio = clip)
                audioNote = note
            }
            val added = miner.add(sent, picture)
            session.mined[OverlaySession.minedKey(draft.term, draft.reading)] = added.deck
            val text = listOfNotNull("Added to ${added.deck}", audioNote).joinToString(" · ")
            session.snack = OverlaySession.Snack(text, added, draft.term, draft.reading)
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Senrigan", "mining failed", e)
            session.snack = OverlaySession.Snack(e.message ?: "Couldn't add the card")
            return false
        } finally {
            session.mining = false
        }
    }

    /** Runs [action] once AnkiDroid is installed and the permission granted (asking for it if needed). */
    private fun withAnki(session: OverlaySession, action: suspend () -> Unit) {
        if (!miner.anki.isInstalled) {
            session.snack = OverlaySession.Snack("AnkiDroid isn't installed")
            return
        }
        if (miner.anki.hasPermission) {
            scope.launch { action() }
            return
        }
        overlay().setHidden(true)
        AnkiPermissionActivity.start(context) { granted ->
            overlay().setHidden(false)
            if (!live(session)) return@start
            if (granted) scope.launch { action() }
            else session.snack = OverlaySession.Snack("Senrigan needs access to AnkiDroid to add cards")
        }
    }

    private companion object {
        const val UNKNOWN = "\u0000?"
        const val NOT_MINED = "\u0000-"
    }
}
