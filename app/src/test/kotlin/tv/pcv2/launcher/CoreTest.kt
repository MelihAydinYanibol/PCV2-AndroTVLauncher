package tv.pcv2.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.pcv2.launcher.core.*

class CoreTest {
    private val day = "2026-12-27"

    private fun reply(json: String, used: Long = 0, app: Long = 0) =
        ServerState.fromReply(JSONObject(json), day, mapOf(OVERALL to used, "yt" to app))

    @Test fun `pin round trip`() {
        val h = Pin.hash("1234")
        assertTrue(Pin.matches("1234", h))
        assertFalse(Pin.matches("1235", h))
        assertFalse(Pin.matches("1234", ""))
        assertFalse(h.contains("1234"))
    }

    @Test fun `lockout doubles and is capped`() {
        assertEquals(0, Pin.lockoutMillis(4))
        assertEquals(30_000, Pin.lockoutMillis(5))
        assertEquals(60_000, Pin.lockoutMillis(6))
        assertEquals(900_000, Pin.lockoutMillis(60))
    }

    @Test fun `server answer counts down locally`() {
        val s = reply("""{"allowed":true,"remaining_seconds":600}""", used = 100)
        assertEquals(600L, Budget.verdict(day, 0, 100, s, 0).remaining)
        assertEquals(500L, Budget.verdict(day, 0, 200, s, 0).remaining)
        val end = Budget.verdict(day, 0, 700, s, 0)
        assertFalse(end.allowed)
        assertEquals("limit", end.reason)
    }

    @Test fun `null remaining is unlimited`() {
        val v = Budget.verdict(day, 0, 99999, reply("""{"allowed":true,"remaining_seconds":null}"""), 0)
        assertTrue(v.allowed)
        assertNull(v.remaining)
    }

    @Test fun `yesterday's answer is not reused`() {
        val s = reply("""{"allowed":true,"remaining_seconds":null}""")
        val v = Budget.verdict("2026-12-28", 0, 60, s, 1)
        assertFalse(v.allowed)
        assertFalse(v.fromServer)
    }

    @Test fun `lockdown holds past midnight and then ends`() {
        val s = reply("""{"allowed":false,"reason":"lockdown","blocked_until":1000}""")
        assertFalse(Budget.verdict("2026-12-28", 999, 0, s, 60).allowed)
        assertTrue(Budget.verdict("2026-12-28", 1000, 0, s, 60).allowed)
    }

    @Test fun `offline limit`() {
        assertEquals(1800L, Budget.verdict(day, 0, 1800, null, 60).remaining)
        assertFalse(Budget.verdict(day, 0, 3600, null, 60).allowed)
        assertFalse(Budget.verdict(day, 0, 0, null, 0).allowed)
        assertNull(Budget.verdict(day, 0, 5, null, UNLIMITED).remaining)
    }

    @Test fun `per app limit`() {
        val s = reply("""{"allowed":true,"remaining_seconds":600,"apps":{"yt":{"remaining_seconds":60}}}""", app = 10)
        assertEquals(20L, Budget.appRemaining(day, "yt", 50, s))
        assertEquals(0L, Budget.appRemaining(day, "yt", 500, s))
        assertNull(Budget.appRemaining(day, "other", 500, s))
    }

    @Test fun `state survives saving`() {
        val s = reply("""{"allowed":true,"remaining_seconds":600,"apps":{"yt":{"remaining_seconds":60}}}""", 5, 3)
        assertEquals(s, ServerState.fromJson(JSONObject(s.toJson().toString())))
    }

    @Test(expected = org.json.JSONException::class) fun `reply without allowed is refused`() {
        reply("""{"remaining_seconds":600}""")
    }

    private val kid = User("k", "Kid", 0, "", true, allowedApps = setOf("yt", "com.android.tv.settings"))
    private fun rule(who: Who, pkg: String, time: Boolean = true, app: Long? = null) =
        Rules.decide(who, pkg, setOf("kb"), setOf("stock"), time, app)

    @Test fun `nobody signed in means nothing opens`() {
        assertEquals(Decision.NOBODY, rule(Who.Nobody, "yt"))
        assertEquals(Decision.NOBODY, rule(Who.Nobody, "stock"))
        assertEquals(Decision.ALLOW, rule(Who.Nobody, Rules.SELF))
        assertEquals(Decision.ALLOW, rule(Who.Nobody, "kb"))
    }

    @Test fun `kid rules`() {
        val w = Who.Member(kid)
        assertEquals(Decision.ALLOW, rule(w, "yt"))
        assertEquals(Decision.TIME_UP, rule(w, "yt", time = false))
        assertEquals(Decision.APP_TIME_UP, rule(w, "yt", app = 0))
        assertEquals(Decision.APP_NOT_ALLOWED, rule(w, "other"))
        assertEquals(Decision.APP_NOT_ALLOWED, rule(w, "com.android.tv.settings")) // even if ticked
        assertEquals(Decision.STOCK_HOME, rule(w, "stock"))
    }

    @Test fun `adult and admin rules`() {
        val adult = Who.Member(kid.copy(kid = false))
        assertEquals(Decision.ALLOW, rule(adult, "other", time = false))
        assertEquals(Decision.STOCK_HOME, rule(adult, "stock"))
        assertEquals(Decision.ALLOW, rule(Who.Admin, "com.android.tv.settings"))
    }

    @Test fun `user json round trip`() {
        assertEquals(kid, User.fromJson(JSONObject(kid.toJson().toString())))
    }

    @Test fun `url clean up`() {
        assertEquals("http://10.0.0.2:5035", Pcv2Client.normalize(" 10.0.0.2:5035/ "))
        assertEquals("https://pcv2.example.com", Pcv2Client.normalize("https://pcv2.example.com/api/"))
        assertEquals("", Pcv2Client.normalize(" "))
    }
}
