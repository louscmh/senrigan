package io.github.louscmh.senrigan.recognition

import android.content.Context
import android.util.Log
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The ML Kit Japanese model is unbundled: Play Services downloads it separately. The manifest
 * meta-data asks for it at install time, but that's best effort, and the fallback is needed
 * exactly when the phone is offline. So the home screen calls [ensure] when the app opens, which
 * checks for the model and requests the download if it's missing.
 */
object OfflineOcrModel {
    sealed interface State {
        data object Checking : State
        data object Ready : State
        /** [percent] is null until Play Services reports a size. */
        data class Downloading(val percent: Int?) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Checking)
    val state: StateFlow<State> = _state

    /** Check once per process; retried on the next call only after a failure. */
    fun ensure(context: Context) {
        if (checking || _state.value == State.Ready) return
        checking = true
        _state.value = State.Checking
        val app = context.applicationContext
        val recognizer = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        val client = ModuleInstall.getClient(app)

        fun done(state: State) {
            _state.value = state
            checking = false
            recognizer.close()
        }

        val listener = object : InstallStatusListener {
            override fun onInstallStatusUpdated(update: ModuleInstallStatusUpdate) {
                when (update.installState) {
                    InstallState.STATE_COMPLETED -> done(State.Ready)
                    InstallState.STATE_FAILED, InstallState.STATE_CANCELED ->
                        done(State.Failed("download failed (code ${update.errorCode})"))
                    else -> {
                        val p = update.progressInfo
                        val percent = p?.takeIf { it.totalBytesToDownload > 0 }
                            ?.let { (it.bytesDownloaded * 100 / it.totalBytesToDownload).toInt() }
                        _state.value = State.Downloading(percent)
                        return
                    }
                }
                client.unregisterListener(this)
            }
        }

        client.areModulesAvailable(recognizer)
            .addOnSuccessListener { availability ->
                if (availability.areModulesAvailable()) return@addOnSuccessListener done(State.Ready)
                Log.i(TAG, "ML Kit Japanese model missing; requesting download")
                _state.value = State.Downloading(null)
                val request = ModuleInstallRequest.newBuilder().addApi(recognizer).setListener(listener).build()
                client.installModules(request)
                    .addOnSuccessListener { if (it.areModulesAlreadyInstalled()) { client.unregisterListener(listener); done(State.Ready) } }
                    .addOnFailureListener { done(State.Failed(it.message ?: "download request failed")) }
            }
            .addOnFailureListener { done(State.Failed(it.message ?: "Play Services unavailable")) }
    }

    @Volatile private var checking = false
    private const val TAG = "SenriganOcr"
}
