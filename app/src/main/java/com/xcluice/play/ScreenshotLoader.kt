package com.xcluice.play

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object ScreenshotLoader {
    private val cacheSizeKb = (Runtime.getRuntime().maxMemory() / 1024L / 8L).toInt().coerceIn(8 * 1024, 32 * 1024)
    private val cache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val executor = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun getCached(url: String): Bitmap? = cache.get(url)

    fun loadBitmap(url: String, onLoaded: (Bitmap) -> Unit) {
        if (url.isBlank()) return
        cache.get(url)?.let {
            onLoaded(it)
            return
        }
        executor.execute {
            try {
                val bytes = fetchBytesFollowingRedirects(url) ?: return@execute
                val bmp = decodeScaledBitmap(bytes, maxDim = 1024)
                if (bmp != null) {
                    cache.put(url, bmp)
                    mainHandler.post { onLoaded(bmp) }
                }
            } catch (_: Exception) {
            }
        }
    }

    fun load(url: String, target: ImageView) {
        if (url.isBlank()) return
        cache.get(url)?.let {
            target.setImageBitmap(it)
            return
        }
        target.tag = url
        loadBitmap(url) { bmp ->
            if (target.tag == url) {
                target.setImageBitmap(bmp)
            }
        }
    }

    private fun fetchBytesFollowingRedirects(urlStr: String): ByteArray? {
        var current = urlStr
        var hops = 0
        while (hops < 6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 12000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "XcluicePlay-Android/1.7")
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) return null
                current = URL(URL(current), loc).toString()
                hops++
            } else if (code in 200..299) {
                return try {
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    conn.inputStream.use { input ->
                        while (true) {
                            val n = input.read(buf)
                            if (n == -1) break
                            out.write(buf, 0, n)
                        }
                    }
                    out.toByteArray()
                } finally {
                    conn.disconnect()
                }
            } else {
                conn.disconnect()
                return null
            }
        }
        return null
    }

    private fun decodeScaledBitmap(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }
}
