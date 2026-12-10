package io.github.louscmh.senrigan.recognition

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdleClientTest {
    /** A clock that only moves when the test says so. */
    private class FakeClock {
        var now = 0L
        private val pending = mutableListOf<Pair<Long, () -> Unit>>()
        fun schedule(delay: Long, callback: () -> Unit): () -> Unit {
            val entry = (now + delay) to callback
            pending += entry
            return { pending.remove(entry) }
        }
        fun advance(millis: Long) {
            now += millis
            pending.filter { it.first <= now }.forEach { pending.remove(it); it.second() }
        }
    }

    private val clock = FakeClock()
    private var created = 0
    private val closed = mutableListOf<Int>()
    private val client = IdleClient(60_000, clock::schedule, create = { ++created }, close = { closed += it })

    @Test
    fun `created on first use, kept for a minute, then closed and created again`() = runBlocking {
        assertFalse(client.isOpen)
        assertEquals(1, client.use { it })
        clock.advance(59_999)
        assertTrue(client.isOpen)
        clock.advance(1)
        assertFalse(client.isOpen)
        assertEquals(listOf(1), closed)
        assertEquals(2, client.use { it })
    }

    @Test
    fun `another use within the minute keeps the same client and restarts the countdown`() = runBlocking {
        client.use { }
        clock.advance(50_000)
        assertEquals(1, client.use { it })
        clock.advance(50_000)
        assertTrue(client.isOpen)
        clock.advance(10_000)
        assertEquals(listOf(1), closed)
        assertEquals(1, created)
    }

    @Test
    fun `not closed while in use, however long it takes`() = runBlocking {
        val finish = CompletableDeferred<Unit>()
        val job = async { client.use { finish.await() } }
        yield()
        clock.advance(600_000)
        assertTrue(client.isOpen)
        finish.complete(Unit)
        job.await()
        clock.advance(60_000)
        assertEquals(listOf(1), closed)
    }

    @Test
    fun `close closes at once, and never creates a client`() = runBlocking {
        client.close()
        assertEquals(0, created)
        client.use { }
        client.close()
        assertEquals(listOf(1), closed)
        clock.advance(120_000)
        assertEquals(listOf(1), closed)
    }
}
