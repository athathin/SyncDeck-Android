package com.athathin.syncdeck

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CallLog
import android.provider.ContactsContract
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import android.telephony.SmsManager
import com.athathin.syncdeck.data.Api
import com.athathin.syncdeck.data.Contact
import com.athathin.syncdeck.data.ContactNumber
import com.athathin.syncdeck.data.PastCall
import com.athathin.syncdeck.data.Store

/**
 * Calls on the PC: telling a ringing call's notification from others, who's calling, and doing what was picked on the PC
 * (answer, decline, decline with a text, call someone). Answering and declining use the calling app's own buttons when its
 * notification has them (works for WhatsApp too), else Android's telephone service.
 */
object Calls {
    private const val EXTRA_CALL_TYPE = "android.callType"          // Notification.EXTRA_CALL_TYPE (Android 12)
    private const val EXTRA_CALL_PERSON = "android.callPerson"
    private const val EXTRA_ANSWER_INTENT = "android.answerIntent"
    private const val EXTRA_DECLINE_INTENT = "android.declineIntent"
    private const val EXTRA_HANG_UP_INTENT = "android.hangUpIntent"
    private const val MISSED = "missed_call"                        // Notification.CATEGORY_MISSED_CALL (Android 12)
    private const val MISSED_MS = 15_000L
    private const val CALL_TYPE_INCOMING = 1
    private const val CALL_TYPE_ONGOING = 2

    /** The permissions "Calls on the PC" asks for (answering, calling, contacts by name, declining with a text, the last calls). */
    val permissions = arrayOf(Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.CALL_PHONE,
                              Manifest.permission.READ_CONTACTS, Manifest.permission.SEND_SMS, Manifest.permission.READ_CALL_LOG)

    fun has(context: Context, permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun missing(context: Context): List<String> = permissions.filter { !has(context, it) }

    enum class Kind { RINGING, ONGOING, OTHER }

    /**
     * What a notification says about a call, null when it isn't about one. Android 12's call type counts even without the call
     * category: while its full-screen page is up, Google's phone app rings with a quiet notification that leaves the category out.
     */
    fun kind(category: String?, type: Int, fullScreen: Boolean, ongoing: Boolean): Kind? = when {
        type == CALL_TYPE_INCOMING -> Kind.RINGING
        type == CALL_TYPE_ONGOING -> Kind.ONGOING
        type != 0 -> Kind.OTHER   // being screened
        category != Notification.CATEGORY_CALL -> null
        // apps without the call style: a ringing call is the one that takes over the screen
        fullScreen -> Kind.RINGING
        ongoing -> Kind.ONGOING
        else -> Kind.OTHER
    }

    fun kind(sbn: StatusBarNotification): Kind? = sbn.notification.let {
        kind(it.category, it.extras.getInt(EXTRA_CALL_TYPE, 0), it.fullScreenIntent != null, it.flags and Notification.FLAG_ONGOING_EVENT != 0)
    }

    /**
     * Is this the note about a call nobody took? Its category says so ([MISSED]), but not every phone app sets one: then it is
     * what the phone app says right after a call stopped ringing. [quiet]: for how long it has, null when none rang.
     */
    fun missed(category: String?, fromPhoneApp: Boolean, quiet: Long?): Boolean =
        category == MISSED || fromPhoneApp && quiet != null && quiet < MISSED_MS

    fun isPhoneApp(context: Context, app: String): Boolean =
        app == "com.android.server.telecom" || app == context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage

    /** Since when people have been talking (Unix ms): the time the call's notification counts from; -1 when it doesn't count. */
    fun since(n: Notification): Long =
        if (n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && n.`when` in 1..System.currentTimeMillis()) n.`when` else -1

    @Suppress("DEPRECATION")
    fun person(n: Notification): Person? =
        if (Build.VERSION.SDK_INT < 28) null   // (Android 8 has no Person)
        else if (Build.VERSION.SDK_INT >= 33) n.extras.getParcelable(EXTRA_CALL_PERSON, Person::class.java)
        else n.extras.getParcelable(EXTRA_CALL_PERSON)

    /** The caller's number: from the call's person ("tel:"), their contact (when they have one number), or a title that is one. */
    fun number(context: Context, n: Notification, title: String?): String? {
        val uri = if (Build.VERSION.SDK_INT >= 28) person(n)?.uri else null
        if (uri != null) {
            if (uri.startsWith("tel:")) return Uri.decode(uri.removePrefix("tel:")).takeIf { it.isNotBlank() }
            if (uri.startsWith("content:") && has(context, Manifest.permission.READ_CONTACTS)) {
                runCatching {
                    val contact = ContactsContract.Contacts.lookupContact(context.contentResolver, Uri.parse(uri))
                    if (contact != null) {
                        val id = contact.lastPathSegment
                        context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                            "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?", arrayOf(id), null)?.use { c ->
                            val numbers = buildList { while (c.moveToNext()) c.getString(0)?.let { add(it) } }.distinctBy { it.filter(Char::isDigit) }
                            if (numbers.size == 1) return numbers[0]
                        }
                    }
                }
            }
        }
        return title?.trim()?.takeIf { looksLikeNumber(it) }
    }

    fun looksLikeNumber(s: String) =
        s.count(Char::isDigit) >= 3 && s.all { it.isDigit() || it in "+ -()#*" }

    fun canAnswer(context: Context, n: Notification): Boolean =
        pending(n, EXTRA_ANSWER_INTENT) != null || button(n, ANSWER_WORDS) != null || has(context, Manifest.permission.ANSWER_PHONE_CALLS)

    fun canText(context: Context, number: String?): Boolean =
        number != null && has(context, Manifest.permission.SEND_SMS) &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    @Suppress("DEPRECATION")
    private fun pending(n: Notification, key: String): PendingIntent? =
        if (Build.VERSION.SDK_INT >= 33) n.extras.getParcelable(key, PendingIntent::class.java) else n.extras.getParcelable(key)

    private val ANSWER_WORDS = listOf("answer", "accept", "pick up")
    private val DECLINE_WORDS = listOf("decline", "reject", "hang up", "dismiss")

    /** The call notification's own button whose label has one of [words] (apps without Android 12's call style). */
    private fun button(n: Notification, words: List<String>): PendingIntent? =
        n.actions?.firstOrNull { a -> val t = a.title?.toString()?.lowercase().orEmpty(); words.any { t.contains(it) } }?.actionIntent

    private fun telecom(context: Context): TelecomManager = context.getSystemService(TelecomManager::class.java)

    /** Answers the ringing call [sbn] is about. */
    @Suppress("DEPRECATION")   // acceptRingingCall: still the only way for an app that isn't the phone app
    @SuppressLint("MissingPermission")
    fun answer(context: Context, sbn: StatusBarNotification?, send: (PendingIntent) -> Unit): Boolean {
        val n = sbn?.notification
        val intent = n?.let { pending(it, EXTRA_ANSWER_INTENT) ?: button(it, ANSWER_WORDS) }
        if (intent != null) return runCatching { send(intent) }.isSuccess
        if (!has(context, Manifest.permission.ANSWER_PHONE_CALLS)) return false
        return runCatching { telecom(context).acceptRingingCall() }.isSuccess
    }

    /** Declines the ringing call [sbn] is about, or hangs up the one in progress. */
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun decline(context: Context, sbn: StatusBarNotification?, send: (PendingIntent) -> Unit): Boolean {
        val n = sbn?.notification
        val intent = n?.let { pending(it, EXTRA_DECLINE_INTENT) ?: pending(it, EXTRA_HANG_UP_INTENT) ?: button(it, DECLINE_WORDS) }
        if (intent != null && runCatching { send(intent) }.isSuccess) return true
        if (Build.VERSION.SDK_INT < 28 || !has(context, Manifest.permission.ANSWER_PHONE_CALLS)) return false
        return runCatching { telecom(context).endCall() }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    fun text(context: Context, number: String, message: String): Boolean {
        if (!canText(context, number)) return false
        return runCatching {
            val sms = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
            val parts = sms.divideMessage(message)
            if (parts.size == 1) sms.sendTextMessage(number, null, message, null, null)
            else sms.sendMultipartTextMessage(number, null, parts, null, null)
        }.isSuccess
    }

    /** Starts a call to [number] (the phone's own call screen comes up). */
    @SuppressLint("MissingPermission")
    fun dial(context: Context, number: String): Boolean {
        if (!has(context, Manifest.permission.CALL_PHONE) || !looksLikeNumber(number)) return false
        return runCatching {
            telecom(context).placeCall(Uri.fromParts("tel", number, null), Bundle())
        }.isSuccess
    }

    /** The phone's contacts that have a number: names and numbers (with their labels), nothing else. */
    fun contacts(context: Context): List<Contact> {
        if (!has(context, Manifest.permission.READ_CONTACTS)) return emptyList()
        val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        // contact id → name, numbers, their digits
        val byContact = LinkedHashMap<Long, Triple<String, MutableList<ContactNumber>, HashSet<String>>>()
        runCatching {
            context.contentResolver.query(phone, arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.TYPE,
                ContactsContract.CommonDataKinds.Phone.LABEL,
            ), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val name = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                    val number = c.getString(2)?.takeIf { it.isNotBlank() } ?: continue
                    val entry = byContact.getOrPut(id) { Triple(name, mutableListOf(), HashSet()) }
                    // the same number written twice ("+30 69…" and "69…" with spaces) is one row
                    if (!entry.third.add(number.filter(Char::isDigit))) continue
                    val label = ContactsContract.CommonDataKinds.Phone.getTypeLabel(context.resources, c.getInt(3), c.getString(4))?.toString()
                    entry.second += ContactNumber(number, label)
                }
            }
        }
        return byContact.values.map { Contact(it.first, it.second) }
    }

    /** What the call log's [type] is for the PC; null for what isn't a call to show (voicemail, blocked). */
    fun past(type: Int): String? = when (type) {
        CallLog.Calls.INCOMING_TYPE, CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> PastCall.IN
        CallLog.Calls.OUTGOING_TYPE -> PastCall.OUT
        CallLog.Calls.MISSED_TYPE -> PastCall.MISSED
        CallLog.Calls.REJECTED_TYPE -> PastCall.DECLINED
        else -> null
    }

    /** The last calls, the newest first; none while "Calls on the PC" is off or the call log isn't allowed. */
    fun recent(context: Context): List<PastCall> {
        if (!Store.get(context).callAlerts || !has(context, Manifest.permission.READ_CALL_LOG)) return emptyList()
        val calls = ArrayList<PastCall>()
        runCatching {
            val few = CallLog.Calls.CONTENT_URI.buildUpon().appendQueryParameter(CallLog.Calls.LIMIT_PARAM_KEY, "30").build()
            context.contentResolver.query(few, arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.NUMBER_PRESENTATION,
                CallLog.Calls.TYPE, CallLog.Calls.DATE), null, null, "${CallLog.Calls.DATE} DESC")?.use { c ->
                while (c.moveToNext() && calls.size < 20) {
                    val kind = past(c.getInt(3)) ?: continue
                    val number = c.getString(1).orEmpty().takeIf { c.getInt(2) == CallLog.Calls.PRESENTATION_ALLOWED }.orEmpty()
                    calls += PastCall(c.getString(0)?.takeIf { it.isNotBlank() } ?: name(context, number), number, kind, c.getLong(4))
                }
            }
        }
        return calls
    }

    /** Whose number it is, "" when nobody's: the call log doesn't always say. */
    private fun name(context: Context, number: String): String {
        if (number.isEmpty() || !has(context, Manifest.permission.READ_CONTACTS)) return ""
        return runCatching {
            context.contentResolver.query(Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull().orEmpty()
    }

    /** Sends the contacts to the PC when they changed since last time (or a day went by). */
    fun sendContacts(context: Context, api: Api) {
        val store = Store.get(context)
        if (!store.callAlerts || !has(context, Manifest.permission.READ_CONTACTS)) return
        val list = contacts(context)
        val hash = list.hashCode().toString()
        if (hash == store.contactsSent && System.currentTimeMillis() - store.contactsSentAt < 24 * 3600_000L) return
        runCatching { api.contacts(list) }.onSuccess {
            store.contactsSent = hash
            store.contactsSentAt = System.currentTimeMillis()
        }
    }
}
