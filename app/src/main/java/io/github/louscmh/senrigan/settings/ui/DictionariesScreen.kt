package io.github.louscmh.senrigan.settings.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.work.WorkInfo
import io.github.louscmh.senrigan.core.dict.CatalogEntry
import io.github.louscmh.senrigan.core.dict.DictionaryCatalog
import io.github.louscmh.senrigan.core.dict.DictionaryInfo
import io.github.louscmh.senrigan.core.dict.DictionaryUpdate
import io.github.louscmh.senrigan.data.DictionaryUpdateCheck
import io.github.louscmh.senrigan.data.Dictionaries
import io.github.louscmh.senrigan.data.ImportWorker
import io.github.louscmh.senrigan.data.active
import io.github.louscmh.senrigan.data.downloading
import io.github.louscmh.senrigan.data.isWaiting
import io.github.louscmh.senrigan.data.lastFinished
import io.github.louscmh.senrigan.panel.PanelFonts
import io.github.louscmh.senrigan.panel.PanelIcon
import io.github.louscmh.senrigan.panel.PanelIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private val ROW_HEIGHT = 64.dp
private val ZIP_TYPES = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")

/**
 * Settings › Dictionaries (the "Dictionaries" mockup): updates on top when there are any, then
 * term dictionaries in priority order (drag the handle, or Move up / Move down in a row's menu),
 * each on or off; frequency dictionaries below; then the recommended dictionaries not installed
 * yet, with Download. Row menu: update (when available), update from a new file, details,
 * delete. Import progress, the space used and the update check at the bottom, then
 * "Add dictionaries…".
 *
 * Updates are checked when the screen opens, at most once a day (DictionaryUpdateCheck), or with
 * "Check for updates".
 */
@Composable
fun DictionariesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dictionaries = rememberDictionaries()
    val installed by (dictionaries?.installed ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()
    val data = remember { AppData.get(context) }
    val work by data.jobs.collectAsState()
    val running = work.active()
    val finished = work.lastFinished()
    // When an import finishes, the worker has refreshed its copy of the list; re-read it here too.
    LaunchedEffect(finished?.id, dictionaries) { dictionaries?.let { withContext(Dispatchers.IO) { it.refresh() } } }
    val sizeBytes = data.dictionarySize.collectAsState().value ?: 0L

    val start = rememberImport()
    val download = rememberDownload()
    var check by remember { mutableStateOf(DictionaryUpdateCheck.cached(context)) }
    var checking by remember { mutableStateOf(false) }
    fun checkUpdates(force: Boolean) {
        if (checking || installed.isEmpty()) return
        checking = true
        scope.launch {
            check = runCatching { DictionaryUpdateCheck.check(context, installed, force) }.getOrNull() ?: check
            checking = false
        }
    }
    // Once the list is loaded: check, unless the last check is less than a day old.
    val loaded = dictionaries != null && installed.isNotEmpty()
    LaunchedEffect(loaded) { if (loaded) checkUpdates(force = false) }
    val updates = check?.pending(installed).orEmpty()
    fun updateOf(d: DictionaryInfo) = updates.firstOrNull { it.dictionaryId == d.id }
    fun startUpdate(vararg u: DictionaryUpdate) = download(u.map { shortName(it.title) to it.downloadUrl })
    val recommended = DictionaryCatalog.notInstalled(installed)
    fun change(block: Dictionaries.() -> Unit) {
        val d = dictionaries ?: return
        scope.launch { withContext(Dispatchers.IO) { d.block() } }
    }

    val terms = installed.filter { it.termCount > 0 }
    val frequency = installed.filter { it.termCount == 0 }
    var deleting by remember { mutableStateOf<DictionaryInfo?>(null) }
    var details by remember { mutableStateOf<DictionaryInfo?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }

    SettingsPage("Dictionaries", onBack, icon = PanelIcons.Book, tint = Lantern.Jade) {
        if (installed.count { it.termCount > 0 } > 1) Text(
            "Drag to reorder. The first one with the word fills the card's definition.",
            Modifier.padding(horizontal = 4.dp), style = PanelFonts.ui(12, color = Lantern.Text3).copy(lineHeight = 18.sp),
        )
        if (dictionaries != null && installed.isEmpty() && work.none { !it.state.isFinished }) {
            Card {
                SettingRow(
                    "No dictionaries yet",
                    "Download the recommended ones below, or add Yomitan dictionary files (.zip).",
                )
            }
        }
        if (updates.isNotEmpty()) Section("Updates") {
            updates.forEachIndexed { i, u ->
                if (i > 0) RowDivider()
                val old = installed.firstOrNull { it.id == u.dictionaryId }
                SettingRow(
                    shortName(old?.title ?: u.title), "New: ${u.revision}",
                    trailing = {
                        QueueButton(work.downloading(u.downloadUrl), "Update", shortName(u.title),
                            onStart = { startUpdate(u) }, onCancel = { ImportWorker.cancelDownload(context, u.downloadUrl) })
                    },
                )
            }
            val notQueued = updates.filter { work.downloading(it.downloadUrl) == null }
            if (notQueued.size > 1) {
                RowDivider()
                SettingRow("Update all", null, onClick = { startUpdate(*notQueued.toTypedArray()) })
            }
        }
        if (terms.isNotEmpty()) Section("Terms") {
            ReorderableList(
                terms,
                onCommit = { ordered -> change { setOrder(ordered.map { it.id } + frequency.map { it.id }) } },
            ) { d, index, handle ->
                DictionaryRow(
                    d, handle,
                    update = updateOf(d),
                    onToggle = { on -> change { setEnabled(d.id, on) } },
                    menu = listOfNotNull(
                        "Move up".takeIf { index > 0 }?.let { it to { change { setOrder(terms.moved(index, index - 1).map { x -> x.id } + frequency.map { x -> x.id }) } } },
                        "Move down".takeIf { index < terms.lastIndex }?.let { it to { change { setOrder(terms.moved(index, index + 1).map { x -> x.id } + frequency.map { x -> x.id }) } } },
                        updateOf(d)?.takeIf { work.downloading(it.downloadUrl) == null }?.let { u -> "Update now" to { startUpdate(u) } },
                        "Update from file…" to { start(false) },
                        "Details" to { details = d },
                        "Delete" to { deleting = d },
                    ),
                )
            }
        }
        if (frequency.isNotEmpty()) Section("Frequency") {
            frequency.forEachIndexed { i, d ->
                if (i > 0) RowDivider()
                DictionaryRow(
                    d, handle = null,
                    update = updateOf(d),
                    onToggle = { on -> change { setEnabled(d.id, on) } },
                    menu = listOfNotNull(
                        updateOf(d)?.takeIf { work.downloading(it.downloadUrl) == null }?.let { u -> "Update now" to { startUpdate(u) } },
                        "Update from file…" to { start(false) }, "Details" to { details = d }, "Delete" to { deleting = d },
                    ),
                )
            }
        }
        if (recommended.isNotEmpty() && dictionaries != null) Section("Recommended") {
            RecommendedRows(recommended, work, onCancel = { ImportWorker.cancelDownload(context, it.downloadUrl) }) { entries ->
                download(entries.map { it.name to it.downloadUrl })
            }
        }
        // The card fades and grows in when a job starts, and shrinks away when the last one ends.
        val still = LocalReduceMotion.current
        AnimatedVisibility(
            running != null,
            enter = if (still) EnterTransition.None else fadeIn(tween(Motion.VALUE_MS)) + expandVertically(tween(Motion.VALUE_MS, easing = Motion.Emphasized)),
            exit = if (still) ExitTransition.None else fadeOut(tween(Motion.VALUE_MS)) + shrinkVertically(tween(Motion.VALUE_MS, easing = Motion.Emphasized)),
        ) {
            // While it shrinks away, `running` is already null: keep showing the last job.
            var last by remember { mutableStateOf(running) }
            if (running != null) last = running
            last?.let { job -> ImportProgressCard(job) { ImportWorker.cancel(context, job) } }
        }
        finished?.outputData?.getStringArray(ImportWorker.KEY_FAILURES)?.takeIf { it.isNotEmpty() }?.let { failures ->
            Card { SettingRow("Last import had problems", failures.joinToString("\n")) }
        }
        busy?.let { Card { SettingRow(it, null) } }
        Text(
            "%,.0f MB used on this phone".format(sizeBytes / 1_000_000.0),
            Modifier.fillMaxWidth().padding(top = 4.dp), style = PanelFonts.ui(12, color = Lantern.Text3),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        if (installed.isNotEmpty()) Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .clickable(enabled = !checking, role = Role.Button) { checkUpdates(force = true) }.padding(vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                when {
                    checking -> "Checking for updates…"
                    check == null -> "Check for updates"
                    else -> "Check for updates · last checked " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(check!!.checkedAtMillis))
                },
                style = PanelFonts.ui(13, color = Lantern.Vermilion),
            )
        }
        PrimaryButton("Add dictionaries from files…", enabled = dictionaries != null) { start(true) }
    }

    deleting?.let { d ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${shortName(d.title)}?") },
            text = { Text("You can add it again later.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    busy = "Deleting ${shortName(d.title)}…"
                    scope.launch {
                        withContext(Dispatchers.IO) { dictionaries?.delete(d.id) }
                        busy = null
                    }
                }) { Text("Delete", color = Lantern.Danger) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
            containerColor = Lantern.Banner,
        )
    }
    details?.let { d -> DetailsDialog(d) { details = null } }
}

/** A list whose rows can be dragged by their handle; [onCommit] gets the new order when a drag ends. */
@Composable
private fun <T : DictionaryInfo> ReorderableList(
    items: List<T>,
    onCommit: (List<T>) -> Unit,
    row: @Composable (item: T, index: Int, handle: Modifier) -> Unit,
) {
    var order by remember(items) { mutableStateOf(items) }
    var dragged by remember { mutableStateOf<Long?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val step = with(LocalDensity.current) { (ROW_HEIGHT + 1.dp).toPx() } // a row and its divider
    Column {
        order.forEachIndexed { i, item ->
            key(item.id) {
                if (i > 0) RowDivider()
                val isDragged = dragged == item.id
                Box(
                    Modifier.zIndex(if (isDragged) 1f else 0f)
                        .graphicsLayer { translationY = if (isDragged) offset else 0f }
                        .background(if (isDragged) Lantern.Banner else androidx.compose.ui.graphics.Color.Transparent),
                ) {
                    val handle = Modifier.pointerInput(item.id) {
                        detectVerticalDragGestures(
                            onDragStart = { dragged = item.id; offset = 0f },
                            onDragEnd = { dragged = null; offset = 0f; if (order != items) onCommit(order) },
                            onDragCancel = { dragged = null; offset = 0f; order = items },
                        ) { change, dy ->
                            change.consume()
                            offset += dy
                            val at = order.indexOfFirst { it.id == item.id }
                            // Past half a row: swap with the neighbour and carry the offset over.
                            if (offset > step / 2 && at < order.lastIndex) { order = order.moved(at, at + 1); offset -= step }
                            else if (offset < -step / 2 && at > 0) { order = order.moved(at, at - 1); offset += step }
                        }
                    }
                    row(item, i, handle)
                }
            }
        }
    }
}

private fun <T> List<T>.moved(from: Int, to: Int): List<T> = toMutableList().also { it.add(to, it.removeAt(from)) }

@Composable
private fun DictionaryRow(
    d: DictionaryInfo,
    handle: Modifier?,
    update: DictionaryUpdate?,
    onToggle: (Boolean) -> Unit,
    menu: List<Pair<String, () -> Unit>>,
    subtitle: String? = null,
) {
    Row(
        Modifier.fillMaxWidth().height(ROW_HEIGHT).padding(start = if (handle != null) 6.dp else 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (handle != null) {
            Box(
                handle.width(32.dp).height(ROW_HEIGHT).semantics { contentDescription = "Drag to reorder ${shortName(d.title)}" },
                contentAlignment = Alignment.Center,
            ) { PanelIcon(PanelIcons.Grip, Lantern.Handle, 18) }
        }
        Column(Modifier.weight(1f)) {
            Text(shortName(d.title), style = PanelFonts.ui(14, color = if (d.enabled) Lantern.Text else Lantern.Text3), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (update != null) Text(
                "Update available", style = PanelFonts.ui(12, color = Lantern.Gold), maxLines = 1,
            ) else Text(
                subtitle ?: listOfNotNull(
                    d.termCount.takeIf { it > 0 }?.let { "%,d terms".format(it) },
                    d.termMetaCount.takeIf { it > 0 && d.termCount == 0 }?.let { "%,d entries".format(it) },
                    d.index.revision.takeIf { it.isNotEmpty() }?.let { "rev $it" },
                ).joinToString(" · "),
                style = PanelFonts.ui(12, color = Lantern.Text3), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(
            checked = d.enabled, onCheckedChange = onToggle,
            modifier = Modifier.semantics { contentDescription = "${shortName(d.title)} on" },
            colors = SwitchDefaults.colors(
                checkedTrackColor = Lantern.Vermilion, checkedThumbColor = Lantern.OnButton, checkedBorderColor = Lantern.Vermilion,
                uncheckedTrackColor = Lantern.Control, uncheckedThumbColor = Lantern.Text3, uncheckedBorderColor = Lantern.Control,
            ),
        )
        var open by remember { mutableStateOf(false) }
        Box {
            Box(
                Modifier.size(40.dp, 44.dp).clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClickLabel = "${shortName(d.title)} options") { open = true },
                contentAlignment = Alignment.Center,
            ) { PanelIcon(PanelIcons.More, Lantern.Text3, 18) }
            DropdownMenu(open, onDismissRequest = { open = false }) {
                for ((label, action) in menu) DropdownMenuItem(
                    text = { Text(label, color = if (label == "Delete") Lantern.Danger else Lantern.Text) },
                    onClick = { open = false; action() },
                )
            }
        }
    }
}

/**
 * The recommended dictionaries not installed yet ([DictionaryCatalog]), each with Download, and
 * "Download all" for those not queued when there are several. [onDownload] queues the chosen
 * ones behind any import already running; a queued row shows "Waiting…" with Cancel ([onCancel]).
 */
@Composable
fun RecommendedRows(entries: List<CatalogEntry>, jobs: List<WorkInfo>, onCancel: (CatalogEntry) -> Unit, onDownload: (List<CatalogEntry>) -> Unit) {
    entries.forEachIndexed { i, e ->
        if (i > 0) RowDivider()
        SettingRow(
            e.name, e.description + "\n~${e.sizeMb} MB" + (e.licence?.let { " · $it" } ?: ""),
            trailing = { QueueButton(jobs.downloading(e.downloadUrl), "Download", e.name, onStart = { onDownload(listOf(e)) }, onCancel = { onCancel(e) }) },
        )
    }
    val notQueued = entries.filter { jobs.downloading(it.downloadUrl) == null }
    if (notQueued.size > 1) {
        RowDivider()
        SettingRow("Download all", "~${notQueued.sumOf { it.sizeMb }} MB", onClick = { onDownload(notQueued) })
    }
}

/**
 * [label] (Download, Update) for a dictionary that isn't queued; once queued, "Waiting…" with
 * Cancel; once its turn has come, what it's doing (the progress card below has the details).
 */
@Composable
private fun QueueButton(job: WorkInfo?, label: String, name: String, onStart: () -> Unit, onCancel: () -> Unit) {
    when {
        job == null -> PillButton(label, onClickLabel = "$label $name", onClick = onStart)
        job.isWaiting -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Waiting…", style = PanelFonts.ui(13, color = Lantern.Text3))
            PillButton("Cancel", onClickLabel = "Cancel $name", onClick = onCancel)
        }
        else -> FadeText(
            if (job.progress.getString(ImportWorker.KEY_PHASE) == ImportWorker.PHASE_DOWNLOAD) "Downloading…" else "Importing…",
            style = PanelFonts.ui(13, color = Lantern.Jade),
        )
    }
}

/** What the running import is doing, for the progress card and onboarding: (text, done, total). */
fun importStatus(info: WorkInfo): Triple<String, Int, Int> {
    val p = info.progress
    val file = p.getInt(ImportWorker.KEY_FILE, 0)
    val files = p.getInt(ImportWorker.KEY_FILES, 0)
    val name = p.getString(ImportWorker.KEY_NAME)?.removeSuffix(".zip") ?: return Triple("Preparing…", 0, 0)
    val done = p.getInt(ImportWorker.KEY_DONE, 0)
    val total = p.getInt(ImportWorker.KEY_TOTAL, 0)
    if (file >= files) return Triple(name, done, total)
    val of = if (files > 1) " (${file + 1}/$files)" else ""
    val text = if (p.getString(ImportWorker.KEY_PHASE) == ImportWorker.PHASE_DOWNLOAD) {
        "Downloading $name$of · " + (if (total > 0) "%.0f of %.0f MB".format(done / 1024.0, total / 1024.0) else "%.0f MB".format(done / 1024.0))
    } else {
        "Importing $name$of" + (if (total > 0) " · ${done * 100 / total}%" else "")
    }
    return Triple(text, done, total)
}

@Composable
private fun ImportProgressCard(info: WorkInfo, onCancel: () -> Unit) {
    val (text, done, total) = importStatus(info)
    Card {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FadeText(text, Modifier.weight(1f), style = PanelFonts.ui(14, color = Lantern.Text))
                PillButton("Cancel", onClickLabel = "Cancel this import", onClick = onCancel)
            }
            if (total > 0) {
                // Progress arrives in steps (a few a second): glide between them.
                val target = done.toFloat() / total
                val shown = if (LocalReduceMotion.current) target else animateFloatAsState(target, tween(400), label = "progress").value
                LinearProgressIndicator(progress = { shown }, Modifier.fillMaxWidth(), color = Lantern.Jade, trackColor = Lantern.Control)
            }
            else LinearProgressIndicator(Modifier.fillMaxWidth(), color = Lantern.Jade, trackColor = Lantern.Control)
        }
    }
}

@Composable
private fun DetailsDialog(d: DictionaryInfo, onDismiss: () -> Unit) {
    val i = d.index
    val lines = listOfNotNull(
        "Revision" to i.revision,
        d.termCount.takeIf { it > 0 }?.let { "Terms" to "%,d".format(it) },
        d.termMetaCount.takeIf { it > 0 }?.let { "Frequency entries" to "%,d".format(it) },
        i.author?.let { "Author" to it },
        i.url?.let { "Website" to it },
        i.description?.let { "Description" to it },
        i.attribution?.let { "Attribution" to it },
        "Imported" to DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(d.importedAtMillis)),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(d.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((k, v) in lines) Column {
                    Text(k, style = PanelFonts.ui(12, color = Lantern.Text3))
                    Text(v, style = PanelFonts.ui(13, color = Lantern.Text).copy(lineHeight = 19.sp))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        containerColor = Lantern.Banner,
    )
}

/**
 * Picks dictionary zips and starts the import (asking for the notification permission first, for
 * the progress notification; the import runs either way). The returned function opens the picker:
 * true = several files, false = one (updating a dictionary).
 */
@Composable
fun rememberImport(): (Boolean) -> Unit {
    val context = LocalContext.current
    val withNotifications = rememberNotificationsFirst()
    fun go(uris: List<Uri>) {
        if (uris.isEmpty()) return
        withNotifications { ImportWorker.start(context, uris) }
    }
    val many = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { go(it) }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> go(listOfNotNull(uri)) }
    return { multiple -> if (multiple) many.launch(ZIP_TYPES) else one.launch(ZIP_TYPES) }
}

/** Downloads and imports (name, https address) pairs: the recommended dictionaries and updates. */
@Composable
fun rememberDownload(): (List<Pair<String, String>>) -> Unit {
    val context = LocalContext.current
    val withNotifications = rememberNotificationsFirst()
    return { downloads -> if (downloads.isNotEmpty()) withNotifications { ImportWorker.download(context, downloads) } }
}

/**
 * Runs an action after asking for the notification permission (for the import's progress
 * notification), or right away if it's granted. The action runs either way.
 */
@Composable
private fun rememberNotificationsFirst(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        pending?.invoke()
        pending = null
    }
    return { action ->
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            pending = action
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
