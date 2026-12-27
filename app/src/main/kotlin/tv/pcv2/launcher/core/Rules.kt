package tv.pcv2.launcher.core

sealed interface Who {
    data object Nobody : Who
    data object Admin : Who
    data class Member(val user: User) : Who
}

enum class Decision { ALLOW, NOBODY, STOCK_HOME, TIME_UP, APP_NOT_ALLOWED, APP_TIME_UP }

/** Decides whether the app in front may stay there. Anything unknown is refused for kids. */
object Rules {
    const val SELF = "tv.pcv2.launcher"
    val SETTINGS = setOf("com.android.tv.settings", "com.android.settings")
    private val SYSTEM = setOf(
        SELF, "android", "com.android.systemui",
        "com.android.permissioncontroller", "com.google.android.permissioncontroller",
    )

    /** Google Assistant and its search page. Apps it opens are still checked. */
    val ASSISTANT = setOf("com.google.android.katniss", "com.google.android.googlequicksearchbox")

    /** Shown on top of what the user is really doing, so it isn't "the app in front". */
    fun isOverlay(pkg: String) = pkg in ASSISTANT || (pkg in SYSTEM && pkg != SELF)

    fun decide(
        who: Who,
        pkg: String,
        keyboards: Set<String>,
        stockHomes: Set<String>,
        timeAllowed: Boolean,
        appRemaining: Long?,
    ): Decision = when {
        pkg in SYSTEM || pkg in keyboards -> Decision.ALLOW
        who is Who.Nobody -> Decision.NOBODY
        who is Who.Admin -> Decision.ALLOW
        who is Who.Member && who.user.kid -> when {
            !timeAllowed -> Decision.TIME_UP
            pkg in stockHomes -> Decision.STOCK_HOME
            pkg in ASSISTANT -> Decision.ALLOW
            pkg in SETTINGS || pkg !in who.user.allowedApps -> Decision.APP_NOT_ALLOWED
            appRemaining != null && appRemaining <= 0 -> Decision.APP_TIME_UP
            else -> Decision.ALLOW
        }
        pkg in stockHomes -> Decision.STOCK_HOME
        else -> Decision.ALLOW
    }
}
