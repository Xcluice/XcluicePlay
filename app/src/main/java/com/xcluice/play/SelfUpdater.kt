package com.xcluice.play

import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

object SelfUpdater {

    private val SELF_APP = StoreApp(
        id = "xcluice_play_self",
        name = "Xcluice Play",
        developer = "Xcluice",
        repoOwner = "Xcluice",
        repoName = "XcluicePlay",
        candidatePackages = listOf("com.xcluice.play"),
        tab = "apps",
        category = "Store",
        summary = "Official Xcluice Play app store",
        tags = listOf("Store"),
        iconRes = R.drawable.ic_play_monochrome
    )

    fun checkForSelfUpdate(context: Context, githubToken: String?) {
        val currentVersion = ApkInstaller.getInstalledVersionName(context, context.packageName) ?: return
        StoreCatalog.fetchReleaseAsync(SELF_APP, githubToken, forceRefresh = true) { info ->
            if (info.apkDownloadUrl.isNullOrBlank()) return@fetchReleaseAsync
            if (!ApkInstaller.isUpdateAvailable(currentVersion, info.versionTag)) return@fetchReleaseAsync

            Handler(Looper.getMainLooper()).post {
                AlertDialog.Builder(context)
                    .setTitle("Update Xcluice Play (${info.versionTag})")
                    .setMessage("What's new:\n\n${info.whatsNew}")
                    .setCancelable(false)
                    .setPositiveButton("Update Now") { _, _ ->
                        if (!ApkInstaller.canInstallPackages(context)) {
                            Toast.makeText(context, "Allow Xcluice Play to install updates", Toast.LENGTH_LONG).show()
                            ApkInstaller.openInstallPermissionSettings(context)
                        } else {
                            Toast.makeText(context, "Downloading Xcluice Play ${info.versionTag}...", Toast.LENGTH_SHORT).show()
                            DownloadManagerEngine.startOrResume(
                                context = context,
                                appId = SELF_APP.id,
                                downloadUrl = info.apkDownloadUrl,
                                githubToken = githubToken
                            ) { apkFile ->
                                ApkInstaller.installApkInApp(context, SELF_APP.id, apkFile)
                            }
                        }
                    }
                    .setNegativeButton("Later", null)
                    .show()
            }
        }
    }
}
