package tv.pcv2.launcher.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * Profile pictures. [User.avatar] is "" for the first letter, "e:<emoji>", or
 * "p:<version>" for a photo saved in the app's private folder.
 */
class Avatars(context: Context) {
    private val dir = File(context.filesDir, "avatars")
    private val cache = HashMap<String, Bitmap>()

    private fun file(id: String) = File(dir, "$id.jpg")

    /** Photos are stored small, so this is quick enough for the main thread. */
    fun photo(user: User): Bitmap? {
        if (!user.avatar.startsWith("p:")) return null
        val key = user.id + user.avatar
        return cache[key] ?: BitmapFactory.decodeFile(file(user.id).path)?.also {
            cache.keys.removeAll { k -> k.startsWith(user.id) }
            cache[key] = it
        }
    }

    /** Crops the picture to a square and saves it. Returns false if it isn't a picture. Slow. */
    fun save(id: String, bytes: ByteArray): Boolean {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        val side = minOf(size.outWidth, size.outHeight)
        if (side <= 0) return false
        val full = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = Integer.highestOneBit(maxOf(1, side / SIZE))
        }) ?: return false
        val s = minOf(full.width, full.height)
        val square = Bitmap.createBitmap(full, (full.width - s) / 2, (full.height - s) / 2, s, s)
        val small = Bitmap.createScaledBitmap(square, SIZE, SIZE, true)
        dir.mkdirs()
        val tmp = File(dir, "$id.tmp")
        tmp.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        return tmp.renameTo(file(id))
    }

    fun delete(id: String) {
        file(id).delete()
        cache.keys.removeAll { it.startsWith(id) }
    }

    companion object {
        private const val SIZE = 384
        val EMOJI = "🦊 🐼 🦁 🐯 🐸 🐵 🐧 🦄 🐙 🦖 🐳 🦉 🐱 🐶 🐝 🦋 🚀 ⚽ 🎮 🎸 🎨 👑 🌈 ⭐ 🤖 👻 🍕 🌻".split(" ")
    }
}
