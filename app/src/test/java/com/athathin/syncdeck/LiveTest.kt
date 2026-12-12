package com.athathin.syncdeck

import com.athathin.syncdeck.data.Api
import com.athathin.syncdeck.data.PcException
import com.athathin.syncdeck.data.Syncer
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The phone's side of the wire against the real PC server. Runs only when SYNCDECK_LIVE="code folderId" names a test server
 * on 127.0.0.1:47868 (see CLAUDE.md, "Testing"): pairs, lists, downloads, uploads, compares, removes, sends, fetches.
 */
class LiveTest {
    @Test
    fun talksToTheRealPcServer() {
        val live = System.getenv("SYNCDECK_LIVE")
        assumeTrue("no live PC server", !live.isNullOrBlank())
        val (code, folder) = live!!.trim().split(' ')
        val pc = Api.pairWithCode("127.0.0.1", 47868, code, "Live test phone")
        val api = Api(pc)

        val state = api.state()
        assertTrue(state.folders.any { it.id == folder })
        val waiting = state.waiting.single()
        assertEquals("out ü.txt", waiting.name)

        val listing = api.list(folder)
        val entry = listing.entries.single { it.p == "from pc.txt" }
        val tmp = Files.createTempDirectory("syncdeck-live").toFile()
        val got = File(tmp, "got.part")
        val mtime = api.download(folder, entry.p, got)
        assertEquals("hello from the pc", got.readText())
        assertEquals(entry.m, mtime)
        assertEquals(Syncer.sha256(got), api.hash(folder, entry.p))

        val mine = File(tmp, "phone.jpg").apply { writeText("from the phone ü") }
        val put = api.upload(folder, "Phone pics/äö #1 & co.jpg", mine, 1_700_000_000_000, "none")
        assertEquals(mine.length(), put.s)
        assertEquals(1_700_000_000_000, put.m)
        assertTrue(api.list(folder).entries.any { it.p == "Phone pics/äö #1 & co.jpg" && it.s == mine.length() })

        try {
            api.upload(folder, "from pc.txt", mine, 1, "none")
            throw AssertionError("the PC took a file over one it has")
        } catch (e: PcException) {
            assertEquals(409, e.code)
        }
        api.delete(folder, "Phone pics/äö #1 & co.jpg", "${put.s}:${put.m}")
        assertTrue(api.list(folder).entries.none { it.p.startsWith("Phone pics/") })

        val out = File(tmp, "out.part")
        api.fetchWaiting(waiting.id, out)
        assertEquals("for the phone", out.readText())
        api.doneWaiting(waiting.id)
        assertTrue(api.state().waiting.isEmpty())

        api.send("shared ü.pdf", mine.length(), 1_700_000_000_000) { mine.inputStream() }
        api.clip("from the phone's clipboard")
        val camera = api.newFolder(null, null, "camera")
        assertEquals(camera, api.newFolder(null, null, "camera"))
        api.report(folder, com.athathin.syncdeck.data.SyncReport(files = 1, up = 1))

        // a long poll answers when something changes
        val rev = api.state().rev
        val t = Thread { Thread.sleep(800); api.clip("wake up") }
        t.start()
        val started = System.currentTimeMillis()
        val next = api.state(rev)
        assertTrue(next.rev != rev || System.currentTimeMillis() - started < 45_000)
        api.unpair()
    }
}
