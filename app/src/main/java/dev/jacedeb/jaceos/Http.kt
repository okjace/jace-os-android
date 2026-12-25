package dev.jacedeb.jaceos

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class JaceError(message: String, val code: String = "") : Exception(message)

/** Small HTTP helpers (blocking: call them from Dispatchers.IO). */
object Http {
    fun open(url: String, token: String? = null): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", Config.USER_AGENT)
        c.setRequestProperty("Accept", "application/json")
        if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
        return c
    }

    /** GET or form-POST to Jace; the JSON reply, or a JaceError with Jace's own message. */
    fun json(url: String, form: Map<String, String>? = null, token: String? = null): JSONObject {
        val c = open(url, token)
        try {
            if (form != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                val body = form.entries.joinToString("&") {
                    URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
                }
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = c.responseCode
            val text = (if (status >= 400) c.errorStream else c.inputStream)?.use { it.readBytes().decodeToString() } ?: ""
            if (status >= 400) {
                val err = runCatching { JSONObject(text) }.getOrNull()
                var code = err?.optString("error").orEmpty()
                val msg = err?.optString("error_description").orEmpty().ifEmpty { code.ifEmpty { "Jace said $status." } }
                if (status == 401 && code.isEmpty()) code = "invalid_token"
                throw JaceError(msg, code)
            }
            return JSONObject(text)
        } catch (e: IOException) {
            throw JaceError("Couldn't reach Jace. Check your internet connection.")
        } finally {
            c.disconnect()
        }
    }

    fun bytes(url: String, max: Int = 5 * 1024 * 1024): ByteArray? = try {
        val c = open(url)
        try {
            if (c.responseCode >= 400) null else c.inputStream.use { it.readNBytes(max) }
        } finally {
            c.disconnect()
        }
    } catch (e: IOException) {
        null
    }
}
