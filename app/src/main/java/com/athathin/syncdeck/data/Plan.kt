package com.athathin.syncdeck.data

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.Serializable

/** Names never synced, the same rules as the PC's (Tree.cs). */
object Names {
    const val PART_PREFIX = ".syncdeck-"

    private val skippedFiles = setOf("desktop.ini", "thumbs.db", "ehthumbs.db", ".ds_store")
    private val skippedFolders = setOf("\$recycle.bin", "system volume information", ".thumbnails", ".trash", ".trashes", ".syncdeck")
    private val skippedEndings = listOf(".tmp", ".crdownload", ".partial", ".!ut")
    private val skippedStarts = listOf(PART_PREFIX, "~\$", ".~lock.", ".trashed-", ".pending-")
    private val invalid = "<>:\"\\|?*".toSet()
    private val reserved = setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }

    fun skipFile(name: String): Boolean {
        val n = name.lowercase(Locale.ROOT)
        return n in skippedFiles || skippedStarts.any { n.startsWith(it) } || skippedEndings.any { n.endsWith(it) }
    }

    fun skipFolder(name: String): Boolean {
        val n = name.lowercase(Locale.ROOT)
        return n in skippedFolders || n.startsWith(PART_PREFIX)
    }

    /** Whether Windows can hold this path ("a/b.jpg"): files with other names stay on the phone (and are counted as not synced). */
    fun windowsCanHold(path: String): Boolean = path.split('/').all { part ->
        part.isNotEmpty() && part.length <= 255 && part != "." && part != ".." &&
            part.none { it in invalid || it.code < 32 } && !part.endsWith(' ') && !part.endsWith('.') &&
            part.substringBefore('.').trimEnd().uppercase(Locale.ROOT) !in reserved
    }

    /** "photo.jpg" → "photo (phone copy 2026-12-11 1530).jpg": the phone's version when both sides changed a file. */
    fun conflictName(path: String, now: LocalDateTime = LocalDateTime.now(), taken: (String) -> Boolean = { false }): String {
        val slash = path.lastIndexOf('/')
        val dir = if (slash >= 0) path.substring(0, slash + 1) else ""
        val name = path.substring(slash + 1)
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        val at = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm"))
        // (renaming onto a file that's there would replace it)
        return generateSequence(1) { it + 1 }.map { "$dir$stem (phone copy $at${if (it > 1) " $it" else ""})$ext" }.first { !taken(it) }
    }

    /** The key two paths share when Windows would see them as one file (it ignores case). */
    fun key(path: String) = path.lowercase(Locale.ROOT)
}

/** A file as one side has it. */
data class Side(val path: String, val size: Long, val mtime: Long) {
    val state get() = "$size:$mtime"

    /** Whether [file] is still as it was listed (not edited since). */
    fun isStill(file: File) = file.length() == size && file.lastModified() == mtime
}

/** What both sides looked like after the last sync of a file: what "changed" is measured against. */
@Serializable
data class Base(val p: String, val ls: Long, val lm: Long, val rs: Long, val rm: Long)

sealed class Step {
    abstract val path: String

    /** Copy the PC's file to the phone ([local] is the phone's file now, null if none: it goes to the bin first). */
    data class Download(override val path: String, val remote: Side, val local: Side?) : Step()
    /** Copy the phone's file to the PC; the PC checks it still has [expect] ("size:ms" or "none"). */
    data class Upload(override val path: String, val local: Side, val expect: String) : Step()
    /** Remove the phone's file (into the phone's bin): it was removed on the PC. */
    data class RemoveLocal(override val path: String, val local: Side) : Step()
    /** Remove the PC's file (into the PC's restore bin): it was removed on the phone. */
    data class RemoveRemote(override val path: String, val remote: Side) : Step()
    /** Both changed: the phone's copy gets a new name (and goes up as a new file), then the PC's comes down. */
    data class Conflict(override val path: String, val local: Side, val remote: Side) : Step()
    /** Both have a file of the same size and no history: compare contents before deciding. */
    data class Compare(override val path: String, val local: Side, val remote: Side, val then: Step) : Step()
    /** Nothing to copy, the sides already agree: remember them. */
    data class Remember(override val path: String, val local: Side, val remote: Side) : Step()
    /** The file is gone from both sides (or no longer followed): forget it. */
    data class Forget(override val path: String) : Step()
    /** The phone has a file Windows can't name: it stays on the phone. */
    data class BadName(override val path: String) : Step()
}

/**
 * Deciding what a sync does, file by file, from the phone's files, the PC's and what both had after the last sync. No I/O, so
 * it can be tested. The rules:
 *  - Both ways: a change on one side goes to the other; a removal too (into a bin there). Changed on both: both are kept (the
 *    phone's under a "phone copy" name). Removed on one side but changed on the other: the changed file wins.
 *  - One way: only the sending side's new and changed files go over. Removals go over only with "mirror removals". The
 *    receiving side's own changes are left alone (until the sending side changes that file again).
 *  - First meeting (no history) of two files of the same size: compared by content, so an already-copied folder isn't copied again.
 */
object Planner {
    fun plan(direction: String, mirror: Boolean, local: List<Side>, remote: List<Side>, base: Map<String, Base>): List<Step> {
        val l = local.associateBy { Names.key(it.path) }
        val r = remote.associateBy { Names.key(it.path) }
        val b = base.mapKeys { Names.key(it.key) }
        val keys = (l.keys + r.keys + b.keys).toSortedSet()
        val steps = ArrayList<Step>()
        for (k in keys) {
            val step = decide(direction, mirror, l[k], r[k], b[k]) ?: continue
            steps += step
        }
        return steps
    }

    /** The steps that aren't about files in a folder one side couldn't read ([unread]): those files are unknown, not removed. */
    fun known(steps: List<Step>, unread: Collection<String>): List<Step> {
        if (unread.isEmpty()) return steps
        val under = unread.map { Names.key(it) + "/" }
        return steps.filter { step -> Names.key(step.path).let { p -> under.none { p.startsWith(it) } } }
    }

    private fun localChanged(l: Side?, b: Base?) = when {
        b == null -> l != null
        l == null -> true
        else -> l.size != b.ls || l.mtime != b.lm
    }

    private fun remoteChanged(r: Side?, b: Base?) = when {
        b == null -> r != null
        r == null -> true
        else -> r.size != b.rs || r.mtime != b.rm
    }

    private fun decide(direction: String, mirror: Boolean, l: Side?, r: Side?, b: Base?): Step? {
        val path = l?.path ?: r?.path ?: b!!.p
        if (l == null && r == null) return if (b != null) Step.Forget(path) else null
        val lc = localChanged(l, b)
        val rc = remoteChanged(r, b)
        if (!lc && !rc) return null
        val toPc = direction != Direction.TO_PHONE
        val toPhone = direction != Direction.TO_PC
        val both = direction == Direction.BOTH

        // never met: both have it
        if (b == null && l != null && r != null) {
            val winner: Step = when {
                both -> Step.Conflict(path, l, r)
                toPhone -> Step.Download(r.path, r, l)
                else -> upload(l, r)
            }
            return if (l.size == r.size) Step.Compare(path, l, r, winner) else winner
        }

        if (lc && !rc) {
            if (!toPc) return null   // the phone's own changes stay on the phone
            return when {
                l != null -> upload(l, r)
                r != null && (both || mirror) -> Step.RemoveRemote(r.path, r)
                else -> Step.Forget(path)
            }
        }
        if (rc && !lc) {
            if (!toPhone) return null
            return when {
                r != null -> Step.Download(r.path, r, l)
                l != null && (both || mirror) -> Step.RemoveLocal(l.path, l)
                else -> Step.Forget(path)
            }
        }

        // changed on both sides since the last sync
        return when {
            l == null && r == null -> Step.Forget(path)
            l == null -> if (toPhone) Step.Download(r!!.path, r, null) else Step.Forget(path)
            r == null -> if (toPc) upload(l, null) else Step.Forget(path)
            both -> if (l.size == r.size) Step.Compare(path, l, r, Step.Conflict(path, l, r)) else Step.Conflict(path, l, r)
            toPhone -> Step.Download(r.path, r, l)
            else -> upload(l, r)
        }
    }

    private fun upload(l: Side, r: Side?): Step =
        if (!Names.windowsCanHold(l.path)) Step.BadName(l.path) else Step.Upload(r?.path ?: l.path, l, r?.state ?: "none")
}
