package com.kapamilya.serena.maps.net

import com.kapamilya.serena.maps.BuildConfig
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

class HttpStatusException(val code: Int) : IOException("HTTP $code")

/** Small https client. Says plainly which app is asking and never sends anything about the person. */
object Http {
    const val PROJECT_URL = "https://github.com/kapamilya-shinji/serena"
    private const val MAX_BYTES = 12 * 1024 * 1024

    val userAgent = "KapamilyaSerenaMaps/${BuildConfig.VERSION_NAME} (Android; +$PROJECT_URL)"

    private val lastRequest = ConcurrentHashMap<String, Long>()
    private val locks = ConcurrentHashMap<String, Any>()

    /** One request at a time per server, with at least [minIntervalMs] between two of them. */
    fun request(url: String, minIntervalMs: Long, postBody: String? = null, contentType: String = "application/json; charset=utf-8", timeoutMs: Int = 20_000): String {
        val u = URL(url)
        require(u.protocol == "https") { "only https" }
        val lock = locks.getOrPut(u.host) { Any() }
        synchronized(lock) {
            val wait = (lastRequest[u.host] ?: 0L) + minIntervalMs - System.currentTimeMillis()
            if (wait in 1..minIntervalMs) Thread.sleep(wait)
            try {
                return fetch(u, postBody, contentType, timeoutMs)
            } finally {
                lastRequest[u.host] = System.currentTimeMillis()
            }
        }
    }

    private fun fetch(u: URL, postBody: String?, contentType: String, timeoutMs: Int): String {
        val c = u.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = timeoutMs
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("X-Client-Id", BuildConfig.APPLICATION_ID)
            c.setRequestProperty("Accept", "application/json")
            if (postBody != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", contentType)
                c.outputStream.use { it.write(postBody.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            if (code != 200) throw HttpStatusException(code)
            c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BYTES) throw IOException("answer too large")
                }
                return out.toString("UTF-8")
            }
        } finally {
            c.disconnect()
        }
    }
}
