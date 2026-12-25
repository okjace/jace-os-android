package dev.jacedeb.jaceos

import android.content.Context
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.coroutines.coroutineContext

/** Who's signed in (no token). */
data class JaceUser(
    val sub: String,
    val username: String,
    val name: String,
    val email: String?,
    val picture: String?,
) {
    companion object {
        fun from(j: JSONObject) = JaceUser(
            sub = j.optString("sub").ifEmpty { j.optString("id") },
            username = j.optString("username"),
            name = j.optString("name").ifEmpty { j.optString("username") },
            email = j.optString("email").ifEmpty { null },
            picture = j.optString("picture").takeIf { it.isNotEmpty() && it != "null" },
        )
    }
}

/**
 * Your Jace account on this phone ("Sign in with Jace"), the same account system as the
 * Jace OS desktop (jaceos/account.py): OAuth 2.0 with PKCE, so the app has no secret to leak.
 *
 * Signing in opens Jace's sign-in page in a Custom Tab (your browser, so if you're signed in
 * to Jace there already it's one tap). Jace sends you back to a tiny server in this app on
 * 127.0.0.1 with a code, which is swapped for an access token. The token is kept encrypted
 * with a key in the Android Keystore (SecureStore); your name and picture in plain prefs.
 */
class Account(context: Context) {
    private val prefs = context.getSharedPreferences("account", Context.MODE_PRIVATE)
    private val secure = SecureStore(context)
    private val avatarFile = File(context.filesDir, "avatar")

    val user: JaceUser?
        get() {
            val raw = prefs.getString("user", null) ?: return null
            if (token() == null) return null
            val expires = prefs.getLong("expires_at", 0)
            if (expires != 0L && expires < System.currentTimeMillis()) return null
            return runCatching { JaceUser.from(JSONObject(raw)) }.getOrNull()
        }

    val avatar: ByteArray? get() = avatarFile.takeIf { it.exists() }?.readBytes()

    private fun token(): String? = secure.get("access_token")

    /** A sign-in in progress: open [url] in a browser, then call [finish]. */
    class Pending internal constructor(val url: String, internal val state: String, internal val verifier: String)

    fun begin(): Pending {
        val state = random(24)
        val verifier = random(64)
        val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val url = Uri.parse("${Config.JACE_URL}/oauth/authorize").buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", Config.CLIENT_ID)
            .appendQueryParameter("redirect_uri", Config.REDIRECT_URI)
            .appendQueryParameter("scope", Config.SCOPE)
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .build().toString()
        return Pending(url, state, verifier)
    }

    /** Opens the loopback server. Call before showing the sign-in page, so nothing is missed. */
    fun listen(): ServerSocket = try {
        ServerSocket(Config.REDIRECT_PORT, 4, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 1000 }
    } catch (e: Exception) {
        throw JaceError("Another sign-in is already open. Finish or close it first.")
    }

    /**
     * Waits for Jace to come back to the loopback server (up to 5 minutes, or until the coroutine
     * is cancelled), swaps the code for a token, reads your profile and remembers the account.
     */
    suspend fun finish(pending: Pending, server: ServerSocket): JaceUser = withContext(Dispatchers.IO) {
        val code = server.use { waitForCode(it, pending.state) }
        val token = Http.json(
            "${Config.JACE_URL}/api/oauth/token",
            form = mapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to Config.REDIRECT_URI,
                "client_id" to Config.CLIENT_ID,
                "code_verifier" to pending.verifier,
            ),
        )
        val access = token.optString("access_token").ifEmpty { throw JaceError("Jace didn't send back a sign-in token.") }
        val info = Http.json("${Config.JACE_URL}/api/oauth/userinfo", token = access)
        if (info.optBoolean("banned")) throw JaceError("This Jace account is banned.", "account_banned")
        val expiresIn = token.optLong("expires_in", 0)
        secure.put("access_token", access)
        prefs.edit()
            .putString("user", info.toString())
            .putLong("expires_at", if (expiresIn > 0) System.currentTimeMillis() + expiresIn * 1000 else 0)
            .putLong("signed_in_at", System.currentTimeMillis())
            .apply()
        saveAvatar(info.optString("picture"))
        JaceUser.from(info)
    }

    private suspend fun waitForCode(server: ServerSocket, state: String): String {
        val deadline = System.currentTimeMillis() + 5 * 60_000
        while (System.currentTimeMillis() < deadline) {
            coroutineContext.ensureActive()
            val socket = try {
                server.accept()
            } catch (e: SocketTimeoutException) {
                continue
            }
            socket.use { s ->
                s.soTimeout = 5000
                val line = runCatching { s.getInputStream().bufferedReader().readLine() }.getOrNull().orEmpty()
                // "GET /callback?code=…&state=… HTTP/1.1"
                val path = line.split(" ").getOrNull(1).orEmpty()
                if (!path.startsWith("/callback")) {
                    respond(s, 404, null, "Not found")
                    return@use
                }
                val q = query(path.substringAfter('?', ""))
                val result: Result<String> = when {
                    q["state"] != state -> Result.failure(JaceError("The sign-in didn't match. Please try again."))
                    q["error"] != null -> Result.failure(JaceError(q["error_description"] ?: q["error"]!!, q["error"]!!))
                    q["code"].isNullOrEmpty() -> Result.failure(JaceError("Jace didn't send back a sign-in code."))
                    else -> Result.success(q["code"]!!)
                }
                // Straight back to the app (which closes the browser tab); the page is the fallback.
                respond(s, 302, Config.RETURN_URI + if (result.isSuccess) "?ok=1" else "?ok=0", page(result))
                return result.getOrThrow()
            }
        }
        throw JaceError("Sign-in timed out.", "timeout")
    }

    private fun respond(s: java.net.Socket, status: Int, location: String?, body: String) {
        val bytes = body.toByteArray()
        val head = buildString {
            append("HTTP/1.1 $status ${if (status == 302) "Found" else if (status == 404) "Not Found" else "OK"}\r\n")
            if (location != null) append("Location: $location\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        runCatching {
            s.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
        }
    }

    private fun page(result: Result<String>): String {
        val ok = result.isSuccess
        val msg = if (ok) "You can go back to Jace OS." else (result.exceptionOrNull()?.message ?: "").html()
        return "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'>" +
            "<title>Jace OS</title><body style='font-family:sans-serif;background:#0f1114;color:#eceef1;" +
            "display:grid;place-items:center;height:100vh;margin:0'><div style='text-align:center;padding:24px'>" +
            "<h1 style='color:#3ddc84'>${if (ok) "Signed in" else "Not signed in"}</h1><p>$msg</p>" +
            "<p><a href='${Config.RETURN_URI}' style='display:inline-block;margin-top:12px;padding:14px 24px;" +
            "border-radius:999px;background:#3ddc84;color:#0b130e;font-weight:700;text-decoration:none'>" +
            "Back to Jace OS</a></p></div>"
    }

    /** Re-reads your profile (name, picture). Signs you out if the sign-in was revoked or banned. */
    suspend fun refresh(): JaceUser? = withContext(Dispatchers.IO) {
        val token = token() ?: return@withContext null
        try {
            val info = Http.json("${Config.JACE_URL}/api/oauth/userinfo", token = token)
            if (info.optBoolean("banned")) {
                signOut()
                return@withContext null
            }
            prefs.edit().putString("user", info.toString()).apply()
            saveAvatar(info.optString("picture"))
        } catch (e: JaceError) {
            if (e.code == "invalid_token" || e.code == "account_banned") signOut()
        }
        user
    }

    fun signOut() {
        secure.put("access_token", null)
        prefs.edit().clear().apply()
        avatarFile.delete()
    }

    private fun saveAvatar(url: String?) {
        if (url.isNullOrEmpty() || url == "null") {
            avatarFile.delete()
            return
        }
        Http.bytes(url)?.let { avatarFile.writeBytes(it) }
    }

    private companion object {
        val rng = SecureRandom()
        fun random(bytes: Int) = b64(ByteArray(bytes).also { rng.nextBytes(it) })
        fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        fun query(q: String): Map<String, String> = q.split("&").filter { it.isNotEmpty() }.associate {
            URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
        }
        fun String.html() = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;")
    }
}
