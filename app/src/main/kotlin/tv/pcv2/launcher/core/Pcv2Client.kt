package tv.pcv2.launcher.core

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class Link { NOT_SET, OK, OFFLINE, BAD_TOKEN, NO_TV_API, ERROR }

/** Talks to the PCV2 server (secondary_api.py). The contract is in docs/TV_API.md. Blocking. */
class Pcv2Client(url: String, private val token: String) {
    private val base = normalize(url)

    class Reply(val link: Link, val data: JSONObject?)

    fun status(): Reply = call("GET", "/api/tv/status", null)

    fun sync(body: JSONObject): Reply = call("POST", "/api/tv/sync", body)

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
