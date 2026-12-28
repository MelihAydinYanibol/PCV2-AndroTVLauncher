package tv.pcv2.launcher

import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.Decoder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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
        assertEquals(Decision.ALLOW, rule(w, "com.google.android.katniss"))
        assertEquals(Decision.TIME_UP, rule(w, "com.google.android.katniss", time = false))
        assertEquals(Decision.NOBODY, rule(Who.Nobody, "com.google.android.katniss"))
    }

    @Test fun `bedtime comes even while no app is open`() {
        val s = reply("""{"allowed":true,"remaining_seconds":3600,"locks_at":5000}""")
        assertEquals(s, ServerState.fromJson(JSONObject(s.toJson().toString())))
        assertEquals(3600L, Budget.verdict(day, 1000, 0, s, 0).remaining)
        assertEquals(1000L, Budget.verdict(day, 4000, 0, s, 0).remaining)
        val late = Budget.verdict(day, 5000, 0, s, 0)
        assertEquals(listOf(false, "lockdown"), listOf(late.allowed, late.reason))
        val unlimited = reply("""{"allowed":true,"remaining_seconds":null,"locks_at":5000}""")
        assertEquals(4000L, Budget.verdict(day, 1000, 0, unlimited, 0).remaining)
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

    @Test fun `qr codes can be read back`() {
        // Every length, so every version and block layout is covered
        for (n in 1..213) {
            val text = ("https://pcv2.example.com/tv/pass/" + "aZ09-_".repeat(40)).take(n)
            val qr = Qr.encode(text)
            val bits = BitMatrix(qr.size)
            for (y in qr.indices) for (x in qr.indices) if (qr[y][x]) bits.set(x, y)
            assertEquals(text, Decoder().decode(bits).text)
        }
        assertThrows(IllegalArgumentException::class.java) { Qr.encode("x".repeat(214)) }
    }

    @Test fun `newer versions`() {
        assertTrue(Release.isNewer("1.10.0", "1.9.2"))
        assertTrue(Release.isNewer("2.0", "1.9.9"))
        for ((a, b) in listOf("1.1.0" to "1.1.0", "1.1" to "1.1.0", "1.0.9" to "1.1.0", "nightly" to "1.0.0", "" to "1.0.0")) {
            assertFalse(Release.isNewer(a, b))
        }
    }

    @Test fun `github release`() {
        fun json(url: String, digest: String) = JSONObject("""{"tag_name":"v1.2.0","assets":[{"name":"notes.txt"},
            {"name":"PCV2-TV.apk","browser_download_url":"$url","digest":"$digest"}]}""")
        val r = Release.parse(json("https://github.com/x.apk", "sha256:AB"))!!
        assertEquals(listOf("1.2.0", "https://github.com/x.apk", "ab"), listOf(r.version, r.apkUrl, r.sha256))
        assertNull(Release.parse(json("http://github.com/x.apk", "sha256:ab")))
        assertNull(Release.parse(json("https://github.com/x.apk", "")))
        assertNull(Release.parse(JSONObject("""{"tag_name":"v1.2.0","assets":[]}""")))
    }

    @Test fun `own settings are saved, and older users get the defaults`() {
        val u = User("1", "A", 0, "", kid = true, sounds = false, language = "tr", hidden = setOf("a", "b"))
        assertEquals(u, User.fromJson(JSONObject(u.toJson().toString())))
        val old = User.fromJson(JSONObject("""{"id":"1","name":"A","color":0,"pin":"x:y","kid":false}"""))
        assertTrue(old.sounds && old.language.isEmpty() && old.hidden.isEmpty() && old.pinHash.isNotEmpty())
    }

    @Test fun `a user without a pin can't be signed in with an empty one`() {
        assertFalse(Pin.matches("", ""))
    }

    @Test fun `sounds are short, quiet and end in silence`() {
        for (s in listOf(Tones.click(), Tones.open())) {
            assertTrue(s.size <= Tones.RATE / 2)
            assertTrue(s.maxOf { kotlin.math.abs(it.toInt()) } in 1500..7000)
            assertEquals(0, s.first().toInt())
            assertEquals(0, s.last().toInt())
        }
    }
}
