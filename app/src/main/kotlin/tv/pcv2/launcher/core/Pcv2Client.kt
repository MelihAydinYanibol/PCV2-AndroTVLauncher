package tv.pcv2.launcher.core

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class Link { NOT_SET, OK, OFFLINE, BAD_TOKEN, NO_TV_API, NO_PASSKEYS, ERROR }

/** Talks to the PCV2 server (secondary_api.py). The contract is in docs/TV_API.md. Blocking. */
class Pcv2Client(url: String, private val token: String) {
    private val base = normalize(url)

    class Reply(val link: Link, val data: JSONObject?)

    fun status(): Reply = call("GET", "/api/tv/status", null)

    fun sync(body: JSONObject): Reply = call("POST", "/api/tv/sync", body)

    /** Who is signed in on this TV. Older servers don't know this; the answer doesn't matter. */
    fun presence(body: JSONObject): Reply = call("POST", "/api/tv/presence", body)

    // ---- sign-in with a phone

    /** A code that sets up a phone for [register], or signs in whoever approves it. */
    fun requestPasskey(register: User?, device: String): Reply {
        val body = JSONObject().put("kind", if (register == null) "login" else "register").put("device", device)
        if (register != null) body.put("user_id", register.id).put("name", register.name)
        return call("POST", "/api/tv/passkey/requests", body)
    }

    fun pollPasskey(id: String): Reply = call("GET", "/api/tv/passkey/requests/$id", null)

    fun cancelPasskey(id: String): Reply = call("DELETE", "/api/tv/passkey/requests/$id", null)

    /** Removes all phones of a user. */
    fun forgetPasskeys(userId: String): Reply = call("DELETE", "/api/tv/passkey/users/$userId", null)

    private fun call(method: String, path: String, body: JSONObject?): Reply {
        if (base.isEmpty()) return Reply(Link.NOT_SET, null)
        var c: HttpURLConnection? = null
        return try {
            c = (URL(base + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 5000
                readTimeout = 8000
                // The token must never follow a redirect to somewhere else
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
                if (token.isNotEmpty()) setRequestProperty("Authorization", "Bearer $token")
            }
            if (body != null) {
                val bytes = body.toString().toByteArray()
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            when (val code = c.responseCode) {
                200 -> {
                    val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                    val data = json.optJSONObject("data")
                    if (json.optString("status") == "success" && data != null) Reply(Link.OK, data) else Reply(Link.ERROR, null)
                }
                401, 403 -> Reply(Link.BAD_TOKEN, null)
                404, 405 -> Reply(Link.NO_TV_API, null)
                409 -> Reply(Link.NO_PASSKEYS, null)
                502, 503, 504 -> Reply(Link.OFFLINE, null)
                else -> Reply(if (code in 300..399) Link.BAD_TOKEN else Link.ERROR, null)
            }
        } catch (e: IOException) {
            Reply(Link.OFFLINE, null)
        } catch (e: Exception) { // malformed URL or JSON
            Reply(Link.ERROR, null)
        } finally {
            c?.disconnect()
        }
    }

    companion object {
        fun normalize(url: String): String {
            val u = url.trim().trimEnd('/').removeSuffix("/api")
            return when {
                u.isEmpty() -> ""
                u.startsWith("http://", true) || u.startsWith("https://", true) -> u
                else -> "http://$u"
            }
        }
    }
}
