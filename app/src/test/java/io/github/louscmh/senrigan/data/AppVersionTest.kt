package io.github.louscmh.senrigan.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionTest {
    private fun assertOlder(a: String, b: String) {
        assertTrue("$a < $b", AppVersion.compare(a, b)!! < 0)
        assertTrue("$b > $a", AppVersion.compare(b, a)!! > 0)
    }

    @Test
    fun `numbers compare as numbers, not as text`() {
        assertOlder("1.0.0", "1.0.10")
        assertOlder("1.0.9", "1.0.10")
        assertOlder("1.9.0", "1.10.0")
        assertOlder("0.2.1", "1.0.0")
        assertEquals(0, AppVersion.compare("1.0.0", "1.0.0"))
    }

    @Test
    fun `a missing part counts as zero`() {
        assertEquals(0, AppVersion.compare("1.0", "1.0.0"))
        assertOlder("1.0", "1.0.1")
    }

    @Test
    fun `a beta comes before its release and after the release before it`() {
        assertOlder("1.0.0-beta", "1.0.0")
        assertOlder("0.2.1", "1.0.0-beta")
        assertOlder("1.0.0", "1.0.1-beta")
        assertOlder("1.0.0-beta", "1.0.10-beta")
    }

    @Test
    fun `beta suffixes compare part by part`() {
        assertOlder("1.0.0-beta", "1.0.0-beta.2")
        assertOlder("1.0.0-beta.2", "1.0.0-beta.10")
        assertOlder("1.0.0-alpha", "1.0.0-beta")
        assertOlder("1.0.0-beta.10", "1.0.0-rc.1")
        assertOlder("1.0.0-1", "1.0.0-beta") // a number before a word
        assertEquals(0, AppVersion.compare("1.0.0-beta.2", "1.0.0-beta.2"))
    }

    @Test
    fun `tags with a v and build info are read too`() {
        assertEquals(0, AppVersion.compare("v1.0.0-beta", "1.0.0-beta"))
        assertEquals(0, AppVersion.compare("V1.2.3", "1.2.3"))
        assertEquals(0, AppVersion.compare("1.2.3+build.7", "1.2.3"))
        assertTrue(AppVersion.isNewer("v1.0.1", "1.0.0-beta"))
        assertFalse(AppVersion.isNewer("v1.0.0-beta", "1.0.0-beta"))
        assertFalse(AppVersion.isNewer("v1.0.0-beta", "1.0.0"))
    }

    @Test
    fun `anything else is not a version and is never newer`() {
        for (bad in listOf("", "latest", "v", "1..0", "1.0.x", "1.0.0-", "1.0.0-beta..1", "1.2.3.4.5")) {
            assertNull(bad, AppVersion.parse(bad))
            assertFalse(bad, AppVersion.isNewer(bad, "1.0.0"))
        }
    }
}
