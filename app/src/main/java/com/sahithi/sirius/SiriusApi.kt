package com.sahithi.sirius

import android.content.Context
import okhttp3.FormBody
import okhttp3.JavaNetCookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.net.CookieManager
import java.util.concurrent.TimeUnit

/** Talks to the Polaris server (sirius_web.py). All functions block, so call them from Dispatchers.IO. */
class SiriusApi(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("sirius", Context.MODE_PRIVATE)

    companion object {
        /** Your Tailscale address. It stays the same as long as the laptop name and Tailscale account stay the same. */
        const val DEFAULT_URL = "https://tinny.tail40e774.ts.net"
    }

    var baseUrl: String
        get() = prefs.getString("url", "")?.ifBlank { DEFAULT_URL } ?: DEFAULT_URL
        set(v) {
            var u = v.trim().trimEnd('/')
            if (u.isNotEmpty() && !u.startsWith("http")) u = "http://$u"
            prefs.edit().putString("url", u).apply()
        }

    var password: String
        get() = prefs.getString("pw", "") ?: ""
        set(v) {
            prefs.edit().putString("pw", v).apply()
        }

    val isConfigured: Boolean get() = password.isNotBlank()

    private val client = OkHttpClient.Builder()
        .cookieJar(JavaNetCookieJar(CookieManager()))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)   // the assistant may search the web or use several tools
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    class FileData(val name: String, val mime: String, val bytes: ByteArray)

    fun login(): Boolean {
        if (!isConfigured) return false
        val req = Request.Builder()
            .url("$baseUrl/login")
            .post(FormBody.Builder().add("password", password).build())
            .build()
        return client.newCall(req).execute().use { it.isSuccessful }
    }

    /** Runs a request; if the server says "not logged in", logs in again and retries once. */
    private fun send(build: () -> Request): Response {
        var resp = client.newCall(build()).execute()
        if (resp.code == 401) {
            resp.close()
            if (!login()) throw IllegalStateException("Login failed. Check the server address and password.")
            resp = client.newCall(build()).execute()
        }
        return resp
    }

    class ChatResult(val reply: String, val actions: List<JSONObject>)

    /** Sends a message; returns the reply plus any instructions for the phone (like "set this alarm"). */
    fun chatFull(message: String): ChatResult {
        val body = JSONObject().put("message", message).toString()
            .toRequestBody("application/json".toMediaType())
        return send { Request.Builder().url("$baseUrl/api/chat").post(body).build() }.use { r ->
            val j = runCatching { JSONObject(r.body?.string().orEmpty()) }.getOrNull()
            val reply = j?.optString("reply")?.takeIf { it.isNotBlank() }
                ?: j?.optString("error")?.takeIf { it.isNotBlank() }
                ?: "Server error (${r.code})"
            val arr = j?.optJSONArray("actions")
            ChatResult(reply, if (arr == null) emptyList() else List(arr.length()) { arr.getJSONObject(it) })
        }
    }

    fun chat(message: String): String = chatFull(message).reply

    /** Uploads files to the server's inbox; returns the names they were saved under. */
    fun upload(files: List<FileData>): List<String> {
        return send {
            val mb = MultipartBody.Builder().setType(MultipartBody.FORM)
            files.forEach { f ->
                mb.addFormDataPart("files", f.name, f.bytes.toRequestBody(f.mime.toMediaType()))
            }
            Request.Builder().url("$baseUrl/api/upload").post(mb.build()).build()
        }.use { r ->
            val arr = runCatching { JSONObject(r.body?.string().orEmpty()).optJSONArray("saved") }.getOrNull()
            if (arr == null) emptyList() else List(arr.length()) { arr.getString(it) }
        }
    }

    /** Sends a recorded voice note; returns the transcribed text. */
    fun voice(bytes: ByteArray): String {
        return send {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("audio", "voice.m4a", bytes.toRequestBody("audio/mp4".toMediaType()))
                .build()
            Request.Builder().url("$baseUrl/api/voice").post(body).build()
        }.use { r ->
            val j = runCatching { JSONObject(r.body?.string().orEmpty()) }.getOrNull()
                ?: throw RuntimeException("Server error (${r.code})")
            if (j.has("error")) throw RuntimeException(j.getString("error"))
            j.optString("text")
        }
    }

    /** Reminders that fired on the server since the last check. */
    fun notifications(): List<String> {
        return send { Request.Builder().url("$baseUrl/api/notifications").build() }.use { r ->
            val arr = runCatching { JSONObject(r.body?.string().orEmpty()).optJSONArray("items") }.getOrNull()
            if (arr == null) emptyList() else List(arr.length()) { arr.getJSONObject(it).optString("text") }
        }
    }
}
