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
import java.security.MessageDigest

object ApkInstaller {

    private const val PREF_PKG_MAP = "xcluice_pkg_map"
    private const val PREF_INSTALLED_TAGS = "xcluice_installed_tags"
    private val STRICT_SEMVER = Regex("^[vV]?\\d+(?:\\.\\d+){0,3}(?:[-+].*)?$")
    private val LEADING_SEMVER = Regex("^[vV]?(\\d+(?:\\.\\d+){0,3})")
    private val BUILD_TAG = Regex("(?:^|[-_])(?:build|b|r|rev)[-_]?(\\d+)$", RegexOption.IGNORE_CASE)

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
            @Suppress("DEPRECATION")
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

    fun recordInstalledReleaseTag(context: Context, appId: String, versionTag: String?) {
        if (versionTag.isNullOrBlank()) return
        context.getSharedPreferences(PREF_INSTALLED_TAGS, Context.MODE_PRIVATE)
            .edit()
            .putString(appId, versionTag.trim())
            .apply()
    }

    fun getRecordedReleaseTag(context: Context, appId: String): String? {
        return context.getSharedPreferences(PREF_INSTALLED_TAGS, Context.MODE_PRIVATE)
            .getString(appId, null)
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

    fun getInstalledVersionCode(context: Context, packageName: String): Long {
        return try {
            val info = context.packageManager.getPackageInfo(packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
        } catch (_: Exception) {
            -1L
        }
    }

    private fun resolveInstalledVersionCodeByAppId(context: Context, appId: String): Long {
        val pkg = if (appId == "xcluice_play_self") {
            context.packageName
        } else {
            StoreCatalog.allApps().firstOrNull { it.id == appId }
                ?.let { resolveInstalledPackage(context, it) }
        } ?: return -1L
        return getInstalledVersionCode(context, pkg)
    }

    fun isUpdateAvailable(
        context: Context,
        appId: String,
        installedVersion: String?,
        latestTag: String?,
        apkDownloadUrl: String?
    ): Boolean {
        if (installedVersion.isNullOrBlank() || latestTag.isNullOrBlank() || apkDownloadUrl.isNullOrBlank()) {
            return false
        }
        val tag = latestTag.trim()
        if (tag.equals("Offline", true) || tag.equals("Unavailable", true) || tag.equals("Pending", true) || tag.equals("Release", true)) {
            return false
        }

        val inst = installedVersion.trim()
        val normInst = inst.removePrefix("v").removePrefix("V")
        val normTag = tag.removePrefix("v").removePrefix("V")
        if (normInst.equals(normTag, ignoreCase = true)) {
            return false
        }

        // Handle build-number tags such as build-220, android-build-61, r12
        val tagBuild = BUILD_TAG.find(tag)?.groupValues?.getOrNull(1)?.toLongOrNull()
        val instBuild = BUILD_TAG.find(inst)?.groupValues?.getOrNull(1)?.toLongOrNull()
        if (tagBuild != null) {
            if (instBuild != null) return tagBuild > instBuild
            val installedCode = resolveInstalledVersionCodeByAppId(context, appId)
            if (installedCode > 0L) {
                return tagBuild > installedCode
            }
            val recordedTag = getRecordedReleaseTag(context, appId)
            if (!recordedTag.isNullOrBlank()) {
                return !recordedTag.equals(tag, ignoreCase = true)
            }
            return true
        }

        // Handle semver and single-number tags (e.g. v1.8, v1.27.0, v2)
        if (STRICT_SEMVER.matches(inst) && STRICT_SEMVER.matches(tag)) {
            val a = parseSemverTuple(inst)
            val b = parseSemverTuple(tag)
            if (a.isNotEmpty() && b.isNotEmpty()) {
                val maxLen = maxOf(a.size, b.size)
                for (i in 0 until maxLen) {
                    val av = a.getOrElse(i) { 0 }
                    val bv = b.getOrElse(i) { 0 }
                    if (bv > av) return true
                    if (bv < av) return false
                }
                return false
            }
        }

        val recordedTag = getRecordedReleaseTag(context, appId)
        if (!recordedTag.isNullOrBlank()) {
            return !recordedTag.equals(tag, ignoreCase = true)
        }

        return false
    }

    private fun parseSemverTuple(raw: String): List<Int> {
        val m = LEADING_SEMVER.find(raw.trim()) ?: return emptyList()
        return m.groupValues[1]
            .split(".")
            .mapNotNull { it.toIntOrNull() }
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

    fun getInstalledApkFile(context: Context, packageName: String): File? {
        return try {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            val path = info.publicSourceDir ?: info.sourceDir ?: return null
            val f = File(path)
            if (f.exists() && f.canRead() && f.length() > 0L) f else null
        } catch (_: Exception) {
            null
        }
    }

    fun verifyApkSignature(context: Context, apkFile: File): Boolean {
        if (!apkFile.exists() || apkFile.length() <= 0L) return false
        return try {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                val pkgInfo = pm.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.GET_SIGNING_CERTIFICATES
                ) ?: return false
                val signers = pkgInfo.signingInfo?.apkContentsSigners
                    ?: pkgInfo.signingInfo?.signingCertificateHistory
                !signers.isNullOrEmpty()
            } else {
                @Suppress("DEPRECATION")
                val pkgInfo = pm.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.GET_SIGNATURES
                ) ?: return false
                @Suppress("DEPRECATION")
                !pkgInfo.signatures.isNullOrEmpty()
            }
        } catch (_: Exception) {
            false
        }
    }

    fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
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

    fun installApkInApp(context: Context, appId: String, apkFile: File, versionTag: String? = null): Result<Unit> {
        return try {
            rememberPackageMapping(context, appId, apkFile)
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setSize(apkFile.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    // Lets Android finish updates in the background without a prompt when it allows it;
                    // otherwise it still asks, as before.
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
            }
            val sessionId = installer.createSession(params)
            val session = installer.openSession(sessionId)
            try {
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
                    if (!versionTag.isNullOrBlank()) {
                        putExtra(InstallResultReceiver.EXTRA_VERSION_TAG, versionTag)
                    }
                }
                val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
                val pendingIntent = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags)
                session.commit(pendingIntent.intentSender)
                PendingInstalls.onSessionCommitted(appId, sessionId)
            } catch (t: Exception) {
                try { session.abandon() } catch (_: Exception) {}
                throw t
            } finally {
                try { session.close() } catch (_: Exception) {}
            }
            Result.success(Unit)
        } catch (e: Exception) {
            DownloadManagerEngine.markInstallFinished(appId)
            Result.failure(e)
        }
    }
}
