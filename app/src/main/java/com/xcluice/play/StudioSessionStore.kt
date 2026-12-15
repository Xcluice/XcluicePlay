package com.xcluice.play

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class StudioSavedSession(
    val id: String,
    val title: String,
    val appName: String,
    val accentColor: String,
    val updatedAt: Long,
    val messages: List<StudioChatMsg>,
    val meta: StudioGeminiMeta,
    val latestCode: String? = null,
    val apkDownloadUrl: String? = null,
    val apkSizeBytes: Long = 0L,
    val buildId: String? = null
)

/**
 * Pure-native local persistence for Studio past chats & Gemini task sessions.
 */
object StudioSessionStore {
    private const val PREFS = "xcluice_studio_sessions_v1"
    private const val KEY_LIST = "sessions_json"
    private const val MAX_SESSIONS = 30

    fun loadAll(context: Context): MutableList<StudioSavedSession> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LIST, "[]") ?: "[]"
        val out = ArrayList<StudioSavedSession>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val msgs = ArrayList<StudioChatMsg>()
                val mArr = o.optJSONArray("messages")
                if (mArr != null) {
                    for (j in 0 until mArr.length()) {
                        val m = mArr.optJSONObject(j) ?: continue
                        msgs.add(
                            StudioChatMsg(
                                isUser = m.optBoolean("u", false),
                                text = m.optString("t", ""),
                                isError = m.optBoolean("e", false)
                            )
                        )
                    }
                }
                out.add(
                    StudioSavedSession(
                        id = o.optString("id", "s_$i"),
                        title = o.optString("title", "Untitled Task"),
                        appName = o.optString("appName", "My Studio App"),
                        accentColor = o.optString("accentColor", "#D97757"),
                        updatedAt = o.optLong("updatedAt", 0L),
                        messages = msgs,
                        meta = StudioGeminiMeta(
                            cid = o.optString("cid", ""),
                            rid = o.optString("rid", ""),
                            rcid = o.optString("rcid", ""),
                            contextToken = o.optString("ctx", "")
                        ),
                        latestCode = o.optString("code", "").ifBlank { null },
                        apkDownloadUrl = o.optString("apkUrl", "").ifBlank { null },
                        apkSizeBytes = o.optLong("apkSize", 0L),
                        buildId = o.optString("buildId", "").ifBlank { null }
                    )
                )
            }
        } catch (_: Exception) {
        }
        out.sortByDescending { it.updatedAt }
        return out
    }

    fun upsert(context: Context, session: StudioSavedSession) {
        val list = loadAll(context)
        list.removeAll { it.id == session.id }
        list.add(0, session)
        if (list.size > MAX_SESSIONS) {
            list.subList(MAX_SESSIONS, list.size).clear()
        }
        persist(context, list)
    }

    fun delete(context: Context, sessionId: String) {
        val list = loadAll(context)
        list.removeAll { it.id == sessionId }
        persist(context, list)
    }

    private fun persist(context: Context, list: List<StudioSavedSession>) {
        val arr = JSONArray()
        for (s in list) {
            val mArr = JSONArray()
            for (m in s.messages) {
                mArr.put(JSONObject().apply {
                    put("u", m.isUser)
                    put("t", m.text)
                    put("e", m.isError)
                })
            }
            arr.put(JSONObject().apply {
                put("id", s.id)
                put("title", s.title)
                put("appName", s.appName)
                put("accentColor", s.accentColor)
                put("updatedAt", s.updatedAt)
                put("messages", mArr)
                put("cid", s.meta.cid)
                put("rid", s.meta.rid)
                put("rcid", s.meta.rcid)
                put("ctx", s.meta.contextToken)
                put("code", s.latestCode.orEmpty())
                put("apkUrl", s.apkDownloadUrl.orEmpty())
                put("apkSize", s.apkSizeBytes)
                put("buildId", s.buildId.orEmpty())
            })
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LIST, arr.toString())
            .apply()
    }

    fun formatRelativeTime(ts: Long): String {
        if (ts <= 0L) return ""
        val diff = (System.currentTimeMillis() - ts).coerceAtLeast(0L) / 1000L
        return when {
            diff < 60 -> "Just now"
            diff < 3600 -> "${diff / 60}m ago"
            diff < 86400 -> "${diff / 3600}h ago"
            else -> "${diff / 86400}d ago"
        }
    }
}
