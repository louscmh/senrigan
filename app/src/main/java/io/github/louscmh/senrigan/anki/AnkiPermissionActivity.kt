package io.github.louscmh.senrigan.anki

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle

/**
 * Asks for AnkiDroid's database permission. Transparent: it only shows the system dialog. Used
 * from the overlay the first time the user mines (the service hides the overlay meanwhile, since
 * the accessibility overlay sits above the dialog) and from the home screen's "Connect AnkiDroid".
 * [onResult] gets the outcome once, also when the user leaves without answering.
 */
class AnkiPermissionActivity : Activity() {
    private var reported = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(AnkiDroid.PERMISSION) == PackageManager.PERMISSION_GRANTED) return finishWith(true)
        requestPermissions(arrayOf(AnkiDroid.PERMISSION), REQUEST)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        finishWith(grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!reported) report(checkSelfPermission(AnkiDroid.PERMISSION) == PackageManager.PERMISSION_GRANTED)
    }

    private fun finishWith(granted: Boolean) {
        report(granted)
        finish()
    }

    private fun report(granted: Boolean) {
        if (reported) return
        reported = true
        onResult?.invoke(granted)
        onResult = null
    }

    companion object {
        private const val REQUEST = 1

        /** Set by the caller before starting the activity; called once on the main thread. */
        @Volatile
        var onResult: ((Boolean) -> Unit)? = null

        fun start(context: Context, onResult: (Boolean) -> Unit) {
            this.onResult = onResult
            context.startActivity(
                Intent(context, AnkiPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            )
        }
    }
}
