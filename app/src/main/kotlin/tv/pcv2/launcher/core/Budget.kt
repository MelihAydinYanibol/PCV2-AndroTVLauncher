package tv.pcv2.launcher.core

import org.json.JSONObject

/** PCV2's last answer for one kid, plus how much had been used when it was given. */
data class ServerState(
    val day: String,
    val allowed: Boolean,
    /** Seconds left at the time of the answer; null = unlimited. */
    val remaining: Long?,
    val usedAt: Long,
    val reason: String,
    val message: String,
    /** Unix seconds until which a block holds even without a connection (night lockdown). */
    val blockedUntil: Long?,
    /** Seconds left per package at the time of the answer. */
    val apps: Map<String, Long>,
    val appsUsedAt: Map<String, Long>,
    /** Unix seconds when the next night lockdown starts. */
    val locksAt: Long? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("day", day).put("allowed", allowed).put("remaining", remaining ?: JSONObject.NULL)
        .put("usedAt", usedAt).put("reason", reason).put("message", message)
        .put("until", blockedUntil ?: JSONObject.NULL)
        .put("apps", JSONObject(apps)).put("appsUsedAt", JSONObject(appsUsedAt)).put("locksAt", locksAt ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject) = ServerState(
            o.getString("day"), o.getBoolean("allowed"), o.longOrNull("remaining"), o.getLong("usedAt"),
            o.optString("reason"), o.optString("message"), o.longOrNull("until"),
            o.optJSONObject("apps").toLongs(), o.optJSONObject("appsUsedAt").toLongs(), o.longOrNull("locksAt"),
        )

        /** Parses the `data` object of a /api/tv/sync answer. Throws if it is malformed. */
        fun fromReply(data: JSONObject, day: String, sent: Map<String, Long>): ServerState {
            val apps = data.optJSONObject("apps")
            val limits = HashMap<String, Long>()
            apps?.keys()?.forEach { pkg ->
                apps.optJSONObject(pkg)?.longOrNull("remaining_seconds")?.let { limits[pkg] = it }
            }
            return ServerState(
                day = day,
                allowed = data.getBoolean("allowed"),
                remaining = data.longOrNull("remaining_seconds"),
                usedAt = sent[OVERALL] ?: 0,
                reason = if (data.isNull("reason")) "" else data.optString("reason"),
                message = if (data.isNull("message")) "" else data.optString("message"),
                blockedUntil = data.longOrNull("blocked_until"),
                apps = limits,
                appsUsedAt = limits.keys.associateWith { sent[it] ?: 0L },
                locksAt = data.longOrNull("locks_at"),
            )
        }
    }
}

fun JSONObject.longOrNull(key: String): Long? = if (!has(key) || isNull(key)) null else getLong(key)
fun JSONObject?.toLongs(): Map<String, Long> =
    if (this == null) emptyMap() else keys().asSequence().associateWith { getLong(it) }

/** [remaining] null = unlimited. [fromServer] false = the offline limit is in charge. */
data class Verdict(
    val allowed: Boolean,
    val remaining: Long?,
    val reason: String,
    val message: String,
    val fromServer: Boolean,
)

object Budget {
    /**
     * Today's answer from PCV2 is counted down locally, so it keeps working if the
     * connection drops. With no answer for today the kid's offline limit applies.
     */
    fun verdict(day: String, nowSec: Long, used: Long, server: ServerState?, offlineMinutes: Int): Verdict {
        if (server != null && !server.allowed) {
            val until = server.blockedUntil
            val holds = if (until != null) nowSec < until else server.day == day
            if (holds) return Verdict(false, 0, server.reason, server.message, true)
        }
        if (server != null && server.allowed && server.day == day) {
            // Bedtime comes closer even while no app is open
            val toLock = server.locksAt?.let { it - nowSec }
            if (toLock != null && toLock <= 0) return Verdict(false, 0, "lockdown", server.message, true)
            val budget = server.remaining?.let { maxOf(0, it - maxOf(0, used - server.usedAt)) }
            val left = if (budget != null && toLock != null) minOf(budget, toLock) else budget ?: toLock
            return Verdict(left == null || left > 0, left, if (left == 0L) "limit" else server.reason, server.message, true)
        }
        if (offlineMinutes < 0) return Verdict(true, null, "", "", false)
        val left = maxOf(0, offlineMinutes * 60L - used)
        return Verdict(left > 0, left, if (left > 0) "" else "offline_limit", "", false)
    }

    /** Seconds left for one app, or null if it has no limit of its own. */
    fun appRemaining(day: String, pkg: String, used: Long, server: ServerState?): Long? {
        if (server == null || server.day != day) return null
        val left = server.apps[pkg] ?: return null
        return maxOf(0, left - maxOf(0, used - (server.appsUsedAt[pkg] ?: 0)))
    }
}
