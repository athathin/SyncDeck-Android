package com.athathin.syncdeck

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.TileService
import android.widget.Toast
import com.athathin.syncdeck.data.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SyncDeckApp : Application() {
    /** Work that outlives a screen (sending the clipboard after the invisible activity closed). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        Notes.channels(this)
        if (Store.get(this).pc != null) Work.schedule(this)
    }
}

/**
 * "Share › Send to PC" from any app: files go to the PC's received folder (copied first, then sent in the background, retried
 * when the PC can't be reached); plain text goes to the PC's clipboard.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as SyncDeckApp
        if (Store.get(this).pc == null) {
            Toast.makeText(this, "Pair SyncDeck with your PC first.", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        val uris = ArrayList<Uri>()
        when (intent?.action) {
            Intent.ACTION_SEND -> stream(intent)?.let { uris += it }
            Intent.ACTION_SEND_MULTIPLE -> uris += streams(intent)
        }
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        if (uris.isEmpty() && !text.isNullOrEmpty()) {
            app.scope.launch {
                val error = Engine.sendClip(applicationContext, text)
                Toast.makeText(applicationContext, error ?: "On the PC's clipboard", if (error == null) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
            }
            finish()
            return
        }
        app.scope.launch {
            val n = withContext(Dispatchers.IO) { Work.queueShared(applicationContext, uris) }
            Toast.makeText(applicationContext, if (n == 0) "Nothing to send" else if (n == 1) "Sending to the PC…" else "Sending $n files to the PC…", Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    @Suppress("DEPRECATION")
    private fun stream(i: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableExtra(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun streams(i: Intent): List<Uri> =
        (if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableArrayListExtra(Intent.EXTRA_STREAM))
            ?: emptyList()
}

/**
 * Sends the phone's clipboard to the PC. Android only lets the app in front read the clipboard, so this invisible activity comes
 * up for a moment (from the tile, the notification or the app), reads it once it has focus, and closes.
 */
class ClipActivity : Activity() {
    private var done = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || done) return
        done = true
        val text = getSystemService(ClipboardManager::class.java).primaryClip
            ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        val app = application as SyncDeckApp
        if (text.isNullOrEmpty()) {
            Toast.makeText(this, "The clipboard has no text", Toast.LENGTH_SHORT).show()
        } else {
            app.scope.launch {
                val error = Engine.sendClip(applicationContext, text)
                Toast.makeText(applicationContext, error ?: "On the PC's clipboard", if (error == null) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }
}

/** Quick Settings tile: "Send clipboard to PC". */
class ClipTile : TileService() {
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, ClipActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }
}
