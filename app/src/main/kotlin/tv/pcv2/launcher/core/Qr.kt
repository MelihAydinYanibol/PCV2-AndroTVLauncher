package tv.pcv2.launcher.core

import kotlin.math.abs

/** A small QR code generator: text up to 213 bytes, error correction level M. */
object Qr {
    // Index = version (1-10)
    private val TOTAL = intArrayOf(0, 26, 44, 70, 100, 134, 172, 196, 242, 292, 346)
    private val EC = intArrayOf(0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26)
    private val BLOCKS = intArrayOf(0, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5)
    private val ALIGN = arrayOf(
        intArrayOf(), intArrayOf(), intArrayOf(6, 18), intArrayOf(6, 22), intArrayOf(6, 26), intArrayOf(6, 30),
        intArrayOf(6, 34), intArrayOf(6, 22, 38), intArrayOf(6, 24, 42), intArrayOf(6, 26, 46), intArrayOf(6, 28, 50),
    )

    /** Rows of modules, true = dark, without the quiet zone. */
    fun encode(text: String): Array<BooleanArray> {
        val data = text.toByteArray()
        val v = (1..10).firstOrNull { data.size + (if (it < 10) 2 else 3) <= TOTAL[it] - EC[it] * BLOCKS[it] }
            ?: throw IllegalArgumentException("Too long for a QR code")
        val words = addErrorCorrection(dataWords(data, v), v)
        return (0..7).map { draw(words, v, it) }.minBy(::penalty)
    }

    private fun dataWords(data: ByteArray, v: Int): IntArray {
        val out = IntArray(TOTAL[v] - EC[v] * BLOCKS[v])
        var bit = 0
        fun put(value: Int, n: Int) {
            for (i in n - 1 downTo 0) {
                if (value shr i and 1 == 1) out[bit / 8] = out[bit / 8] or (0x80 shr bit % 8)
                bit++
            }
        }
        put(4, 4) // byte mode
        put(data.size, if (v < 10) 8 else 16)
        data.forEach { put(it.toInt() and 0xFF, 8) }
        // The 4-bit terminator also fills the last byte
        var pad = 0xEC
        for (i in bit / 8 + 1 until out.size) {
            out[i] = pad
            pad = pad xor 0xFD
        }
        return out
    }

    // ---- Reed-Solomon over GF(256)
    private fun mul(a: Int, b: Int): Int {
        var r = 0
        for (i in 7 downTo 0) {
            r = (r shl 1) xor ((r ushr 7) * 0x11D)
            if (b ushr i and 1 == 1) r = r xor a
        }
        return r
    }

    private fun remainder(block: IntArray, n: Int): IntArray {
        val g = IntArray(n).also { it[n - 1] = 1 }
        var root = 1
        repeat(n) {
            for (j in 0 until n) {
                g[j] = mul(g[j], root)
                if (j + 1 < n) g[j] = g[j] xor g[j + 1]
            }
            root = mul(root, 2)
        }
        val r = IntArray(n)
        for (b in block) {
            val f = b xor r[0]
            System.arraycopy(r, 1, r, 0, n - 1)
            r[n - 1] = 0
            for (i in 0 until n) r[i] = r[i] xor mul(g[i], f)
        }
        return r
    }

    private fun addErrorCorrection(data: IntArray, v: Int): IntArray {
        val n = BLOCKS[v]
        val short = data.size / n
        val shortBlocks = n - data.size % n
        var at = 0
        val blocks = (0 until n).map { i ->
            val size = short + if (i >= shortBlocks) 1 else 0
            data.copyOfRange(at, at + size).also { at += size }
        }
        val ec = blocks.map { remainder(it, EC[v]) }
        val out = ArrayList<Int>(TOTAL[v])
        for (i in 0..short) blocks.forEach { if (i < it.size) out += it[i] }
        for (i in 0 until EC[v]) ec.forEach { out += it[i] }
        return out.toIntArray()
    }

    // ---- drawing
    private fun draw(words: IntArray, v: Int, mask: Int): Array<BooleanArray> {
        val size = 17 + 4 * v
        val m = Array(size) { BooleanArray(size) }
        val fixed = Array(size) { BooleanArray(size) }
        fun set(x: Int, y: Int, dark: Boolean) {
            if (x !in 0 until size || y !in 0 until size) return
            m[y][x] = dark
            fixed[y][x] = true
        }
        for (i in 0 until size) {
            set(6, i, i % 2 == 0)
            set(i, 6, i % 2 == 0)
        }
        for ((cx, cy) in listOf(3 to 3, size - 4 to 3, 3 to size - 4)) for (dy in -4..4) for (dx in -4..4) {
            val d = maxOf(abs(dx), abs(dy))
            set(cx + dx, cy + dy, d != 2 && d != 4)
        }
        val a = ALIGN[v]
        for (y in a) for (x in a) {
            if ((x == 6 && y == 6) || (x == 6 && y == a.last()) || (x == a.last() && y == 6)) continue
            for (dy in -2..2) for (dx in -2..2) set(x + dx, y + dy, maxOf(abs(dx), abs(dy)) != 1)
        }
        // Format: level M is 0, then the mask
        var r = mask
        repeat(10) { r = (r shl 1) xor ((r ushr 9) * 0x537) }
        val f = (mask shl 10 or r) xor 0x5412
        fun bit(i: Int) = f ushr i and 1 == 1
        for (i in 0..5) set(8, i, bit(i))
        set(8, 7, bit(6)); set(8, 8, bit(7)); set(7, 8, bit(8))
        for (i in 9..14) set(14 - i, 8, bit(i))
        for (i in 0..7) set(size - 1 - i, 8, bit(i))
        for (i in 8..14) set(8, size - 15 + i, bit(i))
        set(8, size - 8, true)
        if (v >= 7) {
            var q = v
            repeat(12) { q = (q shl 1) xor ((q ushr 11) * 0x1F25) }
            val info = v shl 12 or q
            for (i in 0..17) {
                val dark = info ushr i and 1 == 1
                set(size - 11 + i % 3, i / 3, dark)
                set(i / 3, size - 11 + i % 3, dark)
            }
        }
        // Data: up and down in columns of two, from the right
        var i = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (step in 0 until size) for (x in intArrayOf(right, right - 1)) {
                val y = if ((right + 1) and 2 == 0) size - 1 - step else step
                if (fixed[y][x]) continue
                val dark = i < words.size * 8 && words[i / 8] ushr (7 - i % 8) and 1 == 1
                i++
                m[y][x] = dark xor masked(mask, x, y)
            }
            right -= 2
        }
        return m
    }

    private fun masked(mask: Int, x: Int, y: Int) = when (mask) {
        0 -> (x + y) % 2
        1 -> y % 2
        2 -> x % 3
        3 -> (x + y) % 3
        4 -> (x / 3 + y / 2) % 2
        5 -> x * y % 2 + x * y % 3
        6 -> (x * y % 2 + x * y % 3) % 2
        else -> ((x + y) % 2 + x * y % 3) % 2
    } == 0

    /** Fewer long runs and blocks of one colour are easier to scan. */
    private fun penalty(m: Array<BooleanArray>): Int {
        var p = 0
        for (k in m.indices) for (rows in listOf(true, false)) {
            var run = 0
            for (i in m.indices) {
                fun at(j: Int) = if (rows) m[k][j] else m[j][k]
                run = if (i > 0 && at(i) == at(i - 1)) run + 1 else 1
                if (run == 5) p += 3 else if (run > 5) p++
            }
        }
        for (y in 1 until m.size) for (x in 1 until m.size) {
            if (m[y][x] == m[y - 1][x] && m[y][x] == m[y][x - 1] && m[y][x] == m[y - 1][x - 1]) p += 3
        }
        return p
    }
}
