package com.athathin.syncdeck

import android.app.Activity
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.core.content.IntentCompat

/**
 * An invisible page that presses a notification's button which opens its app (YouTube's "Play"), when that was done on the PC.
 * Android lets nobody do so from the background; and on a locked phone the app would open unseen behind the lock, so this one
 * turns the screen on and asks to unlock first.
 */
class OpenActivity : Activity() {
    private var asked = false
    private var pressed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
    }

    override fun onResume() {
        super.onResume()
        val lock = getSystemService(KeyguardManager::class.java)
        if (!lock.isKeyguardLocked) return press()
        if (asked) return
        asked = true
        lock.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = press()
            override fun onDismissCancelled() = finish()   // the notification stays for later
            override fun onDismissError() = finish()
        })
    }

    private fun press() {
        if (pressed) return
        pressed = true
        val button = IntentCompat.getParcelableExtra(intent, BUTTON, PendingIntent::class.java)
        val opened = button != null && runCatching { MirrorListener.send(this, button, null) }.isSuccess
        if (opened) intent.getStringExtra(DONE)?.let { MirrorListener.instance?.cancelNotification(it) }
        finish()
    }

    companion object {
        private const val BUTTON = "button"
        private const val DONE = "done"

        /** Presses [button]; the notification [done], if given, goes away once its app is open. */
        fun press(context: Context, button: PendingIntent, done: String?) = context.startActivity(
            Intent(context, OpenActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra(BUTTON, button).putExtra(DONE, done)
        )
    }
}
