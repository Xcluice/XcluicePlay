package com.xcluice.play

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast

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
                    try {
                        confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(confirmIntent)
                    } catch (_: Exception) {
                        DownloadManagerEngine.markInstallFinished(appId)
                        onInstallEvent?.invoke(appId, false, "Open Xcluice Play to finish installing")
                    }
                } else {
                    DownloadManagerEngine.markInstallFinished(appId)
                    onInstallEvent?.invoke(appId, false, "Install prompt unavailable")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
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
