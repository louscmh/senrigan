package io.github.louscmh.senrigan.debug

import io.github.louscmh.senrigan.overlay.OverlaySession
import io.github.louscmh.senrigan.service.SenriganService

/** Release builds: no debug trigger and no "save fixture" (see src/debug for the real ones). */
object DebugHooks {
    fun install(service: SenriganService): () -> Unit = {}

    fun saveCapture(service: SenriganService, session: OverlaySession) = Unit
}
