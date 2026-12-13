package com.athathin.syncdeck

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import java.io.File

/** The app's notifications: staying connected, files that arrived, quick-send progress, camera backups, losing the pairing. */
object Notes {
    const val LINK = "link"
    const val FILES = "files"
    const val PROGRESS = "progress"
    const val SENT = "sent"

    const val ID_LINK = 1
    const val ID_RECEIVED = 2
    const val ID_SENDING = 3
    const val ID_SENT = 4
    const val ID_CAMERA = 5
    const val ID_UNPAIRED = 6

    fun channels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(listOf(
            NotificationChannel(LINK, "Connected to the PC", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Shown while \"Stay connected\" keeps SyncDeck in touch with the PC"
                setShowBadge(false)
            },
            NotificationChannel(FILES, "Files from the PC", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Files sent from the PC, camera backups, and problems"
            },
            NotificationChannel(SENT, "Sent to the PC", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Files you shared reached the PC"
            },
            NotificationChannel(PROGRESS, "Sending", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Files on their way to the PC"
                setShowBadge(false)
            },
        ))
    }

    fun openApp(context: Context, page: String? = null): PendingIntent =
        PendingIntent.getActivity(
            context, page?.hashCode() ?: 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .apply { if (page != null) putExtra("page", page) },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    fun link(context: Context, text: String): Notification =
        NotificationCompat.Builder(context, LINK)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("SyncDeck")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openApp(context))
            .addAction(0, "Send clipboard", PendingIntent.getActivity(context, 7,
                Intent(context, ClipActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()

    fun progress(context: Context, text: String, done: Int = 0, of: Int = 0): Notification =
        NotificationCompat.Builder(context, PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Sending to the PC")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setProgress(of, done, of == 0)
            .setContentIntent(openApp(context, "files"))
            .build()

    fun received(context: Context, files: List<File>, pc: String) {
        val title = if (files.size == 1) files[0].name else "${files.size} files from $pc"
        val tap = if (files.size == 1) openFile(context, files[0]) else openApp(context, "files")
        post(context, ID_RECEIVED, NotificationCompat.Builder(context, FILES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(if (files.size == 1) "From $pc · in Download/SyncDeck" else "In Download/SyncDeck")
            .setAutoCancel(true)
            .setContentIntent(tap)
            .build())
    }

    fun sent(context: Context, count: Int, failed: Int, pc: String) {
        val text = when {
            failed == 0 -> if (count == 1) "1 file is on $pc" else "$count files are on $pc"
            count == 0 -> "Couldn't send to $pc: it'll try again when the PC is reachable"
            else -> "$count sent, $failed waiting to try again"
        }
        post(context, ID_SENT, NotificationCompat.Builder(context, if (failed == 0) SENT else FILES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Sent to the PC")
            .setContentText(text)
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)
            .setContentIntent(openApp(context, "files"))
            .build())
    }

    fun cameraDone(context: Context, count: Int) {
        if (count <= 0) return
        post(context, ID_CAMERA, NotificationCompat.Builder(context, PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Camera backup")
            .setContentText(if (count == 1) "1 new photo or video is on the PC" else "$count new photos and videos are on the PC")
            .setAutoCancel(true)
            .setTimeoutAfter(20_000)
            .setContentIntent(openApp(context))
            .build())
    }

    fun unpaired(context: Context) {
        post(context, ID_UNPAIRED, NotificationCompat.Builder(context, FILES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("SyncDeck isn't paired any more")
            .setContentText("The PC removed this phone. Open SyncDeck to pair again.")
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build())
    }

    fun cancel(context: Context, id: Int) = NotificationManagerCompat.from(context).cancel(id)

    fun post(context: Context, id: Int, n: Notification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        NotificationManagerCompat.from(context).notify(id, n)
    }

    /** Opens a file with whatever app handles it. */
    fun openFile(context: Context, file: File): PendingIntent =
        PendingIntent.getActivity(context, file.path.hashCode(), viewIntent(context, file), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun viewIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
