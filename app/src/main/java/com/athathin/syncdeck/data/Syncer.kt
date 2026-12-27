package com.athathin.syncdeck.data

import android.content.Context
import android.media.MediaScannerConnection
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Carries out one folder's sync: lists both sides, lets [Planner] decide, then copies, removes (into bins) and keeps both
 * copies of files changed on both sides. A file that fails is counted and tried again next time; losing the PC stops the
 * whole sync (the rest happens next time). What both sides had is saved as it goes, so a stopped sync loses nothing.
 */
class Syncer(private val context: Context, private val api: Api, private val store: Store) {
    private val bin = PhoneBin.get(context)
    private val scan = ArrayList<String>()

    /** Every file under [root] (skipping the same bookkeeping files as the PC), with paths like "a/b.jpg". Folders that
     *  couldn't be read go in [unread] ("" for the root): their files are unknown, not gone. */
    fun listLocal(root: File, unread: MutableList<String>): List<Side> {
        val out = ArrayList<Side>()
        fun walk(dir: File, rel: String) {
            val items = dir.listFiles() ?: run { unread += rel; return }
            for (f in items) {
                val path = if (rel.isEmpty()) f.name else "$rel/${f.name}"
                if (f.isDirectory) {
                    if (!Names.skipFolder(f.name)) walk(f, path)
                } else if (f.isFile && !Names.skipFile(f.name)) {
                    out += Side(path, f.length(), f.lastModified())
                }
            }
        }
        walk(root, "")
        return out
    }

    fun sync(folder: FolderView, root: File, progress: (String) -> Unit = {}): FolderStatus {
        var up = 0; var down = 0; var removed = 0; var conflicts = 0; var errors = 0
        val skipped = ArrayList<String>()
        var stopped: String? = null

        fun failed(why: String?) = finish(folder, FolderStatus(System.currentTimeMillis(), SyncReport(errors = 1, error = why)))

        val remote = try {
            api.list(folder.id)
        } catch (e: PcException) {
            return failed(e.message)   // this folder can't be synced now; the others still can
        }
        // the PC's side is another folder now: what the old one held says nothing about it
        store.meet(folder.id, remote.path.ifEmpty { folder.pcPath })
        val base = store.base(folder.id)

        if (!root.isDirectory) {
            // a folder that was synced and is gone (renamed, SD card out) isn't made again: empty, it would look like every file
            // in it was removed, and the PC's would go too
            val removes = folder.direction == Direction.BOTH || (folder.direction == Direction.TO_PC && folder.mirrorDeletes)
            if (removes && base.isNotEmpty())
                return failed("The phone folder ${root.path} isn't there (was it renamed, or is the SD card out?).")
            if (!root.mkdirs()) return failed("The phone folder ${root.path} isn't there and couldn't be made.")
        }
        val unread = remote.unread.toMutableList()
        val local = listLocal(root, unread)
        if ("" in unread) return failed("The phone folder ${root.path} couldn't be read.")
        val steps = Planner.known(
            Planner.plan(folder.direction, folder.mirrorDeletes, local, remote.entries.map { Side(it.p, it.s, it.m) }, base), unread)
        val work = steps.count { it !is Step.Remember && it !is Step.Forget }
        var done = 0

        fun key(p: String) = Names.key(p)
        fun remember(path: String, l: Side, r: Side) {
            base[key(path)] = Base(path, l.size, l.mtime, r.size, r.mtime)
        }
        fun stat(f: File, path: String) = Side(path, f.length(), f.lastModified())

        /** Gets the PC's file; [local] is the phone's one it replaces, as listed (null: there was none). */
        fun download(path: String, remoteSide: Side, local: Side?): Side {
            val target = File(root, local?.path ?: path)
            target.parentFile?.mkdirs()
            val part = File(target.parentFile, Names.PART_PREFIX + System.nanoTime().toString(36) + ".part")
            val mtime = try {
                api.download(folder.id, remoteSide.path, part) { bytes -> progress("${folder.name}: ${target.name} ${bytes / 1_048_576} MB") }
            } catch (e: IOException) {
                part.delete()
                throw e
            }
            if (target.exists() && local?.isStill(target) != true) {
                part.delete()
                throw ChangedMeanwhile()
            }
            if (target.exists() && !bin.put(target, folder.name, "Replaced by the PC's copy")) {
                part.delete()
                throw IOException("${target.name} couldn't be replaced on the phone.")
            }
            if (!part.renameTo(target)) {
                part.delete()
                throw IOException("${target.name} couldn't be saved on the phone.")
            }
            target.setLastModified(if (mtime > 0) mtime else remoteSide.mtime)
            scan += target.absolutePath
            down++
            return Side(remoteSide.path, remoteSide.size, if (mtime > 0) mtime else remoteSide.mtime)
        }

        fun upload(path: String, localSide: Side, expect: String) {
            val file = File(root, localSide.path)
            val answer = api.upload(folder.id, path, file, localSide.mtime, expect)
            remember(path, localSide, Side(path, answer.s, answer.m))
            up++
        }

        loop@ for (step in steps) {
            if (step !is Step.Remember && step !is Step.Forget) {
                done++
                if (work > 3) progress("${folder.name}: $done of $work")
            }
            try {
                run(step) { s ->
                    when (s) {
                        is Step.Remember -> remember(s.path, s.local, s.remote)
                        is Step.Forget -> base.remove(key(s.path))
                        is Step.BadName -> skipped += s.path
                        is Step.Upload -> upload(s.path, s.local, s.expect)
                        is Step.Download -> {
                            val r = download(s.path, s.remote, s.local)
                            remember(s.path, stat(File(root, s.local?.path ?: s.path), s.local?.path ?: s.path), r)
                        }
                        is Step.RemoveLocal -> {
                            val f = File(root, s.local.path)
                            if (f.exists() && !s.local.isStill(f)) throw ChangedMeanwhile()
                            if (!bin.put(f, folder.name, "Removed on the PC")) throw IOException("${f.name} couldn't be removed on the phone.")
                            scan += f.absolutePath
                            pruneEmpty(root, f.parentFile)
                            base.remove(key(s.path))
                            removed++
                        }
                        is Step.RemoveRemote -> {
                            api.delete(folder.id, s.remote.path, s.remote.state)
                            base.remove(key(s.path))
                            removed++
                        }
                        is Step.Conflict -> {
                            // the phone's version moves aside under a new name and goes up as a new file; the PC's takes the name
                            val original = File(root, s.local.path)
                            val asidePath = Names.conflictName(s.local.path) { File(root, it).exists() }
                            val aside = File(root, asidePath)
                            if (!original.renameTo(aside)) throw IOException("${original.name} couldn't be renamed on the phone.")
                            scan += original.absolutePath
                            scan += aside.absolutePath
                            conflicts++
                            if (Names.windowsCanHold(asidePath)) upload(asidePath, stat(aside, asidePath), "none") else skipped += asidePath
                            val r = download(s.path, s.remote, null)
                            remember(s.path, stat(original, s.local.path), r)
                        }
                        is Step.Compare -> {
                            val same = runCatching { sha256(File(root, s.local.path)) == api.hash(folder.id, s.remote.path) }
                                .getOrElse { if (it is NotPairedException || it is UnreachableException) throw it else false }
                            if (same) remember(s.path, s.local, s.remote) else throw Retry(s.then)
                        }
                    }
                }
            } catch (e: NotPairedException) {
                throw e
            } catch (e: UnreachableException) {
                stopped = e.message
                break@loop
            } catch (e: PcException) {
                when (e.code) {
                    404 -> if (e.message?.contains("folder") == true) { stopped = e.message; break@loop } else errors++
                    409 -> {}               // changed on the PC meanwhile: next sync sees it
                    422 -> skipped += step.path
                    else -> errors++
                }
            } catch (e: ChangedMeanwhile) {
                // edited on the phone since it was listed: left alone, the next sync sees it
            } catch (e: IOException) {
                errors++
            } catch (e: SecurityException) {
                stopped = "SyncDeck isn't allowed to use the phone's files (Settings › All files access)."
                break@loop
            }
            if (done % 25 == 0) store.saveBase(folder.id, base)
        }
        store.saveBase(folder.id, base)
        if (scan.isNotEmpty()) MediaScannerConnection.scanFile(context, scan.toTypedArray(), null, null)

        val report = SyncReport(base.size, up, down, removed, conflicts, errors + skipped.size,
                                stopped ?: if (skipped.isNotEmpty()) "${skipped.size} file names Windows can't hold stay on the phone" else null)
        return finish(folder, FolderStatus(System.currentTimeMillis(), report, skipped.take(50)))
    }

    private fun finish(folder: FolderView, status: FolderStatus): FolderStatus {
        store.status(folder.id, status)
        runCatching { api.report(folder.id, status.report) }
        return status
    }

    /** The phone's file isn't the one that was listed any more. */
    private class ChangedMeanwhile : IOException()

    /** A Compare that found different contents: do what was planned instead. */
    private class Retry(val step: Step) : RuntimeException()

    private fun run(step: Step, body: (Step) -> Unit) {
        try {
            body(step)
        } catch (r: Retry) {
            body(r.step)
        }
    }

    private fun pruneEmpty(root: File, dir: File?) {
        var d = dir
        val top = root.absolutePath
        while (d != null && d.absolutePath.length > top.length && d.absolutePath.startsWith(top)) {
            if (d.list()?.isNotEmpty() != false) return
            if (!d.delete()) return
            d = d.parentFile
        }
    }

    companion object {
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
