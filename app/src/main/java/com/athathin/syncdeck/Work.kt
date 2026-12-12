package com.athathin.syncdeck

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.net.Uri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.athathin.syncdeck.data.NotPairedException
import com.athathin.syncdeck.data.Sent
import com.athathin.syncdeck.data.Store
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The background work: a sync every 15 minutes, one soon after a photo is taken, and sending shared files. */
object Work {
    private const val PERIODIC = "sync-periodic"
    private const val NOW = "sync-now"
    private const val CAMERA = "camera-watch"
    private const val SEND = "send"

    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Every 15 minutes or so while there's a network (it only gets through on the home Wi-Fi). */
    fun schedule(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(network).build())
        if (Store.get(context).cameraFolder != null) watchCamera(context)
    }

    fun syncSoon(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(network).build())
    }

    /** Wakes when a photo or video is added (MediaStore), then syncs the camera folder. Set again after each run. */
    fun watchCamera(context: Context) {
        val constraints = Constraints.Builder()
            .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
            .addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
            .setTriggerContentUpdateDelay(20, TimeUnit.SECONDS)
            .setTriggerContentMaxDelay(2, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(CAMERA, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<CameraWorker>().setConstraints(constraints).build())
    }

    fun stopWatchingCamera(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(CAMERA)
    }

    fun sendSoon(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(SEND, ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<SendWorker>()
                .setConstraints(network)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build())
    }

    /** Where shared files wait until they've gone to the PC (copied, so the sharing app's permission can lapse). */
    fun outbox(context: Context) = File(context.filesDir, "outbox").apply { mkdirs() }

    /** Copies what another app shared into the outbox and queues it. Returns how many files. */
    fun queueShared(context: Context, uris: List<Uri>): Int {
        val store = Store.get(context)
        var n = 0
        for (uri in uris) {
            try {
                var name = "Shared file"
                var size = -1L
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        c.getString(0)?.let { name = it }
                        if (!c.isNull(1)) size = c.getLong(1)
                    }
                }
                if (uri.scheme == "file") uri.lastPathSegment?.let { name = it }
                name = name.replace('/', '_').replace('\\', '_')
                val id = System.currentTimeMillis().toString(36) + n
                val dir = File(outbox(context), id).apply { mkdirs() }
                val copy = File(dir, name)
                context.contentResolver.openInputStream(uri)?.use { input -> copy.outputStream().use { input.copyTo(it, 1 shl 16) } }
                    ?: continue
                store.record(Sent(id, "out", name, copy.absolutePath, if (size >= 0) size else copy.length(), System.currentTimeMillis(), done = false))
                n++
            } catch (e: Exception) {
                // a file the app can't read: skipped
            }
        }
        if (n > 0) sendSoon(context)
        return n
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Engine.run(applicationContext)
        LinkService.startIfWanted(applicationContext)
        return Result.success()
    }
}

class CameraWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = Store.get(applicationContext)
        val id = store.cameraFolder ?: return Result.success()
        Engine.run(applicationContext, only = id)
        Work.watchCamera(applicationContext)
        return Result.success()
    }
}

/** Sends the shared files waiting in the outbox; what fails waits for the next try (back-off) or the next sync. */
class SendWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val n = Notes.progress(applicationContext, "Getting ready…")
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(Notes.ID_SENDING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(Notes.ID_SENDING, n)
    }

    override suspend fun doWork(): Result {
        val context = applicationContext
        val store = Store.get(context)
        val api = Engine.api(context) ?: return Result.success()
        val waiting = store.history().filter { it.dir == "out" && !it.done }.reversed()
        if (waiting.isEmpty()) return Result.success()
        var sent = 0
        var failed = 0
        for ((i, item) in waiting.withIndex()) {
            val file = File(item.path)
            if (!file.exists()) {
                store.record(item.copy(done = true, error = "The copy was lost"))
                continue
            }
            Notes.post(context, Notes.ID_SENDING, Notes.progress(context, item.name, i, waiting.size))
            try {
                api.send(item.name, file.length(), file.lastModified()) { file.inputStream() }
                store.record(item.copy(done = true, error = null, at = System.currentTimeMillis()))
                file.parentFile?.deleteRecursively()
                sent++
            } catch (e: NotPairedException) {
                Notes.cancel(context, Notes.ID_SENDING)
                return Result.failure()
            } catch (e: IOException) {
                store.record(item.copy(error = e.message))
                failed++
            }
        }
        Notes.cancel(context, Notes.ID_SENDING)
        Notes.sent(context, sent, failed, api.pcName)
        return if (failed > 0) Result.retry() else Result.success()
    }
}

/** After a restart or an update: the periodic sync, the camera watch and "Stay connected" come back. */
class Boot : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Store.get(context).pc == null) return
        Work.schedule(context)
        LinkService.startIfWanted(context)
    }
}
