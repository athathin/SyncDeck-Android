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
import android.provider.Settings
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
import kotlinx.coroutines.delay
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
    /** The call that rang last and wasn't taken: its key, app and number, and when it stopped (0: it still rings). */
    private class Rang(val key: String, val app: String, val number: String?, val until: Long = 0)
    @Volatile private var rang: Rang? = null
    /** Calls whose notification has just gone → what tells the PC, unless another one takes its place. */
    private val ending = ConcurrentHashMap<String, Job>()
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

    /** The PC is (again) in touch and may know nothing of the calls going on: tell it. */
    fun callsAgain() {
        for (sbn in runCatching { activeNotifications }.getOrNull().orEmpty()) {
            if (Calls.kind(sbn) == null) continue
            sent.remove(sbn.key)
            onCall(sbn)
        }
    }

    /** A call notification: ringing → the PC rings too (once per call); in progress → it shows that; anything else → the PC stops. */
    private fun onCall(sbn: StatusBarNotification) {
        ending.remove(sbn.key)?.cancel()
        val kind = Calls.kind(sbn)
        if (kind == Calls.Kind.RINGING && rang?.let { it.key == sbn.key && it.until == 0L } != true)
            rang = Rang(sbn.key, sbn.packageName, runCatching { Calls.number(this, sbn.notification, sbn.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()) }.getOrNull())
        else if (kind == Calls.Kind.ONGOING) rang = null   // somebody took it
        val ongoing = kind == Calls.Kind.ONGOING && Store.get(this).state?.ongoingCalls == true
        if (!(ongoing || kind == Calls.Kind.RINGING) || !sendingCalls()) {
            takeBack(sbn.key)
            return
        }
        val n = sbn.notification
        val since = if (ongoing) Calls.since(n) else -1
        val mark = listOf(ongoing, since).hashCode()
        if (sent[sbn.key] == mark) return
        val person = Calls.person(n)
        val name = if (Build.VERSION.SDK_INT >= 28) person?.name else null
        val face = if (Build.VERSION.SDK_INT >= 28) person?.icon else null
        val title = name?.toString()?.takeIf { it.isNotBlank() } ?: n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val number = Calls.number(this, n, title)
        if (number != null) callNumbers[sbn.key] = number
        val note = PhoneNote(
            key = sbn.key,
            app = sbn.packageName,
            appName = appName(sbn.packageName),
            title = title ?: number ?: "Unknown caller",
            time = sbn.postTime,
            alert = !ongoing,
            icon = appIcon(sbn.packageName),
            picture = picture(face ?: n.getLargeIcon()),
            call = if (ongoing) CallInfo(number, ongoing = true, lasted = if (since > 0) System.currentTimeMillis() - since else -1)
                   else CallInfo(number, Calls.canAnswer(this, n), Calls.canText(this, number)),
        )
        sent[sbn.key] = mark
        outbox.trySend { it.notify(note) }
    }

    /** Mirroring on, a PC that wants them, the phone where the PC can be, and the PC not just found missing. */
    private fun sending(): Boolean {
        val store = Store.get(this)
        return store.mirrorNotes && store.pc != null && store.state?.notifications == true &&
            System.currentTimeMillis() > quietUntil && LinkService.onHomeNetwork(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (Calls.kind(sbn) != null) {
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

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap?, reason: Int) {
        rang?.let { if (it.key == sbn.key) rang = Rang(it.key, it.app, it.number, System.currentTimeMillis()) }
        if (Calls.kind(sbn) == null || !sent.containsKey(sbn.key)) return takeBack(sbn.key)
        // The phone app swaps a call's notification for another one (its full-screen page opens, the call is answered): it is
        // gone for a moment, the call isn't.
        ending.put(sbn.key, scope.launch {
            delay(SWAP_MS)
            if (ending.remove(sbn.key) != null) takeBack(sbn.key)
        })?.cancel()
    }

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
        val last = rang?.takeIf { it.app == sbn.packageName || sbn.packageName == "com.android.server.telecom" }
        val quiet = last?.let { if (it.until == 0L) 0L else System.currentTimeMillis() - it.until }
        val missed = Calls.missed(n.category, Calls.isPhoneApp(this, sbn.packageName), quiet)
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
            missed = missed,
            number = if (missed) last?.number else null,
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

    /** Whether it's a button that opens an app (as YouTube's "Play") while Android doesn't let SyncDeck do that from the background. */
    fun mayNotOpen(c: PcCommand): Boolean {
        if (c.kind != PcCommand.ACTION || Build.VERSION.SDK_INT < 31 || canOpenApps(this)) return false
        val sbn = runCatching { getActiveNotifications(arrayOf(c.key)) }.getOrNull()?.firstOrNull()
        return sbn?.notification?.actions?.getOrNull(c.action)?.actionIntent?.isActivity == true
    }

    /** Does what was done on the PC; false when the notification isn't here any more (or the button wouldn't go). */
    fun perform(c: PcCommand): Boolean {
        val found = runCatching { getActiveNotifications(arrayOf(c.key)) }.getOrNull()?.firstOrNull()
        when (c.kind) {
            PcCommand.ANSWER -> return Calls.answer(this, found) { send(this, it, null) }
            PcCommand.DECLINE -> return Calls.decline(this, found) { send(this, it, null) }
            PcCommand.TEXT -> {
                val number = callNumbers[c.key]
                val declined = Calls.decline(this, found) { send(this, it, null) }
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
                    if (Build.VERSION.SDK_INT >= 31 && a.actionIntent.isActivity)
                        OpenActivity.press(this, a.actionIntent, c.key.takeIf { sbn.notification.flags and Notification.FLAG_AUTO_CANCEL != 0 })
                    else send(this, a.actionIntent, null)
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
                    send(this, a.actionIntent, intent)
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

    /** Mirroring was turned off: the PC forgets this phone's notifications. */
    fun forgetSent() {
        sent.clear()
    }

    companion object {
        private const val SWAP_MS = 700L

        @Volatile
        var instance: MirrorListener? = null
            private set

        private val SKIPPED_CATEGORIES = setOf(
            Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_SYSTEM, Notification.CATEGORY_STATUS, Notification.CATEGORY_NAVIGATION,
            Notification.CATEGORY_CALL, Notification.CATEGORY_STOPWATCH,
        )

        /** Does what a notification's button does. */
        fun send(context: Context, pending: PendingIntent, fill: Intent?) {
            val options = if (Build.VERSION.SDK_INT >= 34)
                ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()
            else null
            pending.send(context, 0, fill, null, null, null, options)
        }

        /** Whether a button pressed on the PC may open its app here ("Display over other apps", which Android asks for since version 10). */
        fun canOpenApps(context: Context): Boolean = Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(context)

        /** Whether the user gave SyncDeck notification access (Android's "Device & app notifications"). */
        fun hasAccess(context: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

        /** Asks Android to connect the listener again (after access was given, or when it was dropped). */
        fun rebind(context: Context) {
            if (hasAccess(context))
                runCatching { requestRebind(ComponentName(context, MirrorListener::class.java)) }
        }
    }
}
