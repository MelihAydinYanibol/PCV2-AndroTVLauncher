package tv.pcv2.launcher.core

import org.json.JSONArray
import org.json.JSONObject

const val OVERALL = "OVERALL"
const val UNLIMITED = -1

data class User(
    val id: String,
    val name: String,
    val color: Int,
    /** "" = signs in without a PIN. */
    val pinHash: String,
    val kid: Boolean,
    /** The name PCV2 knows this person by. Only used for kids. */
    val pcv2User: String = "",
    /** Daily minutes used whenever PCV2 has given no answer for today. [UNLIMITED] = no limit. */
    val offlineMinutes: Int = 120,
    /** Packages a kid may open. Ignored for adults. */
    val allowedApps: Set<String> = emptySet(),
    /** Packages in the top row of the home screen. */
    val pinned: Set<String> = emptySet(),
    /** Profile picture, see [Avatars]. */
    val avatar: String = "",
    /** At least one phone can sign this user in with a passkey. */
    val phone: Boolean = false,
    // What each user sets for themselves
    val sounds: Boolean = true,
    /** "tr", "en", or "" for the TV's language. */
    val language: String = "",
    /** Packages this user doesn't want to see. */
    val hidden: Set<String> = emptySet(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("color", color).put("pin", pinHash).put("kid", kid)
        .put("pcv2", pcv2User).put("offline", offlineMinutes)
        .put("apps", JSONArray(allowedApps)).put("fav", JSONArray(pinned)).put("avatar", avatar).put("phone", phone)
        .put("sounds", sounds).put("lang", language).put("hidden", JSONArray(hidden))

    companion object {
        fun fromJson(o: JSONObject) = User(
            id = o.getString("id"),
            name = o.getString("name"),
            color = o.getInt("color"),
            pinHash = o.getString("pin"),
            // Missing flag: treat as supervised rather than silently unrestricted
            kid = o.optBoolean("kid", true),
            pcv2User = o.optString("pcv2"),
            offlineMinutes = o.optInt("offline", 120),
            allowedApps = o.optJSONArray("apps").toStrings(),
            pinned = o.optJSONArray("fav").toStrings(),
            avatar = o.optString("avatar"),
            phone = o.optBoolean("phone"),
            sounds = o.optBoolean("sounds", true),
            language = o.optString("lang"),
            hidden = o.optJSONArray("hidden").toStrings(),
        )
    }
}

private fun JSONArray?.toStrings(): Set<String> =
    if (this == null) emptySet() else (0 until length()).mapTo(LinkedHashSet()) { getString(it) }
