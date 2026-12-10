package io.github.louscmh.senrigan.service

import android.content.ComponentName
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `enabled_accessibility_services` names a service in the full or the short form, depending on
 * how it was turned on. Both must count (a HyperOS tablet showed "service off" with the
 * accessibility shortcut assigned).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ServiceEnabledTest {
    private val me = ComponentName("io.github.louscmh.senrigan", "io.github.louscmh.senrigan.service.SenriganService")

    @Test fun `full name`() =
        assertTrue(SenriganService.listsService("io.github.louscmh.senrigan/io.github.louscmh.senrigan.service.SenriganService", me))

    @Test fun `short name`() =
        assertTrue(SenriganService.listsService("io.github.louscmh.senrigan/.service.SenriganService", me))

    @Test fun `among other services, either form`() {
        assertTrue(SenriganService.listsService("com.example.a/.A:io.github.louscmh.senrigan/.service.SenriganService:com.example.b/com.example.b.B", me))
        assertTrue(SenriganService.listsService("com.example.a/.A:io.github.louscmh.senrigan/io.github.louscmh.senrigan.service.SenriganService", me))
    }

    @Test fun `the debug app's service is not ours`() {
        assertFalse(SenriganService.listsService("io.github.louscmh.senrigan.debug/io.github.louscmh.senrigan.service.SenriganService", me))
        // Short form expands with the entry's own package: io.github.louscmh.senrigan.debug.service.SenriganService.
        assertFalse(SenriganService.listsService("io.github.louscmh.senrigan.debug/.service.SenriganService", me))
    }

    @Test fun `empty, null and junk`() {
        assertFalse(SenriganService.listsService(null, me))
        assertFalse(SenriganService.listsService("", me))
        assertFalse(SenriganService.listsService("::nonsense:", me))
    }
}
