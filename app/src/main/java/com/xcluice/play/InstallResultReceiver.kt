package com.xcluice.play

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import java.util.concurrent.ConcurrentHashMap

class InstallResultReceiver : BroadcastReceiver() {

    companion object {
        const val EXTRA_APP_ID = "extra_app_id"
        const val EXTRA_VERSION_TAG = "extra_version_tag"
        var onInstallEvent: ((appId: String, success: Boolean, message: String) -> Unit)? = null
    }

    override fun onReceive(context: Context, intent: Intent) {
        val appId = intent.getStringExtra(EXTRA_APP_ID) ?: ""
        val versionTag = intent.getStringExtra(EXTRA_VERSION_TAG)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    if (!PendingInstalls.appInForeground) {
                        // Android blocks starting the installer screen from the background (the download may have
                        // finished while the user was away). Keep it and open it the moment Xcluice Play is back.
                        PendingInstalls.deferConfirm(appId, confirmIntent)
                    } else {
                        try {
                            confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(confirmIntent)
                        } catch (_: Exception) {
                            PendingInstalls.finished(appId)
                            DownloadManagerEngine.markInstallFinished(appId)
                            onInstallEvent?.invoke(appId, false, "Open Xcluice Play to finish installing")
                        }
                    }
                } else {
                    PendingInstalls.finished(appId)
                    DownloadManagerEngine.markInstallFinished(appId)
                    onInstallEvent?.invoke(appId, false, "Install prompt unavailable")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                PendingInstalls.finished(appId)
                if (appId.isNotBlank() && !versionTag.isNullOrBlank()) {
                    ApkInstaller.recordInstalledReleaseTag(context, appId, versionTag)
                }
                // Auto-delete downloaded APK immediately after installation succeeds
                DownloadManagerEngine.deleteDownloadedApk(context, appId)
                DownloadManagerEngine.markInstallFinished(appId)
                onInstallEvent?.invoke(appId, true, "Installed successfully")
                Toast.makeText(context, "Installed & cleaned up APK", Toast.LENGTH_SHORT).show()
            }
            else -> {
                PendingInstalls.finished(appId)
                DownloadManagerEngine.markInstallFinished(appId)
                val err = if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                    "Install cancelled"
                } else {
                    message.ifBlank { "Install failed (code $status)" }
                }
                onInstallEvent?.invoke(appId, false, err)
                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

/**
 * Tracks installs that are waiting on the system installer so the "Opening Android package installer..."
 * state can never get stuck (for example when a download finishes while Xcluice Play is in the background).
 */
object PendingInstalls {
    @Volatile
    var appInForeground = false

    private const val STALE_MS = 120_000L
    private val confirmIntents = ConcurrentHashMap<String, Intent>()
    private val sessions = ConcurrentHashMap<String, Int>()
    private val startedAt = ConcurrentHashMap<String, Long>()

    fun onSessionCommitted(appId: String, sessionId: Int) {
        sessions[appId] = sessionId
        startedAt[appId] = System.currentTimeMillis()
        confirmIntents.remove(appId)
    }

    fun deferConfirm(appId: String, intent: Intent) {
        confirmIntents[appId] = intent
    }

    fun finished(appId: String) {
        confirmIntents.remove(appId)
        sessions.remove(appId)
        startedAt.remove(appId)
    }

    /** Call when Xcluice Play comes to the foreground. */
    fun resume(activity: Activity) {
        val justOpened = HashSet<String>()
        for (appId in confirmIntents.keys.toList()) {
            val intent = confirmIntents.remove(appId) ?: continue
            try {
                activity.startActivity(intent)
                justOpened.add(appId)
                startedAt[appId] = System.currentTimeMillis()
            } catch (_: Exception) {
                finished(appId)
                DownloadManagerEngine.markInstallFinished(appId)
            }
        }

        val installer = activity.packageManager.packageInstaller
        for ((appId, sessionId) in sessions.entries.toList()) {
            if (appId in justOpened) continue
            if (DownloadManagerEngine.getState(appId).phase != DownloadPhase.INSTALLING) {
                finished(appId)
                continue
            }
            val age = System.currentTimeMillis() - (startedAt[appId] ?: 0L)
            val info = try { installer.getSessionInfo(sessionId) } catch (_: Exception) { null }
            if (info == null || age > STALE_MS) {
                try { installer.abandonSession(sessionId) } catch (_: Exception) {}
                finished(appId)
                DownloadManagerEngine.markInstallFinished(appId)
                Toast.makeText(activity, "Install didn't finish. Tap Install to try again.", Toast.LENGTH_LONG).show()
            }
        }
    }
}
