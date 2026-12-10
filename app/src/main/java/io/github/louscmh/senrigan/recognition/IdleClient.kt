package io.github.louscmh.senrigan.recognition

/**
 * A client that is expensive to keep (ML Kit's recognizer holds its model, about 42 MB) but slow
 * to create: made on first use, kept while it's being used again within [idleMillis], closed
 * after that long without use, and made again the next time.
 *
 * Not thread-safe: [use], [close] and the scheduled callback must all run on one thread (the
 * main thread in the service). [schedule] runs a callback after a delay and returns a function
 * that cancels it; passing it in keeps this class free of Android's Handler, so it can be tested
 * on the JVM with a fake clock.
 */
class IdleClient<T : Any>(
    private val idleMillis: Long,
    private val schedule: (delayMillis: Long, callback: () -> Unit) -> (() -> Unit),
    private val create: () -> T,
    private val close: (T) -> Unit,
) {
    private var client: T? = null
    private var users = 0
    private var cancelClose: (() -> Unit)? = null

    /** True while a client exists (in use or waiting out its idle time). */
    val isOpen: Boolean get() = client != null

    /** Runs [block] with the client. The idle countdown starts when the last user is done. */
    suspend fun <R> use(block: suspend (T) -> R): R {
        cancelClose?.invoke()
        cancelClose = null
        val c = client ?: create().also { client = it }
        users++
        try {
            return block(c)
        } finally {
            users--
            // `client === c`: not closed by close() while the block was running.
            if (users == 0 && client === c) cancelClose = schedule(idleMillis) { closeNow() }
        }
    }

    /** Closes the client now, if there is one (service shutdown). Never creates one. */
    fun close() = closeNow()

    private fun closeNow() {
        cancelClose?.invoke()
        cancelClose = null
        client?.let(close)
        client = null
    }
}
