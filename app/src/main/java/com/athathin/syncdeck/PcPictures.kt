package com.athathin.syncdeck

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.athathin.syncdeck.data.Api
import com.athathin.syncdeck.data.PcException
import com.athathin.syncdeck.data.PcPicture
import com.athathin.syncdeck.data.Store
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** The PC's pictures for the Photos page: the list, small pictures (kept in memory), and whole files (kept a day in the cache). */
class PcPictures(private val context: Context) {
    /** Newest first; null until the PC answered. */
    var items by mutableStateOf<List<PcPicture>?>(null)
        private set
    /** Pictures the PC keeps only in the cloud (not shown). */
    var cloud by mutableIntStateOf(0)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    /** What's being fetched ("a.jpg: 40%"), or null. */
    var busy by mutableStateOf<String?>(null)
        private set

    private var kept: Api? = null
    private var keptFor: Any? = null
    private val small = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val atOnce = Semaphore(4)
    private val fetching = Mutex()
    private val cache = File(context.cacheDir, "pictures")

    /** One connection to the PC for all of them (a new one for each small picture would be slow). */
    @Synchronized
    private fun api(): Api {
        val token = Store.get(context).pc?.token
        if (kept == null || keptFor != token) {
            kept = Engine.api(context)
            keptFor = token
        }
        return kept ?: throw IOException("Not paired with a PC.")
    }

    suspend fun load() {
        try {
            val answer = runInterruptible(Dispatchers.IO) { api().pictures() }
            if (answer.items != items) items = answer.items
            cloud = answer.cloud
            problem = null
        } catch (e: IOException) {
            val code = (e as? PcException)?.code
            problem = if (code == 404) "SyncDeck on the PC needs an update to show its photos here (0.4.0 or newer)." else e.message
            if (code == 403) items = emptyList()
        }
    }

    fun forget() {
        items = null
        problem = null
        small.evictAll()
    }

    fun smallNow(p: PcPicture): Bitmap? = small.get(p.key)

    suspend fun small(p: PcPicture): Bitmap? = small.get(p.key) ?: atOnce.withPermit {
        try {
            withContext(Dispatchers.IO) {
                val bytes = runInterruptible { api().pictureThumb(p.id) }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { small.put(p.key, it) }
            }
        } catch (e: IOException) { null }
    }

    /** The whole file on this phone (fetched unless it's here already). Throws an IOException that says what went wrong. */
    suspend fun file(p: PcPicture): File = fetching.withLock {
        withContext(Dispatchers.IO) {
            val target = File(File(cache, p.key), p.name)
            if (target.exists()) return@withContext target
            target.parentFile?.mkdirs()
            val part = File(target.parentFile, "part")
            busy = "Getting ${p.name}…"
            try {
                runInterruptible { api().picture(p.id, part) { done -> if (p.s > 0) busy = "Getting ${p.name}: ${done * 100 / p.s}%" } }
                if (!part.renameTo(target)) throw IOException("Couldn't save ${p.name} on the phone.")
                target
            } finally { busy = null }
        }
    }

    /** A picture big enough for the screen, turned the right way up. */
    suspend fun large(p: PcPicture): Bitmap? {
        val file = file(p)
        return withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    val most = maxOf(info.size.width, info.size.height)
                    if (most > LARGE) decoder.setTargetSize((info.size.width.toLong() * LARGE / most).toInt().coerceAtLeast(1), (info.size.height.toLong() * LARGE / most).toInt().coerceAtLeast(1))
                } else {
                    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.path, size)
                    var sample = 1
                    while (maxOf(size.outWidth, size.outHeight) / sample > LARGE) sample *= 2
                    BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
                }
            }.getOrNull()
        }
    }

    suspend fun delete(p: PcPicture) {
        runInterruptible(Dispatchers.IO) { api().removePicture(p.id) }
        items = items?.filter { it.id != p.id }
    }

    /** Whole files fetched more than a day ago are deleted. */
    fun purge() {
        val old = System.currentTimeMillis() - 86_400_000L
        cache.listFiles()?.forEach { if (it.lastModified() < old) it.deleteRecursively() }
    }

    private companion object { const val LARGE = 3072 }
}
