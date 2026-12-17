package com.xcluice.play

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class DownloadPhase {
    IDLE,
    PENDING,
    DOWNLOADING,
    PAUSED,
    INSTALLING,
    ERROR
}

data class DownloadProgressState(
    val appId: String,
    val phase: DownloadPhase,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val apkFile: File? = null,
    val errorMessage: String? = null,
    val isSmartUpdate: Boolean = false,
    val fullSizeBytes: Long = 0L,
    val savedBytes: Long = 0L,
    val statusDetail: String? = null
) {
    val percent: Int
        get() = if (totalBytes > 0L) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0

    val savedPercent: Int
        get() = if (fullSizeBytes > 0L && savedBytes > 0L) ((savedBytes * 100L) / fullSizeBytes).toInt().coerceIn(1, 99) else 0
}

object DownloadManagerEngine {

    private val executor = Executors.newCachedThreadPool()
    private val states = ConcurrentHashMap<String, DownloadProgressState>()
    private val pauseFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val listeners = ConcurrentHashMap.newKeySet<(DownloadProgressState) -> Unit>()

    fun addListener(listener: (DownloadProgressState) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (DownloadProgressState) -> Unit) {
        listeners.remove(listener)
    }

    fun getState(appId: String): DownloadProgressState {
        return states[appId] ?: DownloadProgressState(appId, DownloadPhase.IDLE)
    }

    private fun updateState(next: DownloadProgressState) {
        states[next.appId] = next
        listeners.forEach { it(next) }
    }

    fun startOrResume(
        context: Context,
        appId: String,
        downloadUrl: String,
        installedPackageName: String? = null,
        deltaManifestUrl: String? = null,
        releaseAssets: Map<String, String> = emptyMap(),
        onDownloadedReadyToInstall: (File) -> Unit
    ) {
        val current = getState(appId)
        if (current.phase == DownloadPhase.DOWNLOADING || current.phase == DownloadPhase.PENDING) return

        val pauseFlag = AtomicBoolean(false)
        val cancelFlag = AtomicBoolean(false)
        pauseFlags[appId] = pauseFlag
        cancelFlags[appId] = cancelFlag

        val baseDir = context.getExternalFilesDir("apks") ?: File(context.cacheDir, "apks")
        val dir = baseDir.apply { mkdirs() }
        val partFile = File(dir, "$appId.apk.part")
        val finalFile = File(dir, "$appId.apk")

        // Auto-resolve installed package & delta metadata so every Update button uses Smart Updates
        val resolvedPkg = installedPackageName
            ?: if (appId == "xcluice_play_self") context.packageName
            else StoreCatalog.allApps().firstOrNull { it.id == appId }
                ?.let { ApkInstaller.resolveInstalledPackage(context, it) }
        val cachedRelease = StoreCatalog.getCached(appId)
        val resolvedManifestUrl = deltaManifestUrl ?: cachedRelease?.deltaManifestUrl
        val resolvedAssets = if (releaseAssets.isNotEmpty()) releaseAssets else (cachedRelease?.releaseAssets ?: emptyMap())

        updateState(
            DownloadProgressState(
                appId = appId,
                phase = DownloadPhase.PENDING,
                downloadedBytes = if (partFile.exists()) partFile.length() else 0L,
                totalBytes = current.totalBytes
            )
        )

        executor.execute {
            try {
                if (!resolvedPkg.isNullOrBlank() && !partFile.exists()) {
                    when (
                        val smart = SmartUpdateEngine.trySmartUpdate(
                            context = context,
                            appId = appId,
                            installedPackageName = resolvedPkg,
                            remoteApkUrl = downloadUrl,
                            deltaManifestUrl = resolvedManifestUrl,
                            releaseAssets = resolvedAssets,
                            outputDir = dir,
                            finalFile = finalFile,
                            cancelFlag = cancelFlag,
                            emitState = { st -> updateState(st) }
                        )
                    ) {
                        is SmartUpdateOutcome.Success -> {
                            val savedPct = if (smart.fullSizeBytes > 0L) {
                                ((smart.savedBytes * 100L) / smart.fullSizeBytes).toInt().coerceIn(1, 99)
                            } else 0
                            Handler(Looper.getMainLooper()).post {
                                Toast.makeText(
                                    context.applicationContext,
                                    "Smart Update saved $savedPct% (${StoreCatalog.formatBytes(smart.downloadedBytes)} vs ${StoreCatalog.formatBytes(smart.fullSizeBytes)})",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            updateState(
                                DownloadProgressState(
                                    appId = appId,
                                    phase = DownloadPhase.INSTALLING,
                                    downloadedBytes = smart.downloadedBytes,
                                    totalBytes = smart.downloadedBytes,
                                    apkFile = smart.apkFile,
                                    isSmartUpdate = true,
                                    fullSizeBytes = smart.fullSizeBytes,
                                    savedBytes = smart.savedBytes,
                                    statusDetail = "Installing..."
                                )
                            )
                            onDownloadedReadyToInstall(smart.apkFile)
                            return@execute
                        }
                        SmartUpdateOutcome.Cancelled -> {
                            updateState(DownloadProgressState(appId, DownloadPhase.IDLE))
                            return@execute
                        }
                        SmartUpdateOutcome.Fallback -> {
                            // Fall through seamlessly to full resumable APK download
                        }
                    }
                }

                var existingBytes = if (partFile.exists()) partFile.length() else 0L
                var conn = openDownloadConnection(downloadUrl, existingBytes)
                var code = conn.responseCode

                if (code == 416) {
                    conn.disconnect()
                    partFile.delete()
                    existingBytes = 0L
                    conn = openDownloadConnection(downloadUrl, 0L)
                    code = conn.responseCode
                }

                val isResumed = (code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L)
                if (code !in 200..299 && code != HttpURLConnection.HTTP_PARTIAL) {
                    updateState(
                        DownloadProgressState(
                            appId = appId,
                            phase = DownloadPhase.ERROR,
                            errorMessage = "Download failed (HTTP $code)"
                        )
                    )
                    return@execute
                }

                val contentLen = conn.contentLengthLong
                val totalBytes = when {
                    isResumed && contentLen > 0L -> existingBytes + contentLen
                    contentLen > 0L -> contentLen
                    else -> current.totalBytes
                }

                var downloaded = if (isResumed) existingBytes else 0L
                if (!isResumed && partFile.exists()) {
                    partFile.delete()
                }

                val raf = RandomAccessFile(partFile, "rw")
                raf.seek(downloaded)

                val buffer = ByteArray(16 * 1024)
                var lastEmitTime = System.currentTimeMillis()
                var bytesSinceLastEmit = 0L

                conn.inputStream.use { input ->
                    raf.use { output ->
                        updateState(
                            DownloadProgressState(
                                appId = appId,
                                phase = DownloadPhase.DOWNLOADING,
                                downloadedBytes = downloaded,
                                totalBytes = totalBytes
                            )
                        )
                        while (true) {
                            if (cancelFlag.get()) {
                                output.close()
                                partFile.delete()
                                updateState(DownloadProgressState(appId, DownloadPhase.IDLE))
                                return@execute
                            }
                            if (pauseFlag.get()) {
                                updateState(
                                    DownloadProgressState(
                                        appId = appId,
                                        phase = DownloadPhase.PAUSED,
                                        downloadedBytes = downloaded,
                                        totalBytes = totalBytes
                                    )
                                )
                                return@execute
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            bytesSinceLastEmit += read

                            val now = System.currentTimeMillis()
                            val elapsed = now - lastEmitTime
                            if (elapsed >= 150L) {
                                val speed = (bytesSinceLastEmit * 1000L) / elapsed.coerceAtLeast(1L)
                                updateState(
                                    DownloadProgressState(
                                        appId = appId,
                                        phase = DownloadPhase.DOWNLOADING,
                                        downloadedBytes = downloaded,
                                        totalBytes = totalBytes,
                                        speedBytesPerSec = speed
                                    )
                                )
                                lastEmitTime = now
                                bytesSinceLastEmit = 0L
                            }
                        }
                    }
                }

                if (finalFile.exists()) finalFile.delete()
                partFile.renameTo(finalFile)

                updateState(
                    DownloadProgressState(
                        appId = appId,
                        phase = DownloadPhase.INSTALLING,
                        downloadedBytes = finalFile.length(),
                        totalBytes = finalFile.length(),
                        apkFile = finalFile
                    )
                )
                onDownloadedReadyToInstall(finalFile)
            } catch (e: Exception) {
                if (cancelFlag.get()) {
                    partFile.delete()
                    updateState(DownloadProgressState(appId, DownloadPhase.IDLE))
                } else if (pauseFlag.get()) {
                    val saved = if (partFile.exists()) partFile.length() else 0L
                    updateState(
                        DownloadProgressState(
                            appId = appId,
                            phase = DownloadPhase.PAUSED,
                            downloadedBytes = saved,
                            totalBytes = getState(appId).totalBytes
                        )
                    )
                } else {
                    updateState(
                        DownloadProgressState(
                            appId = appId,
                            phase = DownloadPhase.ERROR,
                            downloadedBytes = if (partFile.exists()) partFile.length() else 0L,
                            totalBytes = getState(appId).totalBytes,
                            errorMessage = e.message ?: "Download interrupted"
                        )
                    )
                }
            }
        }
    }

    fun pause(appId: String) {
        pauseFlags[appId]?.set(true)
    }

    fun cancel(context: Context, appId: String) {
        cancelFlags[appId]?.set(true)
        pauseFlags[appId]?.set(false)
        val baseDir = context.getExternalFilesDir("apks") ?: File(context.cacheDir, "apks")
        val partFile = File(baseDir, "$appId.apk.part")
        if (partFile.exists()) partFile.delete()
        updateState(DownloadProgressState(appId, DownloadPhase.IDLE))
    }

    fun deleteDownloadedApk(context: Context, appId: String) {
        if (appId.isBlank()) return
        try {
            val dir = context.getExternalFilesDir("apks") ?: File(context.cacheDir, "apks")
            val apkFile = File(dir, "$appId.apk")
            val partFile = File(dir, "$appId.apk.part")
            if (apkFile.exists()) apkFile.delete()
            if (partFile.exists()) partFile.delete()
        } catch (_: Exception) {
        }
    }

    fun markInstallFinished(appId: String) {
        updateState(DownloadProgressState(appId, DownloadPhase.IDLE))
    }

    private fun openDownloadConnection(urlStr: String, rangeStart: Long): HttpURLConnection {
        var currentUrl = urlStr
        var redirects = 0
        while (redirects < 6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "XcluicePlay-Android/1.7")
                if (rangeStart > 0L) {
                    setRequestProperty("Range", "bytes=$rangeStart-")
                }
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location") ?: return conn
                conn.disconnect()
                currentUrl = URL(URL(currentUrl), loc).toString()
                redirects++
            } else {
                return conn
            }
        }
        return (URL(currentUrl).openConnection() as HttpURLConnection)
    }
}
