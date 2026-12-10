package io.github.louscmh.senrigan.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.louscmh.senrigan.R
import io.github.louscmh.senrigan.core.dict.DictionaryImporter
import io.github.louscmh.senrigan.core.dict.ZipDownload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CancellationException

/**
 * Imports Yomitan zips one after another, as a WorkManager job that runs as a foreground service
 * (a "data sync" notification with progress), so it survives the user leaving the app. The zips
 * are either files the user picked ([KEY_URIS]) or downloads from a dictionary's official source
 * ([KEY_URLS], with display names in [KEY_URL_NAMES]: the recommended list and updates). Each zip
 * goes to the cache first, copied or downloaded: the importer needs random access (ZipFile), and
 * it is deleted after the import.
 *
 * Each download is its own job (unique per address, tagged with it), so a queued one can be
 * cancelled without touching the others; in a WorkManager chain, cancelling one job cancels every
 * job after it. Jobs take turns through [turn], a process-wide lock: one import at a time, the
 * others wait for it ([PHASE_WAITING]). File picks stay one chained job ([WORK_NAME]).
 *
 * Progress for the screens goes out through [setProgressAsync] as [KEY_FILE], [KEY_FILES],
 * [KEY_NAME], [KEY_PHASE] ([PHASE_WAITING], [PHASE_DOWNLOAD] in KB, or [PHASE_IMPORT] in banks),
 * [KEY_DONE] and [KEY_TOTAL]; failures come back in the output as [KEY_FAILURES], with
 * [KEY_FINISHED_AT].
 */
class ImportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    // Each job has its own notification while it waits or runs; it goes when the job ends.
    private val notificationId = NOTIFICATION_ID + (id.hashCode() and 0x7fff)

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo("Preparing…", 0, 0)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val uris = inputData.getStringArray(KEY_URIS).orEmpty().map(Uri::parse)
        val urls = inputData.getStringArray(KEY_URLS).orEmpty().toList()
        val urlNames = inputData.getStringArray(KEY_URL_NAMES).orEmpty().toList()
        val sources = uris.map { uri -> Source.File(uri, displayName(uri)) } +
            urls.mapIndexed { i, url -> Source.Download(url, urlNames.getOrNull(i) ?: url.substringAfterLast('/')) }
        // Foreground right away, while the user is still in the app (a foreground service can't
        // be started from the background), even when the job has to wait for its turn.
        val first = sources.firstOrNull()?.name ?: "dictionary"
        setProgress(workDataOf(KEY_PHASE to PHASE_WAITING, KEY_NAME to first))
        setForeground(foregroundInfo("Waiting: ${first.removeSuffix(".zip")}", 0, 0))
        // Cancelling a waiting job cancels this suspension: it leaves the queue, the others stay.
        turn.withLock { importAll(sources) }
    }

    private suspend fun importAll(sources: List<Source>): Result {
        val dictionaries = Dictionaries.get(applicationContext)
        val importer = DictionaryImporter(dictionaries.store)
        val failures = mutableListOf<String>()
        val dir = File(applicationContext.cacheDir, "import").apply { mkdirs() }

        for ((i, source) in sources.withIndex()) {
            val name = source.name
            val copy = File(dir, "$i.zip")
            try {
                when (source) {
                    is Source.File -> {
                        report(i, sources.size, name, PHASE_IMPORT, 0, 0)
                        applicationContext.contentResolver.openInputStream(source.uri)!!.use { input ->
                            copy.outputStream().use { input.copyTo(it) }
                        }
                    }
                    is Source.Download -> {
                        var lastKb = -1L
                        ZipDownload().download(source.url, copy) { done, total ->
                            if (isStopped) throw CancellationException("download cancelled")
                            val kb = done / 1024
                            if (kb - lastKb >= 512 || done == total) {
                                lastKb = kb
                                report(i, sources.size, name, PHASE_DOWNLOAD, kb.toInt(), if (total > 0) (total / 1024).toInt() else 0)
                            }
                        }
                    }
                }
                var lastPercent = -1
                importer.import(copy) { done, total ->
                    // Stopping mid-import throws out of the importer's transaction, which rolls back.
                    if (isStopped) throw CancellationException("import cancelled")
                    val percent = if (total == 0) 100 else done * 100 / total
                    if (percent != lastPercent) {
                        lastPercent = percent
                        report(i, sources.size, name, PHASE_IMPORT, done, total)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += "$name: ${e.message ?: e::class.simpleName}"
            } finally {
                copy.delete()
                if (source is Source.File) runCatching {
                    applicationContext.contentResolver.releasePersistableUriPermission(source.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }
        report(sources.size, sources.size, "Compacting database…", PHASE_IMPORT, 0, 0)
        dictionaries.store.compact()
        dictionaries.refresh()
        return Result.success(workDataOf(KEY_FAILURES to failures.toTypedArray(), KEY_FINISHED_AT to System.currentTimeMillis()))
    }

    /** One zip to import. */
    private sealed interface Source {
        val name: String
        class File(val uri: Uri, override val name: String) : Source
        class Download(val url: String, override val name: String) : Source
    }

    private fun report(file: Int, files: Int, name: String, phase: String, done: Int, total: Int) {
        setProgressAsync(workDataOf(KEY_FILE to file, KEY_FILES to files, KEY_NAME to name, KEY_PHASE to phase, KEY_DONE to done, KEY_TOTAL to total))
        val verb = if (phase == PHASE_DOWNLOAD) "Downloading" else "Importing"
        val title = if (file < files) "$verb $name (${file + 1}/$files)" else name
        setForegroundAsync(foregroundInfo(title, done, total))
    }

    private fun foregroundInfo(title: String, done: Int, total: Int): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Dictionary import", NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(total, done, total == 0)
            .build()
        return ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private fun displayName(uri: Uri): String =
        applicationContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment ?: "dictionary"

    companion object {
        const val WORK_NAME = "dictionary-import"
        const val KEY_URIS = "uris"
        const val KEY_URLS = "urls"
        const val KEY_URL_NAMES = "url_names"
        const val KEY_PHASE = "phase"
        const val PHASE_DOWNLOAD = "download"
        const val PHASE_IMPORT = "import"
        const val KEY_FILE = "file"
        const val KEY_FILES = "files"
        const val KEY_NAME = "name"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_FAILURES = "failures"
        const val KEY_FINISHED_AT = "finished_at"
        const val PHASE_WAITING = "waiting"
        /** On every import job, file picks and downloads. */
        const val TAG = "dictionary-import"
        internal const val URL_TAG = "url:"
        private const val CHANNEL = "import"
        private const val NOTIFICATION_ID = 1

        /** One import at a time: the jobs wait here for their turn (all run in the app's process). */
        private val turn = Mutex()


        /**
         * Queue an import of [uris] (from the system file picker). Takes a persistable read grant
         * for each, so the job can still read them after the picking screen is gone.
         */
        fun start(context: Context, uris: List<Uri>) {
            for (uri in uris) {
                runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
            val request = OneTimeWorkRequestBuilder<ImportWorker>()
                .setInputData(workDataOf(KEY_URIS to uris.map(Uri::toString).toTypedArray()))
                .addTag(TAG)
                .build()
            // Behind an earlier file pick that hasn't finished, instead of replacing it.
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }

        /**
         * Queue a download and import of each (name, https address), one job each: the recommended
         * dictionaries and updates. A job waits for a network connection and for its turn. An
         * address already queued isn't queued again (KEEP).
         */
        fun download(context: Context, downloads: List<Pair<String, String>>) {
            val wm = WorkManager.getInstance(context)
            for ((name, url) in downloads) {
                val request = OneTimeWorkRequestBuilder<ImportWorker>()
                    .setInputData(workDataOf(KEY_URL_NAMES to arrayOf(name), KEY_URLS to arrayOf(url)))
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .addTag(TAG)
                    .addTag(URL_TAG + url)
                    .build()
                wm.enqueueUniqueWork(downloadName(url), ExistingWorkPolicy.KEEP, request)
            }
        }

        /** Drops the download of [url]: out of the queue, or stopped (and rolled back) if it's running. */
        fun cancelDownload(context: Context, url: String) {
            WorkManager.getInstance(context).cancelUniqueWork(downloadName(url))
        }

        /** Stops one job (a running import rolls back); the other queued jobs carry on. */
        fun cancel(context: Context, job: WorkInfo) {
            WorkManager.getInstance(context).cancelWorkById(job.id)
        }

        private fun downloadName(url: String) = "dictionary-download:$url"
    }
}

// Reading the import queue (for the screens and the overlay).

/** Every import job, queued, running or finished (WorkManager keeps finished ones a while). */
fun importJobs(context: Context): Flow<List<WorkInfo>> = WorkManager.getInstance(context).getWorkInfosByTagFlow(ImportWorker.TAG)

/** The unfinished job downloading [url], if any. */
fun List<WorkInfo>.downloading(url: String): WorkInfo? = firstOrNull { !it.state.isFinished && it.downloadUrl == url }

/** The job that holds the turn: downloading or importing right now. */
fun List<WorkInfo>.active(): WorkInfo? = firstOrNull { it.isActive }

/** Jobs still to come (waiting for a network or for their turn). */
fun List<WorkInfo>.waiting(): Int = count { it.isWaiting }

/** The most recently finished job (to show its failures). */
fun List<WorkInfo>.lastFinished(): WorkInfo? =
    filter { it.state == WorkInfo.State.SUCCEEDED }.maxByOrNull { it.outputData.getLong(ImportWorker.KEY_FINISHED_AT, 0) }

val WorkInfo.downloadUrl: String? get() = tags.firstOrNull { it.startsWith(ImportWorker.URL_TAG) }?.removePrefix(ImportWorker.URL_TAG)

/** Queued: waiting for a network, for an earlier file pick, or for its turn. */
val WorkInfo.isWaiting: Boolean get() = when (state) {
    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> true
    WorkInfo.State.RUNNING -> progress.getString(ImportWorker.KEY_PHASE).let { it == null || it == ImportWorker.PHASE_WAITING }
    else -> false
}
val WorkInfo.isActive: Boolean get() = state == WorkInfo.State.RUNNING && !isWaiting
