package com.athathin.syncdeck.data

import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

const val DEFAULT_PORT = 47860

/** What /api/info (and the network search) says about a PC. */
@Serializable
data class PcInfo(
    val app: String = "",
    val api: Int = 0,
    val pc: String = "",
    val version: String? = null,
    val port: Int = DEFAULT_PORT,
    val fingerprint: String? = null,
)

@Serializable
data class PairAnswer(val token: String = "", val pc: String = "")

@Serializable
data class ErrorAnswer(val error: String = "")

/** The paired PC: its name, the addresses it was reached at (the one that worked last first), port, pinned certificate, our token. */
@Serializable
data class SavedPc(
    val name: String,
    val hosts: List<String>,
    val port: Int,
    val fingerprint: String,
    val token: String,
)

data class FoundPc(val host: String, val info: PcInfo)

/** Which way a folder syncs (as the PC says it). */
object Direction {
    const val BOTH = "both"
    const val TO_PHONE = "toPhone"
    const val TO_PC = "toPc"

    fun label(d: String) = when (d) {
        TO_PHONE -> "PC → phone"
        TO_PC -> "Phone → PC"
        else -> "Both ways"
    }
}

@Serializable
data class FolderView(
    val id: String,
    val name: String,
    val direction: String = Direction.BOTH,
    val mirrorDeletes: Boolean = false,
    val kind: String = "",
    val owner: String? = null,
    val rev: String = "",
    val pcPath: String = "",
)

@Serializable
data class WaitingView(val id: String, val name: String, val size: Long = 0)

@Serializable
data class ClipView(val id: String, val text: String, val from: String = "", val at: Long = 0)

/** Everything the phone follows on the PC (GET /api/state). */
@Serializable
data class PcState(
    val rev: String = "",
    val pc: String = "",
    val version: String? = null,
    val paused: Boolean = false,
    val shareClipboard: Boolean = true,
    val folders: List<FolderView> = emptyList(),
    val clip: ClipView? = null,
    val waiting: List<WaitingView> = emptyList(),
    /** The PC shows this phone's notifications (an older SyncDeck on the PC doesn't say, and doesn't). */
    val notifications: Boolean = false,
    /** The PC shows calls ringing on this phone (and can start calls). */
    val calls: Boolean = false,
    /** The PC also shows a call in progress (an older SyncDeck would ring for it). */
    val ongoingCalls: Boolean = false,
    /** The PC takes the last calls (POST /api/calls). */
    val recentCalls: Boolean = false,
    /** What was done on the PC to this phone's notifications, for the phone to do too. */
    val commands: List<PcCommand> = emptyList(),
)

/** A call that is over; [name] and [number] are "" when the phone doesn't know them, [at] is when it began (Unix ms). */
@Serializable
data class PastCall(val name: String, val number: String, val kind: String, val at: Long) {
    companion object {
        const val IN = "in"
        const val OUT = "out"
        const val MISSED = "missed"
        const val DECLINED = "declined"
    }
}

/** What the PC wants done: a notification [key] closed, button [action] pressed or [text] replied; a ringing call answered or declined (with [text] sent); [text] called. */
@Serializable
data class PcCommand(val id: String, val kind: String, val key: String, val action: Int = -1, val text: String? = null) {
    /** About a call (one to start, or the ringing one): the PC wants to hear when it couldn't be done. */
    val isCall get() = kind == DIAL || kind == ANSWER || kind == DECLINE || kind == TEXT

    companion object {
        // the kinds (the PC's Mirror.Do uses the same words)
        const val DISMISS = "dismiss"
        const val ACTION = "action"
        const val REPLY = "reply"
        const val ANSWER = "answer"
        const val DECLINE = "decline"
        const val TEXT = "text"
        const val DIAL = "dial"
        const val PHOTOS = "photos"
    }
}

/** A photo or video on this phone as the PC lists it: size, last change and when taken (Unix ms), a video's length (ms). */
@Serializable
data class PhonePhoto(val id: String, val name: String, val s: Long, val m: Long, val t: Long, val v: Boolean, val d: Long = 0)

/** What the PC's Photos page wants: "thumb", "full" or "delete" of [photo]. */
@Serializable
data class PhotoAsk(val id: String, val kind: String, val photo: String)

@Serializable
data class PhotoAsks(val go: Boolean = false, val asks: List<PhotoAsk> = emptyList())

/** A picture or video on the PC. */
@Serializable
data class PcPicture(val id: String, val name: String, val s: Long = 0, val m: Long = 0, val v: Boolean = false) {
    /** Changes when the picture is edited. */
    val key get() = "$id-$m"
}

@Serializable
data class PcPictureList(val folder: String = "", val cloud: Int = 0, val items: List<PcPicture> = emptyList())

/** A button of a notification: its place among the notification's actions, its label, whether it takes a typed reply. */
@Serializable
data class NoteAction(val i: Int, val title: String, val reply: Boolean = false)

/** One of the phone's notifications as the PC gets it; [icon] (the app's) and [picture] (a contact's) are PNGs in base64. */
@Serializable
data class PhoneNote(
    val key: String,
    val app: String,
    val appName: String,
    val title: String? = null,
    val text: String? = null,
    @kotlinx.serialization.SerialName("when") val time: Long = 0,
    val alert: Boolean = true,
    val icon: String? = null,
    val picture: String? = null,
    val actions: List<NoteAction> = emptyList(),
    /** Set when this is a call, ringing or in progress. */
    val call: CallInfo? = null,
    /** A call nobody took, and the number to call back when it is known. */
    val missed: Boolean = false,
    val number: String? = null,
)

/**
 * A call ringing: the caller's number when known, whether the PC may offer Answer, and declining with a text.
 * [ongoing]: one in progress instead, for [lasted] ms by now (-1: nobody has picked up yet, or the app doesn't say).
 */
@Serializable
data class CallInfo(val number: String? = null, val canAnswer: Boolean = false, val canText: Boolean = false,
                    val ongoing: Boolean = false, val lasted: Long = -1)

@Serializable
data class ContactNumber(val n: String, val label: String? = null)

@Serializable
data class Contact(val name: String, val numbers: List<ContactNumber>)

/** One file in a listing: path inside the folder ("a/b.jpg"), size, last change (Unix ms). */
@Serializable
data class Entry(val p: String, val s: Long, val m: Long)

@Serializable
data class Listing(
    val rev: String = "",
    val entries: List<Entry> = emptyList(),
    /** The PC folder listed (an older SyncDeck on the PC doesn't say). */
    val path: String = "",
    /** Folders the PC couldn't read: their files are unknown, not gone. */
    val unread: List<String> = emptyList(),
)

@Serializable
data class PutAnswer(val s: Long, val m: Long)

@Serializable
data class IdAnswer(val id: String = "")

@Serializable
data class HashAnswer(val sha256: String = "")

@Serializable
data class SyncReport(
    val files: Int = 0,
    val up: Int = 0,
    val down: Int = 0,
    val removed: Int = 0,
    val conflicts: Int = 0,
    val errors: Int = 0,
    val error: String? = null,
)

/** The PC no longer knows this phone (it was removed there): pair again. */
class NotPairedException : IOException("This phone isn't paired with SyncDeck on that PC any more.")

/** The PC answered with an error (shown as it is); [code] is the HTTP status. */
class PcException(message: String, val code: Int = 0) : IOException(message)

/** No address of the PC answered (not on the home Wi-Fi, or SyncDeck isn't running there). */
class UnreachableException : IOException("Can't reach the PC. Is the phone on the home Wi-Fi, and SyncDeck running on the PC?")
