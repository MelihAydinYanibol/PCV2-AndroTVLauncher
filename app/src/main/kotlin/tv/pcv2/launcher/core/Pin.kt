package tv.pcv2.launcher.core

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Salted PIN hashes ("salt:hash", hex) and the lockout policy. */
object Pin {
    const val USER_LENGTH = 4
    const val ADMIN_LENGTH = 6
    private const val ITERATIONS = 20_000

    fun hash(pin: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return hex(salt) + ":" + hex(derive(pin, salt))
    }

    fun matches(pin: String, stored: String): Boolean {
        val parts = stored.split(":")
        if (parts.size != 2 || parts[1].isEmpty()) return false
        return MessageDigest.isEqual(derive(pin, unhex(parts[0])), unhex(parts[1]))
    }

    /** Same policy as PCV2's sign-in: 5 tries, then 30 s doubling up to 15 min. */
    fun lockoutMillis(failures: Int): Long =
        if (failures < 5) 0 else minOf(900L, 30L shl minOf(failures - 5, 10)) * 1000

    private fun derive(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, 256)).encoded

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
