package com.xcluice.play

import android.content.Context
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream

sealed class SmartUpdateOutcome {
    data class Success(
        val apkFile: File,
        val downloadedBytes: Long,
        val fullSizeBytes: Long,
        val savedBytes: Long,
        val method: String
    ) : SmartUpdateOutcome()

    object Cancelled : SmartUpdateOutcome()
    object Fallback : SmartUpdateOutcome()
}

/**
 * Play Store-style 2-tier Smart Update Engine for Xcluice Play:
 *
 * Tier 1 — Binary Delta Patch (XPATCH01):
 *   Uses delta-manifest.json + *.xpatch uploaded alongside GitHub Releases to reconstruct
 *   the exact byte-for-byte signed APK from the installed APK on device (verified by SHA-256).
 *
 * Tier 2 — Zero-Server ZIP-Entry Smart Delta (HTTP Range):
 *   Works automatically on EVERY app in Xcluice Play even without a .xpatch file.
 *   Resolves Content-Length via HEAD and fetches the remote ZIP Central Directory via explicit
 *   Range: bytes=START-END (avoiding GitHub CDN's HTTP 501 on suffix ranges).
 *   Reuses unchanged ZIP entries directly from the installed APK — including payload-only reuse
 *   when zipalign extra padding or build timestamps differ — then cryptographically verifies
 *   the reconstructed APK signature via Android PackageManager before installing.
 *
 * Falls back transparently to full APK download if anything doesn't match or saves < 8%.
 */
object SmartUpdateEngine {

    private val XPATCH_MAGIC = "XPATCH01".toByteArray(Charsets.US_ASCII)
    private const val OP_EOF = 0
    private const val OP_COPY = 1
    private const val OP_ADD = 2
    private const val OP_INSERT = 3

    private const val EOCD_SIG = 0x06054b50L
    private const val CD_ENTRY_SIG = 0x02014b50L
    private const val MIN_SAVINGS_RATIO = 0.08

    private data class ZipEntryMeta(
        val name: String,
        val flags: Int,
        val method: Int,
        val dosTime: Int,
        val dosDate: Int,
        val crc32: Long,
        val compSize: Long,
        val uncompSize: Long,
        val localHeaderOffset: Long
    )

    private data class HeadResult(val finalUrl: String, val contentLength: Long)

    private sealed class Segment {
        data class LocalCopy(val remoteStart: Long, val localStart: Long, val length: Long) : Segment()
        data class RemoteRange(val start: Long, val endExclusive: Long) : Segment()
    }

    fun trySmartUpdate(
        context: Context,
        appId: String,
        installedPackageName: String,
        remoteApkUrl: String,
        deltaManifestUrl: String?,
        releaseAssets: Map<String, String>,
        outputDir: File,
        finalFile: File,
        cancelFlag: AtomicBoolean,
        emitState: (DownloadProgressState) -> Unit
    ): SmartUpdateOutcome {
        val installedApk = ApkInstaller.getInstalledApkFile(context, installedPackageName)
            ?: return SmartUpdateOutcome.Fallback

        if (!deltaManifestUrl.isNullOrBlank()) {
            val tier1 = tryBinaryDeltaPatch(
                appId = appId,
                installedApk = installedApk,
                deltaManifestUrl = deltaManifestUrl,
                releaseAssets = releaseAssets,
                outputDir = outputDir,
                finalFile = finalFile,
                cancelFlag = cancelFlag,
                emitState = emitState
            )
            if (tier1 !is SmartUpdateOutcome.Fallback) return tier1
        }

        if (cancelFlag.get()) return SmartUpdateOutcome.Cancelled

        return tryZipRangeSmartDelta(
            context = context,
            appId = appId,
            installedApk = installedApk,
            remoteApkUrl = remoteApkUrl,
            outputDir = outputDir,
            finalFile = finalFile,
            cancelFlag = cancelFlag,
            emitState = emitState
        )
    }

    private fun tryBinaryDeltaPatch(
        appId: String,
        installedApk: File,
        deltaManifestUrl: String,
        releaseAssets: Map<String, String>,
        outputDir: File,
        finalFile: File,
        cancelFlag: AtomicBoolean,
        emitState: (DownloadProgressState) -> Unit
    ): SmartUpdateOutcome {
        val patchTemp = File(outputDir, "$appId.xpatch.tmp")
        val outTemp = File(outputDir, "$appId.smart.apk.tmp")
        try {
            emitState(
                DownloadProgressState(
                    appId = appId,
                    phase = DownloadPhase.PENDING,
                    isSmartUpdate = true,
                    statusDetail = "Checking smart update..."
                )
            )

            val manifestRaw = fetchText(deltaManifestUrl) ?: return SmartUpdateOutcome.Fallback
            if (cancelFlag.get()) return SmartUpdateOutcome.Cancelled

            val manifest = JSONObject(manifestRaw)
            if (manifest.optString("format") != "XPATCH01") return SmartUpdateOutcome.Fallback
            val toSha256 = manifest.optString("toSha256", "").lowercase()
            val fullSize = manifest.optLong("fullSize", 0L)
            if (toSha256.length != 64 || fullSize <= 0L) return SmartUpdateOutcome.Fallback

            val installedSha = ApkInstaller.sha256Hex(installedApk).lowercase()
            if (cancelFlag.get()) return SmartUpdateOutcome.Cancelled

            val patches = manifest.optJSONArray("patches") ?: return SmartUpdateOutcome.Fallback
            var matchedPatchUrl: String? = null
            var matchedPatchSize = 0L
            var matchedPatchSha = ""

            for (i in 0 until patches.length()) {
                val p = patches.optJSONObject(i) ?: continue
                if (p.optString("fromSha256", "").equals(installedSha, ignoreCase = true)) {
                    val patchFile = p.optString("patchFile", "")
                    val patchSize = p.optLong("patchSize", 0L)
                    if (patchFile.isNotBlank() && patchSize > 0L && patchSize < (fullSize * (1.0 - MIN_SAVINGS_RATIO)).toLong()) {
                        matchedPatchUrl = releaseAssets[patchFile]
                            ?: resolveSiblingUrl(deltaManifestUrl, patchFile)
                        matchedPatchSize = patchSize
                        matchedPatchSha = p.optString("patchSha256", "").lowercase()
                        break
                    }
                }
            }

            if (matchedPatchUrl.isNullOrBlank()) return SmartUpdateOutcome.Fallback

            val savedBytes = (fullSize - matchedPatchSize).coerceAtLeast(0L)

            val conn = openConnection(matchedPatchUrl)
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                return SmartUpdateOutcome.Fallback
            }

            val totalPatchBytes = conn.contentLengthLong.takeIf { it > 0L } ?: matchedPatchSize
            var downloaded = 0L
            var lastEmit = System.currentTimeMillis()
            var sinceEmit = 0L
            val buf = ByteArray(16 * 1024)

            if (patchTemp.exists()) patchTemp.delete()
            conn.inputStream.use { input ->
                FileOutputStream(patchTemp).use { output ->
                    emitState(
                        DownloadProgressState(
                            appId = appId,
                            phase = DownloadPhase.DOWNLOADING,
                            downloadedBytes = 0L,
                            totalBytes = totalPatchBytes,
                            isSmartUpdate = true,
                            fullSizeBytes = fullSize,
                            savedBytes = savedBytes,
                            statusDetail = "Smart Update"
                        )
                    )
                    while (true) {
                        if (cancelFlag.get()) {
                            conn.disconnect()
                            patchTemp.delete()
                            return SmartUpdateOutcome.Cancelled
                        }
                        val n = input.read(buf)
                        if (n == -1) break
                        output.write(buf, 0, n)
                        downloaded += n
                        sinceEmit += n
                        val now = System.currentTimeMillis()
                        val elapsed = now - lastEmit
                        if (elapsed >= 120L) {
                            val speed = (sinceEmit * 1000L) / elapsed.coerceAtLeast(1L)
                            emitState(
                                DownloadProgressState(
                                    appId = appId,
                                    phase = DownloadPhase.DOWNLOADING,
                                    downloadedBytes = downloaded,
                                    totalBytes = totalPatchBytes,
                                    speedBytesPerSec = speed,
                                    isSmartUpdate = true,
                                    fullSizeBytes = fullSize,
                                    savedBytes = savedBytes,
                                    statusDetail = "Smart Update"
                                )
                            )
                            lastEmit = now
                            sinceEmit = 0L
                        }
                    }
                }
            }
            conn.disconnect()

            if (matchedPatchSha.length == 64) {
                val actualPatchSha = ApkInstaller.sha256Hex(patchTemp).lowercase()
                if (actualPatchSha != matchedPatchSha) {
                    patchTemp.delete()
                    return SmartUpdateOutcome.Fallback
                }
            }

            emitState(
                DownloadProgressState(
                    appId = appId,
                    phase = DownloadPhase.PENDING,
                    downloadedBytes = totalPatchBytes,
                    totalBytes = totalPatchBytes,
                    isSmartUpdate = true,
                    fullSizeBytes = fullSize,
                    savedBytes = savedBytes,
                    statusDetail = "Applying smart patch..."
                )
            )

            if (outTemp.exists()) outTemp.delete()
            val appliedOk = applyXPatch(installedApk, patchTemp, outTemp, cancelFlag)
            patchTemp.delete()
            if (!appliedOk) {
                outTemp.delete()
                return if (cancelFlag.get()) SmartUpdateOutcome.Cancelled else SmartUpdateOutcome.Fallback
            }

            emitState(
                DownloadProgressState(
                    appId = appId,
                    phase = DownloadPhase.PENDING,
                    downloadedBytes = totalPatchBytes,
                    totalBytes = totalPatchBytes,
                    isSmartUpdate = true,
                    fullSizeBytes = fullSize,
                    savedBytes = savedBytes,
                    statusDetail = "Verifying APK..."
                )
            )

            val reconstructedSha = ApkInstaller.sha256Hex(outTemp).lowercase()
            if (reconstructedSha != toSha256) {
                outTemp.delete()
                return SmartUpdateOutcome.Fallback
            }

            if (finalFile.exists()) finalFile.delete()
            if (!outTemp.renameTo(finalFile)) {
                outTemp.copyTo(finalFile, overwrite = true)
                outTemp.delete()
            }

            return SmartUpdateOutcome.Success(
                apkFile = finalFile,
                downloadedBytes = downloaded,
                fullSizeBytes = fullSize,
                savedBytes = savedBytes,
                method = "Binary Delta"
            )
        } catch (_: Exception) {
            patchTemp.delete()
            outTemp.delete()
            return if (cancelFlag.get()) SmartUpdateOutcome.Cancelled else SmartUpdateOutcome.Fallback
        }
    }

    private fun applyXPatch(
        oldFile: File,
        patchGzFile: File,
        outFile: File,
        cancelFlag: AtomicBoolean
    ): Boolean {
        RandomAccessFile(oldFile, "r").use { oldRaf ->
            DataInputStream(BufferedInputStream(GZIPInputStream(FileInputStream(patchGzFile), 32 * 1024), 32 * 1024)).use { din ->
                BufferedOutputStream(FileOutputStream(outFile), 32 * 1024).use { out ->
                    val magic = ByteArray(8)
                    din.readFully(magic)
                    if (!magic.contentEquals(XPATCH_MAGIC)) return false

                    val expectedSize = din.readLong()
                    if (expectedSize <= 0L) return false

                    var written = 0L
                    val buf = ByteArray(32 * 1024)
                    val diffBuf = ByteArray(32 * 1024)

                    while (true) {
                        if (cancelFlag.get()) return false
                        val op = din.readUnsignedByte()
                        when (op) {
                            OP_EOF -> break
                            OP_COPY -> {
                                val oldPos = din.readLong()
                                var rem = din.readInt()
                                if (oldPos < 0L || rem < 0) return false
                                oldRaf.seek(oldPos)
                                while (rem > 0) {
                                    val chunk = minOf(rem, buf.size)
                                    oldRaf.readFully(buf, 0, chunk)
                                    out.write(buf, 0, chunk)
                                    rem -= chunk
                                    written += chunk
                                }
                            }
                            OP_ADD -> {
                                val oldPos = din.readLong()
                                var rem = din.readInt()
                                if (oldPos < 0L || rem < 0) return false
                                oldRaf.seek(oldPos)
                                while (rem > 0) {
                                    val chunk = minOf(rem, buf.size)
                                    oldRaf.readFully(buf, 0, chunk)
                                    din.readFully(diffBuf, 0, chunk)
                                    for (k in 0 until chunk) {
                                        buf[k] = ((buf[k].toInt() + diffBuf[k].toInt()) and 0xFF).toByte()
                                    }
                                    out.write(buf, 0, chunk)
                                    rem -= chunk
                                    written += chunk
                                }
                            }
                            OP_INSERT -> {
                                var rem = din.readInt()
                                if (rem < 0) return false
                                while (rem > 0) {
                                    val chunk = minOf(rem, buf.size)
                                    din.readFully(buf, 0, chunk)
                                    out.write(buf, 0, chunk)
                                    rem -= chunk
                                    written += chunk
                                }
                            }
                            else -> return false
                        }
                    }
                    out.flush()
                    return written == expectedSize
                }
            }
        }
    }

    private fun tryZipRangeSmartDelta(
        context: Context,
        appId: String,
        installedApk: File,
        remoteApkUrl: String,
        outputDir: File,
        finalFile: File,
        cancelFlag: AtomicBoolean,
        emitState: (DownloadProgressState) -> Unit
    ): SmartUpdateOutcome {
        val outTemp = File(outputDir, "$appId.zipdelta.apk.tmp")
        try {
            emitState(
                DownloadProgressState(
                    appId = appId,
                    phase = DownloadPhase.PENDING,
                    isSmartUpdate = true,
                    statusDetail = "Checking smart update..."
                )
            )

            // Resolve final CDN URL and Content-Length via HEAD so we send explicit Range: bytes=START-END
            // (GitHub Releases CDN returns HTTP 501 for suffix ranges like bytes=-65536)
            val head = resolveFinalUrlAndSize(remoteApkUrl) ?: return SmartUpdateOutcome.Fallback
            val finalUrl = head.finalUrl
            val totalRemoteSize = head.contentLength
            if (totalRemoteSize < 64 * 1024L) return SmartUpdateOutcome.Fallback
            if (cancelFlag.get()) return SmartUpdateOutcome.Cancelled

            val tailStart = (totalRemoteSize - 65536L).coerceAtLeast(0L)
            val tailResp = fetchRangeBytes(finalUrl, "bytes=$tailStart-${totalRemoteSize - 1}")
                ?: return SmartUpdateOutcome.Fallback
            val tailBytes = tailResp.bytes
            val tailStartOffset = totalRemoteSize - tailBytes.size
            val eocdRel = findEocdOffset(tailBytes)
            if (eocdRel < 0) return SmartUpdateOutcome.Fallback

            val cdSize = readU32LE(tailBytes, eocdRel + 12)
            val cdOffset = readU32LE(tailBytes, eocdRel + 16)
            if (cdOffset <= 0L || cdOffset >= totalRemoteSize || cdSize <= 0L) {
                return SmartUpdateOutcome.Fallback
            }

            var metaBytesDownloaded = tailBytes.size.toLong()
            val cdAndEocdBytes: ByteArray = if (cdOffset >= tailStartOffset) {
                val rel = (cdOffset - tailStartOffset).toInt()
                tailBytes.copyOfRange(rel, tailBytes.size)
            } else {
                val cdResp = fetchRangeBytes(finalUrl, "bytes=$cdOffset-${totalRemoteSize - 1}")
                    ?: return SmartUpdateOutcome.Fallback
                metaBytesDownloaded += cdResp.bytes.size
                cdResp.bytes
            }

            if (cancelFlag.get()) return SmartUpdateOutcome.Cancelled

            val remoteEntries = parseCentralDirectory(cdAndEocdBytes, cdSize.toInt())
                .sortedBy { it.localHeaderOffset }
            if (remoteEntries.size < 2) return SmartUpdateOutcome.Fallback

            val localEntries = parseLocalApkCentralDirectory(installedApk)
                .sortedBy { it.localHeaderOffset }
            if (localEntries.size < 2) return SmartUpdateOutcome.Fallback

            val localByName = HashMap<String, Pair<ZipEntryMeta, Long>>(localEntries.size)
            for (i in 0 until localEntries.size - 1) {
                val e = localEntries[i]
                val span = localEntries[i + 1].localHeaderOffset - e.localHeaderOffset
                if (span > 0L) localByName[e.name] = e to span
            }

            val rawSegments = ArrayList<Segment>(remoteEntries.size * 2 + 2)
            var cursor = 0L

            if (remoteEntries[0].localHeaderOffset > 0L) {
                rawSegments.add(Segment.RemoteRange(0L, remoteEntries[0].localHeaderOffset))
                cursor = remoteEntries[0].localHeaderOffset
            }

            RandomAccessFile(installedApk, "r").use { localHeaderRaf ->
                val hdrBuf = ByteArray(30)
                for (i in 0 until remoteEntries.size - 1) {
                    val r = remoteEntries[i]
                    val nextOff = remoteEntries[i + 1].localHeaderOffset
                    val rSpan = nextOff - r.localHeaderOffset
                    if (r.localHeaderOffset > cursor) {
                        rawSegments.add(Segment.RemoteRange(cursor, r.localHeaderOffset))
                    }
                    val localMatch = localByName[r.name]
                    val samePayload = localMatch != null &&
                        localMatch.first.crc32 == r.crc32 &&
                        localMatch.first.compSize == r.compSize &&
                        localMatch.first.uncompSize == r.uncompSize &&
                        localMatch.first.method == r.method

                    val exactEntryMatch = samePayload &&
                        localMatch != null &&
                        localMatch.second == rSpan &&
                        localMatch.first.flags == r.flags &&
                        localMatch.first.dosTime == r.dosTime &&
                        localMatch.first.dosDate == r.dosDate &&
                        rSpan >= 1024L

                    if (exactEntryMatch && localMatch != null) {
                        // Case A: Exact full-entry match — 0 network bytes needed
                        rawSegments.add(Segment.LocalCopy(r.localHeaderOffset, localMatch.first.localHeaderOffset, rSpan))
                    } else if (samePayload && localMatch != null && (r.flags and 0x08) == 0 && r.compSize >= 8 * 1024L) {
                        // Case B: Payload-only match (handles zipalign extra padding & timestamp shifts!)
                        // Download only the ~60-byte remote local header, copy megabytes of payload locally
                        val remoteHeaderLen = rSpan - r.compSize
                        if (remoteHeaderLen in 30L..8192L) {
                            localHeaderRaf.seek(localMatch.first.localHeaderOffset)
                            localHeaderRaf.readFully(hdrBuf)
                            val localNameLen = readU16LE(hdrBuf, 26)
                            val localExtraLen = readU16LE(hdrBuf, 28)
                            val localPayloadStart = localMatch.first.localHeaderOffset + 30L + localNameLen + localExtraLen
                            if (localPayloadStart + r.compSize <= installedApk.length()) {
                                rawSegments.add(Segment.RemoteRange(r.localHeaderOffset, r.localHeaderOffset + remoteHeaderLen))
                                rawSegments.add(Segment.LocalCopy(r.localHeaderOffset + remoteHeaderLen, localPayloadStart, r.compSize))
                            } else {
                                rawSegments.add(Segment.RemoteRange(r.localHeaderOffset, nextOff))
                            }
                        } else {
                            rawSegments.add(Segment.RemoteRange(r.localHeaderOffset, nextOff))
                        }
                    } else {
                        rawSegments.add(Segment.RemoteRange(r.localHeaderOffset, nextOff))
                    }
                    cursor = nextOff
                }
            }

            // Last entry + APK Signing Block (everything up to cdOffset) is always downloaded
            if (cursor < cdOffset) {
                rawSegments.add(Segment.RemoteRange(cursor, cdOffset))
            }

            val segments = coalesceSegments(rawSegments, minLocalCopyToSplit = 8 * 1024L)
            val remotePayloadBytes = segments.sumOf {
                if (it is Segment.RemoteRange) (it.endExclusive - it.start) else 0L
            }
            val totalEstimatedNetworkBytes = metaBytesDownloaded + remotePayloadBytes
            val savedBytes = (totalRemoteSize - totalEstimatedNetworkBytes).coerceAtLeast(0L)

            if (totalEstimatedNetworkBytes >= (totalRemoteSize * (1.0 - MIN_SAVINGS_RATIO)).toLong()) {
                return SmartUpdateOutcome.Fallback
            }

            if (outTemp.exists()) outTemp.delete()

            var downloaded = metaBytesDownloaded
            var lastEmit = System.currentTimeMillis()
            var sinceEmit = 0L
            val buf = ByteArray(32 * 1024)

            emitState(
                DownloadProgressState(
                    appId = appId,
                    phase = DownloadPhase.DOWNLOADING,
                    downloadedBytes = downloaded,
                    totalBytes = totalEstimatedNetworkBytes,
                    isSmartUpdate = true,
                    fullSizeBytes = totalRemoteSize,
                    savedBytes = savedBytes,
                    statusDetail = "Smart Update"
                )
            )

            RandomAccessFile(installedApk, "r").use { localRaf ->
                BufferedOutputStream(FileOutputStream(outTemp), 32 * 1024).use { out ->
                    for (seg in segments) {
                        if (cancelFlag.get()) {
                            outTemp.delete()
                            return SmartUpdateOutcome.Cancelled
                        }
                        when (seg) {
                            is Segment.LocalCopy -> {
                                localRaf.seek(seg.localStart)
                                var rem = seg.length
                                while (rem > 0L) {
                                    val chunk = minOf(rem, buf.size.toLong()).toInt()
                                    localRaf.readFully(buf, 0, chunk)
                                    out.write(buf, 0, chunk)
                                    rem -= chunk
                                }
                            }
                            is Segment.RemoteRange -> {
                                val expectedLen = seg.endExclusive - seg.start
                                val conn = openConnection(finalUrl, "bytes=${seg.start}-${seg.endExclusive - 1}")
                                val code = conn.responseCode
                                if (code != HttpURLConnection.HTTP_PARTIAL && code != HttpURLConnection.HTTP_OK) {
                                    conn.disconnect()
                                    outTemp.delete()
                                    return SmartUpdateOutcome.Fallback
                                }
                                var rangeRead = 0L
                                conn.inputStream.use { input ->
                                    while (rangeRead < expectedLen) {
                                        if (cancelFlag.get()) {
                                            conn.disconnect()
                                            outTemp.delete()
                                            return SmartUpdateOutcome.Cancelled
                                        }
                                        val toRead = minOf(buf.size.toLong(), expectedLen - rangeRead).toInt()
                                        val n = input.read(buf, 0, toRead)
                                        if (n == -1) break
                                        out.write(buf, 0, n)
                                        rangeRead += n
                                        downloaded += n
                                        sinceEmit += n

                                        val now = System.currentTimeMillis()
                                        val elapsed = now - lastEmit
                                        if (elapsed >= 120L) {
                                            val speed = (sinceEmit * 1000L) / elapsed.coerceAtLeast(1L)
                                            emitState(
                                                DownloadProgressState(
                                                    appId = appId,
                                                    phase = DownloadPhase.DOWNLOADING,
                                                    downloadedBytes = downloaded.coerceAtMost(totalEstimatedNetworkBytes),
                                                    totalBytes = totalEstimatedNetworkBytes,
                                                    speedBytesPerSec = speed,
                                                    isSmartUpdate = true,
                                                    fullSizeBytes = totalRemoteSize,
                                                    savedBytes = savedBytes,
                                                    statusDetail = "Smart Update"
                                                )
                                            )
                                            lastEmit = now
                                            sinceEmit = 0L
                                        }
                                    }
                                }
                                conn.disconnect()
                                if (rangeRead != expectedLen) {
                                    outTemp.delete()
                                    return SmartUpdateOutcome.Fallback
                                }
                            }
                        }
                    }

                    out.write(cdAndEocdBytes)
                    out.flush()
                }
            }

            if (outTemp.length() != totalRemoteSize) {
                outTemp.delete()
                return SmartUpdateOutcome.Fallback
            }

            emitState(
                DownloadProgressState(
                    appId = appId,
                    phase = DownloadPhase.PENDING,
                    downloadedBytes = totalEstimatedNetworkBytes,
                    totalBytes = totalEstimatedNetworkBytes,
                    isSmartUpdate = true,
                    fullSizeBytes = totalRemoteSize,
                    savedBytes = savedBytes,
                    statusDetail = "Verifying APK signature..."
                )
            )

            if (!ApkInstaller.verifyApkSignature(context, outTemp)) {
                outTemp.delete()
                return SmartUpdateOutcome.Fallback
            }

            if (finalFile.exists()) finalFile.delete()
            if (!outTemp.renameTo(finalFile)) {
                outTemp.copyTo(finalFile, overwrite = true)
                outTemp.delete()
            }

            return SmartUpdateOutcome.Success(
                apkFile = finalFile,
                downloadedBytes = downloaded,
                fullSizeBytes = totalRemoteSize,
                savedBytes = savedBytes,
                method = "ZIP Smart Delta"
            )
        } catch (_: Exception) {
            outTemp.delete()
            return if (cancelFlag.get()) SmartUpdateOutcome.Cancelled else SmartUpdateOutcome.Fallback
        }
    }

    private fun coalesceSegments(raw: List<Segment>, minLocalCopyToSplit: Long): List<Segment> {
        val merged = ArrayList<Segment>()
        for (seg in raw) {
            when (seg) {
                is Segment.LocalCopy -> {
                    if (seg.length < minLocalCopyToSplit && merged.isNotEmpty() && merged.last() is Segment.RemoteRange) {
                        val prev = merged.removeAt(merged.lastIndex) as Segment.RemoteRange
                        merged.add(Segment.RemoteRange(prev.start, seg.remoteStart + seg.length))
                    } else {
                        merged.add(seg)
                    }
                }
                is Segment.RemoteRange -> {
                    if (merged.isNotEmpty() && merged.last() is Segment.RemoteRange) {
                        val prev = merged.removeAt(merged.lastIndex) as Segment.RemoteRange
                        merged.add(Segment.RemoteRange(prev.start, seg.endExclusive))
                    } else {
                        merged.add(seg)
                    }
                }
            }
        }
        return merged
    }

    private fun parseLocalApkCentralDirectory(file: File): List<ZipEntryMeta> {
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            val tailLen = minOf(len, 65536L).toInt()
            val tail = ByteArray(tailLen)
            raf.seek(len - tailLen)
            raf.readFully(tail)

            val eocdRel = findEocdOffset(tail)
            if (eocdRel < 0) return emptyList()

            val cdSize = readU32LE(tail, eocdRel + 12)
            val cdOffset = readU32LE(tail, eocdRel + 16)
            if (cdOffset < 0L || cdSize <= 0L || cdOffset + cdSize > len) return emptyList()

            val cdBytes = ByteArray(cdSize.toInt())
            raf.seek(cdOffset)
            raf.readFully(cdBytes)
            return parseCentralDirectory(cdBytes, cdBytes.size)
        }
    }

    private fun findEocdOffset(buf: ByteArray): Int {
        val minPos = maxOf(0, buf.size - 65557)
        for (i in buf.size - 22 downTo minPos) {
            if (readU32LE(buf, i) == EOCD_SIG) {
                val commentLen = readU16LE(buf, i + 20)
                if (i + 22 + commentLen == buf.size) return i
            }
        }
        return -1
    }

    private fun parseCentralDirectory(buf: ByteArray, cdSize: Int): List<ZipEntryMeta> {
        val out = ArrayList<ZipEntryMeta>()
        var pos = 0
        val limit = minOf(cdSize, buf.size)
        while (pos + 46 <= limit) {
            if (readU32LE(buf, pos) != CD_ENTRY_SIG) break
            val flags = readU16LE(buf, pos + 8)
            val method = readU16LE(buf, pos + 10)
            val dosTime = readU16LE(buf, pos + 12)
            val dosDate = readU16LE(buf, pos + 14)
            val crc = readU32LE(buf, pos + 16)
            val compSize = readU32LE(buf, pos + 20)
            val uncompSize = readU32LE(buf, pos + 24)
            val nameLen = readU16LE(buf, pos + 28)
            val extraLen = readU16LE(buf, pos + 30)
            val commentLen = readU16LE(buf, pos + 32)
            val localOff = readU32LE(buf, pos + 42)
            if (pos + 46 + nameLen > limit) break
            val name = String(buf, pos + 46, nameLen, Charsets.UTF_8)
            out.add(
                ZipEntryMeta(
                    name = name,
                    flags = flags,
                    method = method,
                    dosTime = dosTime,
                    dosDate = dosDate,
                    crc32 = crc,
                    compSize = compSize,
                    uncompSize = uncompSize,
                    localHeaderOffset = localOff
                )
            )
            pos += 46 + nameLen + extraLen + commentLen
        }
        return out
    }

    private fun readU16LE(buf: ByteArray, off: Int): Int {
        return (buf[off].toInt() and 0xFF) or
            ((buf[off + 1].toInt() and 0xFF) shl 8)
    }

    private fun readU32LE(buf: ByteArray, off: Int): Long {
        return ((buf[off].toLong() and 0xFFL)) or
            ((buf[off + 1].toLong() and 0xFFL) shl 8) or
            ((buf[off + 2].toLong() and 0xFFL) shl 16) or
            ((buf[off + 3].toLong() and 0xFFL) shl 24)
    }

    private data class RangeResponse(val bytes: ByteArray, val totalSize: Long)

    private fun fetchRangeBytes(urlStr: String, rangeHeader: String): RangeResponse? {
        val conn = openConnection(urlStr, rangeHeader)
        try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_PARTIAL) return null
            val contentRange = conn.getHeaderField("Content-Range") ?: return null
            val slashIdx = contentRange.lastIndexOf('/')
            if (slashIdx < 0) return null
            val total = contentRange.substring(slashIdx + 1).trim().toLongOrNull() ?: return null

            val baos = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            conn.inputStream.use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n == -1) break
                    baos.write(buf, 0, n)
                }
            }
            return RangeResponse(baos.toByteArray(), total)
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchText(urlStr: String): String? {
        val conn = openConnection(urlStr)
        try {
            if (conn.responseCode !in 200..299) return null
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun resolveSiblingUrl(baseUrl: String, fileName: String): String {
        val idx = baseUrl.lastIndexOf('/')
        return if (idx >= 0) baseUrl.substring(0, idx + 1) + fileName else fileName
    }

    private fun resolveFinalUrlAndSize(urlStr: String): HeadResult? {
        var current = urlStr
        var redirects = 0
        while (redirects < 6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 10000
                readTimeout = 10000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "XcluicePlay-Android/1.7")
            }
            val code = conn.responseCode
            val loc = conn.getHeaderField("Location")
            val contentLen = conn.contentLengthLong
            conn.disconnect()
            if (code in 301..308 && !loc.isNullOrBlank()) {
                current = URL(URL(current), loc).toString()
                redirects++
            } else if (code in 200..299 && contentLen > 0L) {
                return HeadResult(current, contentLen)
            } else {
                return null
            }
        }
        return null
    }

    private fun openConnection(urlStr: String, rangeHeader: String? = null): HttpURLConnection {
        var current = urlStr
        var redirects = 0
        while (redirects < 6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 20000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "XcluicePlay-Android/1.7")
                if (!rangeHeader.isNullOrBlank()) {
                    setRequestProperty("Range", rangeHeader)
                }
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location") ?: return conn
                conn.disconnect()
                current = URL(URL(current), loc).toString()
                redirects++
            } else {
                return conn
            }
        }
        return URL(current).openConnection() as HttpURLConnection
    }
}
