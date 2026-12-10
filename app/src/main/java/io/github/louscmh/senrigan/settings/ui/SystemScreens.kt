package io.github.louscmh.senrigan.settings.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.core.content.ContextCompat

/** The system pages and dialogs that setup and Settings › System send the user to. */
object SystemScreens {
    /** Exempt from battery optimisation (shown as "Unrestricted" on Android 12+ and One UI). */
    fun isUnrestricted(context: Context) =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    /**
     * The system's "Let app always run in background?" dialog; it sets battery use to Unrestricted
     * in one tap. Falls back to the app's own system page (Battery is there) if a phone lacks it.
     */
    @SuppressLint("BatteryLife") // an accessibility service that must stay alive is the allowed case
    fun requestUnrestricted(context: Context) {
        val ask = Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        try {
            context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            appDetails(context)
        }
    }

    /** The app's system page (battery, notifications, and Samsung's "Allow restricted settings" in ⋮). */
    fun appDetails(context: Context) = context.startActivity(
        Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    fun accessibilitySettings(context: Context) =
        context.startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    /** AnkiDroid's store page (the Play Store app, else the web page). */
    fun getAnkiDroid(context: Context) {
        val pkg = io.github.louscmh.senrigan.anki.AnkiDroid.PACKAGE
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** A web page in the browser; nothing if there's no browser. */
    fun openUrl(context: Context, url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
        }
    }

    /** The phone has a working internet connection (Lens can be tried). */
    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** Notifications (import progress) are allowed; before Android 13 they need no permission. */
    fun notificationsAllowed(context: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}
