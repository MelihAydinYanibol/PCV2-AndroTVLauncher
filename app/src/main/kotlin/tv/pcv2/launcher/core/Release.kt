package tv.pcv2.launcher.core

import org.json.JSONObject

/** The newest release on GitHub. */
class Release(val version: String, val apkUrl: String, val sha256: String) {
    companion object {
        /** From GitHub's "latest release" answer, or null if it holds no usable APK. */
        fun parse(o: JSONObject): Release? {
            val assets = o.optJSONArray("assets") ?: return null
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.optString("name").endsWith(".apk") } ?: return null
            val url = apk.optString("browser_download_url")
            val digest = apk.optString("digest")
            if (!url.startsWith("https://") || !digest.startsWith("sha256:")) return null
            return Release(o.optString("tag_name").removePrefix("v"), url, digest.removePrefix("sha256:").lowercase())
        }

        /** "1.10.0" is newer than "1.9.2". Anything that isn't a plain version is never newer. */
        fun isNewer(candidate: String, installed: String): Boolean {
            fun parts(v: String) = v.split('.').map { it.toIntOrNull() }.takeIf { null !in it }?.filterNotNull()
            val a = parts(candidate) ?: return false
            val b = parts(installed) ?: return false
            for (i in 0 until maxOf(a.size, b.size)) {
                val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
                if (d != 0) return d > 0
            }
            return false
        }
    }
}
