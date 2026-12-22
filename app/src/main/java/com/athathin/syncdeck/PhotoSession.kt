package com.athathin.syncdeck

import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Size
import com.athathin.syncdeck.data.Api
import com.athathin.syncdeck.data.NotPairedException
import com.athathin.syncdeck.data.PcException
import com.athathin.syncdeck.data.PhoneBin
import com.athathin.syncdeck.data.PhonePhoto
import com.athathin.syncdeck.data.PhotoAsk
import com.athathin.syncdeck.data.Store
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * This phone's photos on the PC: while the Photos page is open there, the phone sends the list of its photos and videos (again
 * when one is added or removed) and does what the page asks: small pictures, a whole file, a removal. Ends when the page closes.
 */
object PhotoSession {
    private val running = AtomicBoolean()

    /** Starts a session (the PC's "photos" command). False: photos on the PC are off, or the app may not read the files. */
    fun start(context: Context, scope: CoroutineScope, api: Api): Boolean {
        if (!Store.get(context).photosOnPc || !Engine.hasFiles(context)) return false
        if (!running.compareAndSet(false, true)) return true
        scope.launch {
            try { run(context.applicationContext, api) } finally { running.set(false) }
        }.invokeOnCompletion { running.set(false) }   // (also when the scope ended before it began)
        return true
    }

    private suspend fun run(context: Context, api: Api) = coroutineScope {
        val changed = Channel<Unit>(Channel.CONFLATED).apply { trySend(Unit) }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { changed.trySend(Unit) }
        }
        context.contentResolver.registerContentObserver(MediaStore.Files.getContentUri("external"), true, observer)
        val lists = launch {
            var sent: List<PhonePhoto>? = null
            for (x in changed) {
                val now = runCatching { all(context) }.getOrNull()
                if (now != null && now != sent && runCatching { api.photos(now) }.isSuccess) sent = now
                delay(1_500)   // (a burst of new photos makes one list)
            }
        }
        val atOnce = Semaphore(4)
        var trouble = 0
        try {
            while (isActive && Store.get(context).photosOnPc) {
                try {
                    val next = runInterruptible { api.photosNext() }
                    trouble = 0
                    if (!next.go) break
                    for (ask in next.asks) launch { atOnce.withPermit { runInterruptible { answer(context, api, ask) } } }
                } catch (e: NotPairedException) {
                    break
                } catch (e: IOException) {
                    if (++trouble > 3) break   // the PC asks again when it's back
                    delay(2_000)
                }
            }
        } finally {
            context.contentResolver.unregisterContentObserver(observer)
            lists.cancel()
        }
    }

    private fun answer(context: Context, api: Api, ask: PhotoAsk) {
        try {
            val id = ask.photo.toLongOrNull() ?: throw IOException("That photo isn't on the phone any more.")
            when (ask.kind) {
                "thumb" -> api.photoAnswer(ask.id, thumb(context, id))
                "full" -> api.photoAnswer(ask.id, fileOf(context, id))
                "delete" -> {
                    val file = fileOf(context, id)
                    if (!PhoneBin.get(context).put(file, "Photos", "Deleted from the PC")) throw IOException("The phone couldn't move it to the bin.")
                    MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null, null)
                    api.photoAnswer(ask.id, ByteArray(0))
                }
                else -> throw IOException("SyncDeck on the phone needs an update for that.")
            }
        } catch (_: PcException) {   // the PC doesn't need it any more
        } catch (e: Exception) {
            if (e is InterruptedException) throw e
            runCatching { api.photoFailed(ask.id, e.message ?: "The phone couldn't read it.") }
        }
    }

    // ---------- the phone's photos (MediaStore) ----------

    private val files: Uri = MediaStore.Files.getContentUri("external")
    private const val MEDIA = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE},${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})"

    fun all(context: Context): List<PhonePhoto> {
        val list = ArrayList<PhonePhoto>()
        val columns = arrayOf("_id", "_display_name", "_size", "date_modified", "datetaken", "media_type", "duration")
        context.contentResolver.query(files, columns, MEDIA, null, "date_modified DESC")?.use { c ->
            while (c.moveToNext()) {
                val size = c.getLong(2)
                if (size <= 0) continue
                val modified = c.getLong(3) * 1000
                val taken = c.getLong(4)
                val video = c.getInt(5) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                list += PhonePhoto(c.getLong(0).toString(), c.getString(1) ?: continue, size, modified, if (taken > 0) taken else modified, video, if (video) c.getLong(6) else 0)
            }
        }
        return list
    }

    private fun fileOf(context: Context, id: Long): File {
        val path = context.contentResolver.query(ContentUris.withAppendedId(files, id), arrayOf("_data"), MEDIA, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        return path?.let(::File)?.takeIf { it.isFile } ?: throw IOException("That photo isn't on the phone any more.")
    }

    private fun thumb(context: Context, id: Long): ByteArray {
        val video = context.contentResolver.query(ContentUris.withAppendedId(files, id), arrayOf("media_type"), null, null, null)
            ?.use { it.moveToFirst() && it.getInt(0) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO } ?: false
        @Suppress("DEPRECATION")
        val bitmap: Bitmap? = if (Build.VERSION.SDK_INT >= 29) {
            val uri = ContentUris.withAppendedId(if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
            context.contentResolver.loadThumbnail(uri, Size(320, 320), null)
        } else if (video) MediaStore.Video.Thumbnails.getThumbnail(context.contentResolver, id, MediaStore.Video.Thumbnails.MINI_KIND, null)
        else MediaStore.Images.Thumbnails.getThumbnail(context.contentResolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null)
        val out = ByteArrayOutputStream(32 * 1024)
        (bitmap ?: throw IOException("No small picture.")).compress(Bitmap.CompressFormat.JPEG, 82, out)
        bitmap.recycle()
        return out.toByteArray()
    }
}
