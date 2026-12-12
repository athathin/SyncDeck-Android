package com.athathin.syncdeck

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.drawable.toBitmap
import com.athathin.syncdeck.data.Api
import com.athathin.syncdeck.data.CallInfo
import com.athathin.syncdeck.data.NoteAction
import com.athathin.syncdeck.data.PcCommand
import com.athathin.syncdeck.data.PhoneNote
import com.athathin.syncdeck.data.Store
import com.athathin.syncdeck.data.UnreachableException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Notifications on the PC: Android hands this service every notification the phone shows (once the user gives SyncDeck
 * notification access); the ones worth showing go to the PC, and when they go away here the PC is told. What's done to them on
 * the PC (closed, a button, a reply) comes back through "Stay connected" and is done here by [perform].
 * Only while mirroring is on, the PC wants them, and the phone is on a home network; otherwise they just stay on the phone.
 */
class MirrorListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Sends in order (a notification before its removal); when the PC is slow the oldest give way. */
    private val outbox = Channel<suspend (Api) -> Unit>(64, BufferOverflow.DROP_OLDEST)
    /** Key → what was sent for it (so the same thing isn't sent twice, and only what the PC has is taken away). */
    private val sent = ConcurrentHashMap<String, Int>()
    private val icons = ConcurrentHashMap<String, String>()
    /** A ringing call's key → the caller's number (for declining with a text). */
    private val callNumbers = ConcurrentHashMap<String, String>()
    private var api: Api? = null
    private var apiToken: String? = null
    /** After the PC couldn't be reached, notifications aren't sent for a minute (no network search per notification). */
    @Volatile private var quietUntil = 0L
    private var sender: Job? = null

    override fun onListenerConnected() {
        instance = this
        sender?.cancel()
        sender = scope.launch {
            for (job in outbox) {
                val api = currentApi() ?: continue
                try {
                    job(api)
                } catch (e: UnreachableException) {
                    quietUntil = System.currentTimeMillis() + 60_000
                } catch (_: IOException) {
                } catch (_: RuntimeException) {
                }
            }
        }
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        sender?.cancel()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        scope.cancel()
        super.onDestroy()
    }

    private fun currentApi(): Api? {
        val pc = Store.get(this).pc ?: return null
        if (api == null || apiToken != pc.token) {
            api = Engine.api(this)
            apiToken = pc.token
        }
        return api
    }

    /** Call alerts on, a PC that shows calls, the phone where the PC can be (a call is worth a try even after a miss). */
    private fun sendingCalls(): Boolean {
        val store = Store.get(this)
        return store.callAlerts && store.pc != null && store.state?.calls == true && LinkService.onHomeNetwork(this)
    }

    /** A call notification: ringing → the PC rings too (once per call); anything else (answered, ended) → the PC stops. */
    private fun onCall(sbn: StatusBarNotification) {
        if (!Calls.isRinging(sbn) || !sendingCalls()) {
            takeBack(sbn.key)
            return
        }
        if (sent.containsKey(sbn.key)) return
        val n = sbn.notification
        val person = Calls.person(n)
        val title = person?.name?.toString()?.takeIf { it.isNotBlank() } ?: n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val number = Calls.number(this, n, title)
        if (number != null) callNumbers[sbn.key] = number
        val note = PhoneNote(
            key = sbn.key,
            app = sbn.packageName,
            appName = appName(sbn.packageName),
            title = title ?: number ?: "Unknown caller",
            time = sbn.postTime,
            alert = true,
            icon = appIcon(sbn.packageName),
            picture = picture(person?.icon ?: n.getLargeIcon()),
            call = CallInfo(number, Calls.canAnswer(this, n), Calls.canText(this, number)),
        )
        sent[sbn.key] = 0
        outbox.trySend { it.notify(note) }
    }

    /** Mirroring on, a PC that wants them, the phone where the PC can be, and the PC not just found missing. */
    private fun sending(): Boolean {
        val store = Store.get(this)
        return store.mirrorNotes && store.pc != null && store.state?.notifications == true &&
            System.currentTimeMillis() > quietUntil && LinkService.onHomeNetwork(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (Calls.isCall(sbn)) {
            onCall(sbn)
            return
        }
        if (!sending()) return
        val note = runCatching { describe(sbn) }.getOrNull()
        if (note == null) {
            takeBack(sbn.key)   // it changed into something not shown on the PC: take it away there
            return
        }
        val fingerprint = listOf(note.title, note.text, note.actions.map { it.title }).hashCode()
        val before = sent[sbn.key]
        if (before == fingerprint) return
        val alert = note.alert && !(before != null && sbn.notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        sent[sbn.key] = fingerprint
        val final = note.copy(alert = alert)
        outbox.trySend { it.notify(final) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap?, reason: Int) = takeBack(sbn.key)

    /** The notification [key] is gone (or no longer for the PC): the PC drops it too, if it has it. */
    private fun takeBack(key: String) {
        callNumbers.remove(key)
        if (sent.remove(key) != null) outbox.trySend { it.notifyRemove(key) }
    }

    /** What the PC shows for a notification, or null when it stays on the phone. */
    private fun describe(sbn: StatusBarNotification): PhoneNote? {
        val n = sbn.notification
        val store = Store.get(this)
        if (sbn.packageName == packageName || sbn.packageName in store.mirrorBlocked) return null
        if (!sbn.isClearable || n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_GROUP_SUMMARY) != 0) return null
        if (n.category in SKIPPED_CATEGORIES) return null
        // a channel the user made silent (or "minimized") isn't worth a note on the PC either
        val ranking = Ranking()
        if (currentRanking?.getRanking(sbn.key, ranking) == true && ranking.importance in 1 until NotificationManager.IMPORTANCE_LOW) return null

        val extras = n.extras
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        var fromMe = false
        val title: String?
        val text: String?
        if (style != null && style.messages.isNotEmpty()) {
            val group = style.isGroupConversation
            title = (style.conversationTitle ?: extras.getCharSequence(Notification.EXTRA_TITLE))?.toString()
            text = style.messages.takeLast(4).joinToString("\n") { m ->
                val who = m.person?.name ?: style.user.name
                if (group || m.person == null) "$who: ${m.text}" else m.text.toString()
            }
            fromMe = style.messages.last().person == null
        } else {
            title = (extras.getCharSequence(Notification.EXTRA_TITLE_BIG) ?: extras.getCharSequence(Notification.EXTRA_TITLE))?.toString()
            val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: lines?.takeIf { it.isNotEmpty() }?.joinToString("\n")
                ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        }
        if (title.isNullOrBlank() && text.isNullOrBlank()) return null

        val actions = n.actions.orEmpty().mapIndexedNotNull { i, a ->
            if (Build.VERSION.SDK_INT >= 29 && a.isContextual) return@mapIndexedNotNull null   // suggested replies
            val label = a.title?.toString()?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
            NoteAction(i, label, reply = a.remoteInputs?.any { it.allowFreeFormInput } == true)
        }
        return PhoneNote(
            key = sbn.key,
            app = sbn.packageName,
            appName = appName(sbn.packageName),
            title = title,
            text = text,
            time = n.`when`.takeIf { it > 0 } ?: sbn.postTime,
            alert = !fromMe,
            icon = appIcon(sbn.packageName),
            picture = picture(n.getLargeIcon()),
            actions = actions,
        )
    }

    private fun appName(pkg: String): String =
        runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

    private fun appIcon(pkg: String): String? =
        icons[pkg] ?: runCatching { png(packageManager.getApplicationIcon(pkg), 96) }.getOrNull()?.also { icons[pkg] = it }

    /** A contact's or sender's picture, as the PC shows it (128 px); null when there's none or it can't be read. */
    private fun picture(icon: Icon?): String? = runCatching { icon?.loadDrawable(this)?.let { png(it, 128) } }.getOrNull()

    private fun png(d: Drawable, size: Int): String {
        val bitmap = d.toBitmap(size, size, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** Does what was done on the PC; false when the notification isn't here any more (or the button wouldn't go). */
    fun perform(c: PcCommand): Boolean {
        val found = runCatching { getActiveNotifications(arrayOf(c.key)) }.getOrNull()?.firstOrNull()
        when (c.kind) {
            PcCommand.ANSWER -> return Calls.answer(this, found) { send(it, null) }
            PcCommand.DECLINE -> return Calls.decline(this, found) { send(it, null) }
            PcCommand.TEXT -> {
                val number = callNumbers[c.key]
                val declined = Calls.decline(this, found) { send(it, null) }
                return number != null && !c.text.isNullOrBlank() && Calls.text(this, number, c.text) && declined
            }
        }
        val sbn = found ?: return false
        return try {
            when (c.kind) {
                PcCommand.DISMISS -> {
                    sent.remove(c.key)   // the PC took it away already
                    cancelNotification(c.key)
                }
                PcCommand.ACTION -> {
                    val a = sbn.notification.actions?.getOrNull(c.action) ?: return false
                    send(a.actionIntent, null)
                }
                PcCommand.REPLY -> {
                    val a = sbn.notification.actions?.getOrNull(c.action) ?: return false
                    val inputs = a.remoteInputs?.takeIf { it.isNotEmpty() } ?: return false
                    val results = Bundle().apply {
                        for (input in inputs) if (input.allowFreeFormInput) putCharSequence(input.resultKey, c.text.orEmpty())
                    }
                    val intent = Intent()
                    RemoteInput.addResultsToIntent(inputs, intent, results)
                    if (Build.VERSION.SDK_INT >= 28) RemoteInput.setResultsSource(intent, RemoteInput.SOURCE_FREE_FORM_INPUT)
                    send(a.actionIntent, intent)
                }
                else -> return false
            }
            true
        } catch (_: PendingIntent.CanceledException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun send(pending: PendingIntent, fill: Intent?) {
        val options = if (Build.VERSION.SDK_INT >= 34)
            ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()
        else null
        pending.send(this, 0, fill, null, null, null, options)
    }

    /** Mirroring was turned off: the PC forgets this phone's notifications. */
    fun forgetSent() {
        sent.clear()
    }

    companion object {
        @Volatile
        var instance: MirrorListener? = null
            private set

        private val SKIPPED_CATEGORIES = setOf(
            Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_SYSTEM, Notification.CATEGORY_STATUS, Notification.CATEGORY_NAVIGATION,
            Notification.CATEGORY_CALL, Notification.CATEGORY_STOPWATCH,
        )

        /** Whether the user gave SyncDeck notification access (Android's "Device & app notifications"). */
        fun hasAccess(context: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

        /** Asks Android to connect the listener again (after access was given, or when it was dropped). */
        fun rebind(context: Context) {
            if (Build.VERSION.SDK_INT >= 24 && hasAccess(context))
                runCatching { requestRebind(ComponentName(context, MirrorListener::class.java)) }
        }
    }
}
