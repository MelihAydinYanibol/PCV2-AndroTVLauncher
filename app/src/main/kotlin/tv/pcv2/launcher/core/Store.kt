package tv.pcv2.launcher.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Everything that is saved on the TV. Used from the main thread only. */
class Store(context: Context) {
    private val config: SharedPreferences = context.getSharedPreferences("config", Context.MODE_PRIVATE)
    private val usagePrefs: SharedPreferences = context.getSharedPreferences("usage", Context.MODE_PRIVATE)

    // ---- users
    var users: List<User> = loadUsers()
        private set

    private fun loadUsers(): List<User> {
        val a = JSONArray(config.getString("users", "[]"))
        return (0 until a.length()).map { User.fromJson(a.getJSONObject(it)) }
    }

    fun user(id: String) = users.find { it.id == id }

    fun save(user: User) {
        users = if (users.any { it.id == user.id }) users.map { if (it.id == user.id) user else it } else users + user
        persistUsers()
    }

    fun delete(id: String) {
        users = users.filter { it.id != id }
        usage.remove(id)
        server.remove(id)
        clearFailures(id)
        persistUsers()
        persistUsage()
    }

    private fun persistUsers() =
        config.edit().putString("users", JSONArray(users.map { it.toJson() }).toString()).apply()

    // ---- settings
    var adminPin: String
        get() = config.getString("adminPin", "")!!
        set(v) = config.edit().putString("adminPin", v).apply()
    var serverUrl: String
        get() = config.getString("url", "")!!
        set(v) = config.edit().putString("url", v).apply()
    var token: String
        get() = config.getString("token", "")!!
        set(v) = config.edit().putString("token", v).apply()
    var deviceName: String
        get() = config.getString("device", "tv")!!
        set(v) = config.edit().putString("device", v).apply()
    /** Go back to this launcher whenever the TV's own home screen appears. */
    var replaceHome: Boolean
        get() = config.getBoolean("replaceHome", true)
        set(v) = config.edit().putBoolean("replaceHome", v).apply()

    /** Sign out after this long on the home screen without a key press. 0 = never. */
    var idleMinutes: Int
        get() = config.getInt("idleMinutes", 10)
        set(v) = config.edit().putInt("idleMinutes", v).apply()

    var autoUpdate: Boolean
        get() = config.getBoolean("autoUpdate", true)
        set(v) = config.edit().putBoolean("autoUpdate", v).apply()

    /** false = the flat Classic look. */
    var modernLook: Boolean
        get() = config.getBoolean("modernLook", true)
        set(v) = config.edit().putBoolean("modernLook", v).apply()

    // ---- wrong PINs ("admin" or a user id)
    fun failures(id: String) = config.getInt("fail_$id", 0)
    fun lockedUntil(id: String) = config.getLong("lock_$id", 0)
    fun recordFailure(id: String) {
        val n = failures(id) + 1
        val wait = Pin.lockoutMillis(n)
        config.edit().putInt("fail_$id", n)
            .putLong("lock_$id", if (wait > 0) System.currentTimeMillis() + wait else 0).commit()
    }
    fun clearFailures(id: String) = config.edit().remove("fail_$id").remove("lock_$id").apply()

    // ---- the day usage is booked on
    /**
     * Today's date, never earlier than one already seen: a TV without a clock battery
     * starts at an old date when it has no network, which would reset the day's usage.
     */
    fun today(): String {
        val real = LocalDate.now().toString()
        val seen = config.getString("lastDay", "")!!
        if (real > seen) config.edit().putString("lastDay", real).apply()
        return maxOf(real, seen)
    }

    /** The clock is known to be right (PCV2 agrees, or an admin is here). */
    fun trustClock() {
        val real = LocalDate.now().toString()
        if (config.getString("lastDay", "") != real) config.edit().putString("lastDay", real).apply()
    }

    // ---- usage: user -> day -> app -> seconds
    private val usage = HashMap<String, HashMap<String, HashMap<String, Long>>>()
    private val sent = HashMap<String, Long>() // "user/day" -> OVERALL last accepted by PCV2
    private val server = HashMap<String, ServerState>()

    init {
        val u = JSONObject(usagePrefs.getString("usage", "{}")!!)
        for (id in u.keys()) for (day in u.getJSONObject(id).keys()) {
            usage.getOrPut(id) { HashMap() }[day] = HashMap(u.getJSONObject(id).getJSONObject(day).toLongs())
        }
        sent.putAll(JSONObject(usagePrefs.getString("sent", "{}")!!).toLongs())
        val s = JSONObject(usagePrefs.getString("server", "{}")!!)
        for (id in s.keys()) runCatching { server[id] = ServerState.fromJson(s.getJSONObject(id)) }
    }

    fun used(id: String, day: String, app: String = OVERALL): Long = usage[id]?.get(day)?.get(app) ?: 0

    fun addUsage(id: String, day: String, app: String?, seconds: Long) {
        val m = usage.getOrPut(id) { HashMap() }.getOrPut(day) { HashMap() }
        m[OVERALL] = (m[OVERALL] ?: 0) + seconds
        if (app != null) m[app] = (m[app] ?: 0) + seconds
    }

    /** Days PCV2 has not fully received yet; today is always included. */
    fun unsent(id: String, today: String): Map<String, Map<String, Long>> {
        val days = usage[id].orEmpty().filter { (day, m) -> day == today || sent["$id/$day"] != m[OVERALL] }
            .mapValues { HashMap(it.value) }
        return if (today in days) days else days + (today to hashMapOf(OVERALL to 0L))
    }

    fun hasUnsent(id: String) = usage[id].orEmpty().any { (day, m) -> sent["$id/$day"] != m[OVERALL] }

    fun markSent(id: String, days: Map<String, Map<String, Long>>, state: ServerState) {
        for ((day, m) in days) sent["$id/$day"] = m[OVERALL] ?: 0
        server[id] = state
        persistUsage()
    }

    fun serverState(id: String): ServerState? = server[id]

    fun persistUsage() {
        val oldest = LocalDate.now().minusDays(30).toString()
        usage.values.forEach { days -> days.keys.removeAll { it < oldest } }
        sent.keys.removeAll { it.substringAfterLast('/') < oldest }
        val u = JSONObject()
        for ((id, days) in usage) u.put(id, JSONObject().also { o -> days.forEach { (d, m) -> o.put(d, JSONObject(m as Map<*, *>)) } })
        val s = JSONObject()
        for ((id, st) in server) s.put(id, st.toJson())
        usagePrefs.edit().putString("usage", u.toString())
            .putString("sent", JSONObject(sent as Map<*, *>).toString())
            .putString("server", s.toString()).apply()
    }
}
