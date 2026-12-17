package com.xcluice.play

import android.app.Activity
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

    fun checkForSelfUpdate(context: Context) {
        val currentVersion = ApkInstaller.getInstalledVersionName(context, context.packageName) ?: return
        StoreCatalog.fetchReleaseAsync(SELF_APP, forceRefresh = true, userInitiated = false) { info ->
            if (info.apkDownloadUrl.isNullOrBlank()) return@fetchReleaseAsync
            if (!ApkInstaller.isUpdateAvailable(context, SELF_APP.id, currentVersion, info.versionTag, info.apkDownloadUrl)) {
                return@fetchReleaseAsync
            }

            Handler(Looper.getMainLooper()).post {
                if (context is Activity && (context.isFinishing || context.isDestroyed)) return@post
                val msg = if (!info.deltaManifestUrl.isNullOrBlank()) {
                    "Smart Update ready (downloads only changed bytes)\n\nWhat's new:\n\n${info.whatsNew}"
                } else {
                    "What's new:\n\n${info.whatsNew}"
                }
                AlertDialog.Builder(context)
                    .setTitle("Update Xcluice Play (${info.versionTag})")
                    .setMessage(msg)
                    .setCancelable(false)
                    .setPositiveButton("Update Now") { _, _ ->
                        if (!ApkInstaller.canInstallPackages(context)) {
                            Toast.makeText(context, "Allow Xcluice Play to install updates", Toast.LENGTH_LONG).show()
                            ApkInstaller.openInstallPermissionSettings(context)
                        } else {
                            Toast.makeText(context, "Starting Smart Update ${info.versionTag}...", Toast.LENGTH_SHORT).show()
                            DownloadManagerEngine.startOrResume(
                                context = context,
                                appId = SELF_APP.id,
                                downloadUrl = info.apkDownloadUrl,
                                installedPackageName = context.packageName,
                                deltaManifestUrl = info.deltaManifestUrl,
                                releaseAssets = info.releaseAssets
                            ) { apkFile ->
                                ApkInstaller.installApkInApp(context, SELF_APP.id, apkFile, info.versionTag)
                            }
                        }
                    }
                    .setNegativeButton("Later", null)
                    .show()
            }
        }
    }
}
