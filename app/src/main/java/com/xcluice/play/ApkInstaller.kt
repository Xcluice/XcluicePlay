package com.xcluice.play

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.io.File
import java.io.FileInputStream

object ApkInstaller {

    private const val PREF_PKG_MAP = "xcluice_pkg_map"

    fun canInstallPackages(context: Context): Boolean {
        return context.packageManager.canRequestPackageInstalls()
    }

    fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun rememberPackageMapping(context: Context, appId: String, apkFile: File) {
        try {
            val archiveInfo = context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
            val pkgName = archiveInfo?.packageName
            if (!pkgName.isNullOrBlank()) {
                context.getSharedPreferences(PREF_PKG_MAP, Context.MODE_PRIVATE)
                    .edit()
                    .putString(appId, pkgName)
                    .apply()
            }
        } catch (_: Exception) {
        }
    }

    fun resolveInstalledPackage(context: Context, app: StoreApp): String? {
        val prefs = context.getSharedPreferences(PREF_PKG_MAP, Context.MODE_PRIVATE)
        val remembered = prefs.getString(app.id, null)
        val candidates = buildList {
            if (!remembered.isNullOrBlank()) add(remembered)
            addAll(app.candidatePackages)
        }
        for (pkg in candidates) {
            if (isPackageInstalled(context, pkg)) return pkg
        }
        return null
    }

    fun getInstalledVersionName(context: Context, packageName: String): String? {
        return try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(packageName, 0).versionName
        } catch (_: Exception) {
            null
        }
    }

    fun isUpdateAvailable(installedVersion: String?, latestTag: String?): Boolean {
        if (installedVersion.isNullOrBlank() || latestTag.isNullOrBlank()) return false
        val a = normalizeVersion(installedVersion)
        val b = normalizeVersion(latestTag)
        if (a.isEmpty() || b.isEmpty()) return false
        val maxLen = maxOf(a.size, b.size)
        for (i in 0 until maxLen) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (bv > av) return true
            if (bv < av) return false
        }
        return false
    }

    private fun normalizeVersion(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        return cleaned.split(".", "-", "_").mapNotNull { part ->
            part.takeWhile { it.isDigit() }.toIntOrNull()
        }
    }

    private fun isPackageInstalled(context: Context, pkg: String): Boolean {
        return try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(pkg, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun launchApp(context: Context, packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return true
    }

    fun uninstallApp(context: Context, packageName: String) {
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun installApkInApp(context: Context, appId: String, apkFile: File): Result<Unit> {
        return try {
            rememberPackageMapping(context, appId, apkFile)
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setSize(apkFile.length())
            }
            val sessionId = installer.createSession(params)
            val session = installer.openSession(sessionId)

            FileInputStream(apkFile).use { input ->
                session.openWrite("base.apk", 0, apkFile.length()).use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                    }
                    session.fsync(output)
                }
            }

            val callbackIntent = Intent(context, InstallResultReceiver::class.java).apply {
                putExtra(InstallResultReceiver.EXTRA_APP_ID, appId)
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags)
            session.commit(pendingIntent.intentSender)
            session.close()
            Result.success(Unit)
        } catch (e: Exception) {
            DownloadManagerEngine.markInstallFinished(appId)
            Result.failure(e)
        }
    }
}
