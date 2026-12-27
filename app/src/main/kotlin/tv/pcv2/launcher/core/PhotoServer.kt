package tv.pcv2.launcher.core

import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * A one-page web server for sending a photo from a phone. It runs only while the admin
 * has the page open, and answers only to an address that contains a random code.
 */
class PhotoServer(private val html: String, private val onPhoto: (ByteArray) -> Boolean) : AutoCloseable {
    val code = "%06d".format(SecureRandom().nextInt(1_000_000))
    private val server = runCatching { ServerSocket(8080) }.getOrElse { ServerSocket(0) }
    private var wrong = 0

    val address: String? get() = localIp()?.let { "http://$it:${server.localPort}/$code" }

    init {
        thread(isDaemon = true, name = "photo") {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: continue
                runCatching { s.use(::answer) }
            }
        }
    }

    private fun answer(s: Socket) {
        s.soTimeout = 10_000
        val input = s.getInputStream().buffered()
        val request = line(input).split(" ")
        var length = 0
        for (i in 0 until 100) {
            val h = line(input)
            if (h.isEmpty()) break
            if (h.startsWith("content-length:", true)) length = h.substringAfter(':').trim().toIntOrNull() ?: -1
        }
        val method = request.getOrNull(0)
        val path = request.getOrNull(1).orEmpty()
        when {
            path != "/$code" -> {
                respond(s, "404 Not Found", "")
                if (path != "/favicon.ico" && ++wrong >= 20) close() // someone is guessing
            }
            method == "GET" -> respond(s, "200 OK", html)
            method == "POST" && length in 1..MAX_BYTES -> {
                val body = ByteArray(length)
                var n = 0
                while (n < length) n += input.read(body, n, length - n).also { if (it < 0) return }
                respond(s, if (onPhoto(body)) "200 OK" else "400 Bad Request", "")
            }
            else -> respond(s, "400 Bad Request", "")
        }
    }

    private fun line(i: InputStream): String {
        val b = StringBuilder()
        while (b.length < 8192) {
            val c = i.read()
            if (c < 0 || c == '\n'.code) break
            if (c != '\r'.code) b.append(c.toChar())
        }
        return b.toString()
    }

    private fun respond(s: Socket, status: String, body: String) {
        val bytes = body.toByteArray()
        s.getOutputStream().run {
            write(("HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
                "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n").toByteArray())
            write(bytes)
            flush()
        }
    }

    override fun close() {
        runCatching { server.close() }
    }

    companion object {
        private const val MAX_BYTES = 8 * 1024 * 1024

        fun localIp(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence().filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.asSequence() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()

        /** The phone shrinks and crops the photo itself, so little is sent. */
        fun page(title: String, choose: String, sending: String, done: String, failed: String) = """
<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1"><title>$title</title>
<style>body{margin:0;min-height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:24px;
background:#0e1116;color:#fff;font:18px system-ui}label{background:#6ea8fe;color:#0e1116;font-weight:600;padding:16px 28px;border-radius:28px}
canvas{width:200px;height:200px;border-radius:50%;background:#1b2430}input{display:none}</style>
<h2>$title</h2><canvas id=c width=384 height=384></canvas><label>$choose<input id=f type=file accept="image/*"></label><p id=m></p>
<script>f.onchange=async()=>{const i=f.files[0];if(!i)return;m.textContent="$sending";try{
const b=await new Promise((k,x)=>{const g=new Image;g.onload=()=>k(g);g.onerror=x;g.src=URL.createObjectURL(i)});
const s=Math.min(b.width,b.height);c.getContext("2d").drawImage(b,(b.width-s)/2,(b.height-s)/2,s,s,0,0,384,384);
const j=await new Promise(k=>c.toBlob(k,"image/jpeg",.88));
const r=await fetch(location.pathname,{method:"POST",body:j});m.textContent=r.ok?"$done":"$failed"}catch(e){m.textContent="$failed"}}</script>
""".trim()
    }
}
