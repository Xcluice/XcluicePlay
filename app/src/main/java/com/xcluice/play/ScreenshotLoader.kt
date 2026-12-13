package com.xcluice.play

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object ScreenshotLoader {
    private val cache = LruCache<String, Bitmap>(40)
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
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 12000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "XcluicePlay-Android/1.4")
                }
                if (conn.responseCode in 200..299) {
                    val bmp = conn.inputStream.use { BitmapFactory.decodeStream(it) }
                    if (bmp != null) {
                        cache.put(url, bmp)
                        mainHandler.post { onLoaded(bmp) }
                    }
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
}
