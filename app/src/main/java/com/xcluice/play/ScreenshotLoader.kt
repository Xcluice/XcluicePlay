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
    private val cache = LruCache<String, Bitmap>(16)
    private val executor = Executors.newFixedThreadPool(3)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun load(url: String, target: ImageView, githubToken: String?) {
        cache.get(url)?.let {
            target.setImageBitmap(it)
            return
        }
        target.tag = url
        executor.execute {
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 12000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "XcluicePlay-Android/1.0")
                    if (!githubToken.isNullOrBlank() && url.contains("github")) {
                        setRequestProperty("Authorization", "Bearer ${githubToken.trim()}")
                    }
                }
                if (conn.responseCode in 200..299) {
                    val bmp = conn.inputStream.use { BitmapFactory.decodeStream(it) }
                    if (bmp != null) {
                        cache.put(url, bmp)
                        mainHandler.post {
                            if (target.tag == url) {
                                target.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }
}
