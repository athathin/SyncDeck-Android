package com.athathin.syncdeck

import com.athathin.syncdeck.data.Base
import com.athathin.syncdeck.data.Direction
import com.athathin.syncdeck.data.Names
import com.athathin.syncdeck.data.PairingLink
import com.athathin.syncdeck.data.PcState
import com.athathin.syncdeck.data.Planner
import com.athathin.syncdeck.data.Side
import com.athathin.syncdeck.data.Step
import com.athathin.syncdeck.data.json
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanTest {
    private fun s(p: String, size: Long = 10, m: Long = 1000) = Side(p, size, m)
    private fun b(p: String, ls: Long = 10, lm: Long = 1000, rs: Long = 10, rm: Long = 2000) = Base(p, ls, lm, rs, rm)
    private fun plan(dir: String, local: List<Side>, remote: List<Side>, base: List<Base> = emptyList(), mirror: Boolean = false) =
        Planner.plan(dir, mirror, local, remote, base.associateBy { Names.key(it.p) })

    @Test
    fun filesInAFolderThatCannotBeReadAreLeftAlone() {
        val steps = plan(Direction.BOTH, listOf(s("Docs/a"), s("Docs2/b")), emptyList(), listOf(b("Docs/a"), b("Docs2/b")))
        assertEquals(2, steps.size)
        assertEquals(listOf("Docs2/b"), Planner.known(steps, listOf("docs")).map { it.path })
        assertEquals(steps, Planner.known(steps, emptyList()))
    }

    @Test
    fun newFilesGoToTheOtherSide() {
        val steps = plan(Direction.BOTH, listOf(s("phone.jpg")), listOf(s("pc.txt")))
        assertEquals(2, steps.size)
        assertTrue(steps.any { it is Step.Upload && it.path == "phone.jpg" && it.expect == "none" })
        assertTrue(steps.any { it is Step.Download && it.path == "pc.txt" && it.local == null })
    }

    @Test
    fun nothingChangedMeansNothingToDo() {
        assertTrue(plan(Direction.BOTH, listOf(s("a", 10, 1000)), listOf(s("a", 10, 2000)), listOf(b("a"))).isEmpty())
    }

    @Test
    fun aChangeOnOneSideTravels() {
        val up = plan(Direction.BOTH, listOf(s("a", 12, 1500)), listOf(s("a", 10, 2000)), listOf(b("a"))).single()
        assertTrue(up is Step.Upload && up.expect == "10:2000")
        val down = plan(Direction.BOTH, listOf(s("a", 10, 1000)), listOf(s("a", 11, 3000)), listOf(b("a"))).single()
        assertTrue(down is Step.Download && down.local != null)
    }

    @Test
    fun removalsTravelBothWays() {
        assertTrue(plan(Direction.BOTH, emptyList(), listOf(s("a", 10, 2000)), listOf(b("a"))).single() is Step.RemoveRemote)
        assertTrue(plan(Direction.BOTH, listOf(s("a", 10, 1000)), emptyList(), listOf(b("a"))).single() is Step.RemoveLocal)
        assertTrue(plan(Direction.BOTH, emptyList(), emptyList(), listOf(b("a"))).single() is Step.Forget)
    }

    @Test
    fun changedOnBothKeepsBoth() {
        val step = plan(Direction.BOTH, listOf(s("a", 12, 1500)), listOf(s("a", 13, 3000)), listOf(b("a"))).single()
        assertTrue(step is Step.Conflict)
        // same size: compare contents first
        val same = plan(Direction.BOTH, listOf(s("a", 20, 1500)), listOf(s("a", 20, 3000)), listOf(b("a"))).single()
        assertTrue(same is Step.Compare && same.then is Step.Conflict)
    }

    @Test
    fun aChangeBeatsARemoval() {
        // removed on the phone, changed on the PC: the PC's comes back
        assertTrue(plan(Direction.BOTH, emptyList(), listOf(s("a", 11, 3000)), listOf(b("a"))).single() is Step.Download)
        // removed on the PC, changed on the phone: the phone's goes up again
        val up = plan(Direction.BOTH, listOf(s("a", 11, 1500)), emptyList(), listOf(b("a"))).single()
        assertTrue(up is Step.Upload && up.expect == "none")
    }

    @Test
    fun firstMeetingComparesSameSizedFiles() {
        val step = plan(Direction.BOTH, listOf(s("a", 10, 1)), listOf(s("a", 10, 2))).single()
        assertTrue(step is Step.Compare)
        val different = plan(Direction.BOTH, listOf(s("a", 10, 1)), listOf(s("a", 11, 2))).single()
        assertTrue(different is Step.Conflict)
    }

    @Test
    fun oneWayToPcLeavesThePcsOwnChangesAlone() {
        // phone → PC: the PC's new file doesn't come down, its change neither
        assertTrue(plan(Direction.TO_PC, emptyList(), listOf(s("pc-only"))).isEmpty())
        assertTrue(plan(Direction.TO_PC, listOf(s("a", 10, 1000)), listOf(s("a", 11, 3000)), listOf(b("a"))).isEmpty())
        // a photo removed on the phone stays on the PC…
        assertTrue(plan(Direction.TO_PC, emptyList(), listOf(s("a", 10, 2000)), listOf(b("a"))).single() is Step.Forget)
        // …unless removals are mirrored
        assertTrue(plan(Direction.TO_PC, emptyList(), listOf(s("a", 10, 2000)), listOf(b("a")), mirror = true).single() is Step.RemoveRemote)
        // first meeting, different: the phone's wins
        val up = plan(Direction.TO_PC, listOf(s("a", 10, 1)), listOf(s("a", 12, 2))).single()
        assertTrue(up is Step.Upload && up.expect == "12:2")
    }

    @Test
    fun oneWayToPhoneLeavesThePhonesOwnChangesAlone() {
        assertTrue(plan(Direction.TO_PHONE, listOf(s("phone-only")), emptyList()).isEmpty())
        assertTrue(plan(Direction.TO_PHONE, emptyList(), listOf(s("a", 10, 2000)), listOf(b("a"))).isEmpty())   // removed on the phone: stays removed
        assertTrue(plan(Direction.TO_PHONE, listOf(s("a", 10, 1000)), emptyList(), listOf(b("a"))).single() is Step.Forget)
        assertTrue(plan(Direction.TO_PHONE, listOf(s("a", 10, 1000)), emptyList(), listOf(b("a")), mirror = true).single() is Step.RemoveLocal)
        // changed on both: the PC's wins
        assertTrue(plan(Direction.TO_PHONE, listOf(s("a", 12, 1500)), listOf(s("a", 13, 3000)), listOf(b("a"))).single() is Step.Download)
    }

    @Test
    fun caseDifferencesAreOneFileAndThePcKeepsItsName() {
        val step = plan(Direction.BOTH, listOf(s("Photo.JPG", 12, 1500)), listOf(s("photo.jpg", 10, 2000)), listOf(b("photo.jpg"))).single()
        assertTrue(step is Step.Upload && step.path == "photo.jpg")
    }

    @Test
    fun namesWindowsCantHoldStayOnThePhone() {
        assertTrue(plan(Direction.BOTH, listOf(s("what?.txt")), emptyList()).single() is Step.BadName)
        assertFalse(Names.windowsCanHold("a/con.txt"))
        assertFalse(Names.windowsCanHold("trailing."))
        assertFalse(Names.windowsCanHold("a//b"))
        assertTrue(Names.windowsCanHold("Holiday 2026/IMG_001.jpg"))
    }

    @Test
    fun bookkeepingFilesAreSkipped() {
        assertTrue(Names.skipFile(".syncdeck-abc.part"))
        assertTrue(Names.skipFile("Thumbs.db"))
        assertTrue(Names.skipFile(".trashed-1700000000-IMG_1.jpg"))
        assertTrue(Names.skipFolder(".thumbnails"))
        assertFalse(Names.skipFile("IMG_1.jpg"))
        assertFalse(Names.skipFile(".nomedia"))
    }

    @Test
    fun conflictCopiesGetADatedName() {
        val at = LocalDateTime.of(2026, 12, 11, 15, 30)
        assertEquals("docs/report (phone copy 2026-12-11 1530).docx", Names.conflictName("docs/report.docx", at))
        assertEquals("README (phone copy 2026-12-11 1530)", Names.conflictName("README", at))
    }

    @Test
    fun thePcsStateReads() {
        val text = """{"rev":"ab","pc":"PC","paused":false,"shareClipboard":true,
            "folders":[{"id":"f1","name":"Photos","direction":"toPc","mirrorDeletes":false,"kind":"camera","owner":"x","rev":"1f","pcPath":"C:\\P"}],
            "clip":{"id":"c1","text":"hi","from":"pc","at":5},"waiting":[{"id":"w","name":"a/b.pdf","size":3}],"extra":1}"""
        val state = json.decodeFromString<PcState>(text)
        assertEquals(Direction.TO_PC, state.folders.single().direction)
        assertEquals("hi", state.clip?.text)
        assertEquals("a/b.pdf", state.waiting.single().name)
    }

    @Test
    fun thePairingLinkReads() {
        val link = PairingLink.parse("syncdeck://pair?v=1&pc=MY-PC&hosts=192.168.1.20%2C10.0.0.5&port=47860&fp=" + "A".repeat(43) + "&s=secret")
        assertNotNull(link)
        assertEquals(listOf("192.168.1.20", "10.0.0.5"), link!!.hosts)
        assertEquals(47860, link.port)
    }
}
