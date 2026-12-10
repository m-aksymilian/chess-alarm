package app.chessalarm

import app.chessalarm.alarm.CheckAction
import app.chessalarm.alarm.CheckStep
import app.chessalarm.alarm.StillAwakePlanner
import app.chessalarm.data.CheckStage
import app.chessalarm.data.StillAwakeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StillAwakePlannerTest {
    private val min = 60_000L
    private val cfg = StillAwakeConfig(delayMin = 3, responseSec = 60, checks = 2, maxMisses = 3)
    private val t0 = 1_000_000_000L

    private fun started() = StillAwakePlanner.start(cfg, t0, seed = 42).series!!

    private fun CheckStep.has(a: CheckAction) = actions.contains(a)
    private fun CheckStep.rings() = has(CheckAction.Ring)
    private fun CheckStep.scheduledAt(): Long? = actions.filterIsInstance<CheckAction.Schedule>().lastOrNull()?.atMs

    @Test fun startWaitsThenAsks() {
        val step = StillAwakePlanner.start(cfg, t0, 42)
        val s = step.series!!
        assertEquals(CheckStage.WAITING, s.stage)
        assertEquals(t0 + 3 * min, s.dueAtMs)
        assertEquals(t0 + 3 * min, step.scheduledAt())

        val ask = StillAwakePlanner.due(s, t0 + 3 * min, otherAlarmRinging = false)
        assertEquals(CheckStage.ASKING, ask.series!!.stage)
        assertTrue(ask.has(CheckAction.ShowPrompt))
        assertEquals("deadline set", t0 + 4 * min, ask.scheduledAt())
    }

    @Test fun answeringInTimePassesAndSchedulesTheNextCheck() {
        val asking = StillAwakePlanner.due(started(), t0 + 3 * min, false).series!!
        val step = StillAwakePlanner.answer(asking, t0 + 3 * min + 30_000)
        assertTrue(step.accepted)
        val next = step.series!!
        assertEquals(CheckStage.WAITING, next.stage)
        assertEquals(1, next.passesLeft)
        assertEquals(2, next.checkNumber)
        assertTrue(step.has(CheckAction.ClearPrompt))
        // Second check passes too: series done, wake-up removed.
        val ask2 = StillAwakePlanner.due(next, next.dueAtMs, false).series!!
        val done = StillAwakePlanner.answer(ask2, ask2.dueAtMs - 1)
        assertTrue(done.accepted)
        assertNull(done.series)
        assertTrue(done.has(CheckAction.Unschedule))
    }

    @Test fun answeringLateDoesNotCount() {
        val asking = StillAwakePlanner.due(started(), t0 + 3 * min, false).series!!
        val late = StillAwakePlanner.answer(asking, asking.dueAtMs + 1)
        assertFalse(late.accepted)
        assertEquals(asking, late.series)
        assertTrue(late.actions.isEmpty())
    }

    @Test fun answeringWhenNotAskingDoesNotCount() {
        val waiting = started()
        assertFalse(StillAwakePlanner.answer(waiting, t0 + 1000).accepted)
        val ringing = StillAwakePlanner.due(StillAwakePlanner.due(waiting, t0 + 3 * min, false).series!!, t0 + 4 * min, false).series!!
        assertFalse("answering after the re-ring started is too late", StillAwakePlanner.answer(ringing, t0 + 4 * min).accepted)
    }

    @Test fun missingTheDeadlineRingsAndDoesNotCountAsAPass() {
        val asking = StillAwakePlanner.due(started(), t0 + 3 * min, false).series!!
        val miss = StillAwakePlanner.due(asking, asking.dueAtMs, false)
        assertTrue(miss.rings())
        assertTrue(miss.has(CheckAction.ClearPrompt))
        val ringing = miss.series!!
        assertEquals(CheckStage.RINGING, ringing.stage)
        assertEquals(1, ringing.misses)
        assertEquals("a miss is not a pass", 2, ringing.passesLeft)

        // Skipping/solving the re-ring leads to another check, not the end.
        val after = StillAwakePlanner.reRingEnded(ringing, t0 + 10 * min, emergencyExit = false)
        assertEquals(CheckStage.WAITING, after.series!!.stage)
        assertEquals(t0 + 13 * min, after.scheduledAt())
        assertEquals(2, after.series!!.passesLeft)
    }

    @Test fun singleCheckCannotBeEscapedBySkippingTheReRing() {
        val one = StillAwakePlanner.start(cfg.copy(checks = 1), t0, 1).series!!
        val asking = StillAwakePlanner.due(one, one.dueAtMs, false).series!!
        val ringing = StillAwakePlanner.due(asking, asking.dueAtMs, false).series!!
        val after = StillAwakePlanner.reRingEnded(ringing, asking.dueAtMs + 30_000, false).series
        assertTrue("still checking after a skipped re-ring", after != null && after.stage == CheckStage.WAITING)
    }

    @Test fun givesUpAfterMaxMisses() {
        var s = started()
        var now = t0
        repeat(3) { i ->
            now = s.dueAtMs
            s = StillAwakePlanner.due(s, now, false).series!! // ask
            now = s.dueAtMs
            s = StillAwakePlanner.due(s, now, false).series!! // miss -> ring
            assertEquals(i + 1, s.misses)
            val end = StillAwakePlanner.reRingEnded(s, now + min, false)
            if (i < 2) s = end.series!! else assertNull("stops after 3 misses", end.series)
        }
    }

    @Test fun emergencyExitEndsTheSeries() {
        val asking = StillAwakePlanner.due(started(), t0 + 3 * min, false).series!!
        val ringing = StillAwakePlanner.due(asking, asking.dueAtMs, false).series!!
        val end = StillAwakePlanner.reRingEnded(ringing, t0 + 5 * min, emergencyExit = true)
        assertNull(end.series)
        assertTrue(end.has(CheckAction.Unschedule))
    }

    @Test fun waitsWhileAnotherAlarmIsRinging() {
        val s = started()
        val step = StillAwakePlanner.due(s, s.dueAtMs, otherAlarmRinging = true)
        assertEquals(CheckStage.WAITING, step.series!!.stage)
        assertEquals(s.dueAtMs + StillAwakePlanner.POSTPONE_MS, step.scheduledAt())
        assertFalse(step.has(CheckAction.ShowPrompt))
        // The deadline also waits rather than being lost in a ring that's already busy.
        val asking = StillAwakePlanner.due(s, s.dueAtMs, false).series!!
        val wait = StillAwakePlanner.due(asking, asking.dueAtMs, otherAlarmRinging = true)
        assertFalse(wait.rings())
        assertEquals(CheckStage.ASKING, wait.series!!.stage)
    }

    @Test fun rebootWhileAskingDuringAnotherAlarmKeepsThePromptAnswerable() {
        val asking = StillAwakePlanner.due(started(), t0 + 3 * min, false).series!!
        // Phone restarts after the deadline while another alarm is ringing: wait, but show the prompt again.
        val step = StillAwakePlanner.recover(asking, asking.dueAtMs + min, ringActive = false, otherAlarmRinging = true)
        assertEquals(CheckStage.ASKING, step.series!!.stage)
        assertTrue(step.has(CheckAction.ShowPrompt))
        assertFalse(step.rings())
    }

    @Test fun earlyWakeUpIsRescheduledNotActedOn() {
        val s = started()
        val step = StillAwakePlanner.due(s, s.dueAtMs - 5 * min, false)
        assertEquals(s, step.series)
        assertEquals(listOf<CheckAction>(CheckAction.Schedule(s.dueAtMs)), step.actions)
    }

    // ------------------------------------------------------------------------------ recovery

    @Test fun recoverBeforeDueJustRestoresTheWakeUp() {
        val s = started()
        val step = StillAwakePlanner.recover(s, t0 + min, ringActive = false, otherAlarmRinging = false)
        assertEquals(s, step.series)
        assertEquals(s.dueAtMs, step.scheduledAt())
    }

    @Test fun rebootDuringWaitAsksAsSoonAsThePhoneIsBack() {
        val s = started()
        val step = StillAwakePlanner.recover(s, t0 + 20 * min, ringActive = false, otherAlarmRinging = false)
        assertEquals(CheckStage.ASKING, step.series!!.stage)
        assertTrue(step.has(CheckAction.ShowPrompt))
        assertEquals("full answer time from now", t0 + 21 * min, step.scheduledAt())
    }

    @Test fun turningThePhoneOffWhileBeingAskedRingsWhenItComesBack() {
        val asking = StillAwakePlanner.due(started(), t0 + 3 * min, false).series!!
        val step = StillAwakePlanner.recover(asking, t0 + 30 * min, ringActive = false, otherAlarmRinging = false)
        assertTrue(step.rings())
        assertEquals(CheckStage.RINGING, step.series!!.stage)
    }

    @Test fun recoverWhileStillAskingShowsThePromptAgain() {
        val asking = StillAwakePlanner.due(started(), t0 + 3 * min, false).series!!
        val step = StillAwakePlanner.recover(asking, t0 + 3 * min + 10_000, ringActive = false, otherAlarmRinging = false)
        assertTrue(step.has(CheckAction.ShowPrompt))
        assertEquals(asking.dueAtMs, step.scheduledAt())
    }

    @Test fun forceStopDuringReRingRingsAgain() {
        val asking = StillAwakePlanner.due(started(), t0 + 3 * min, false).series!!
        val ringing = StillAwakePlanner.due(asking, asking.dueAtMs, false).series!!
        assertTrue(StillAwakePlanner.recover(ringing, t0 + 6 * min, ringActive = false, otherAlarmRinging = false).rings())
        assertTrue(StillAwakePlanner.recover(ringing, t0 + 6 * min, ringActive = true, otherAlarmRinging = false).actions.isEmpty())
    }

    @Test fun staleSeriesIsDropped() {
        val s = started()
        val step = StillAwakePlanner.recover(s, t0 + StillAwakePlanner.STALE_AFTER_MS + 1, false, false)
        assertNull(step.series)
        assertFalse(step.rings())
    }

    @Test fun settingsAreFrozenWhenTheSeriesStarts() {
        val s = started()
        // Whatever Settings say later, the running series keeps its own copy.
        assertEquals(cfg, s.config)
        val asking = StillAwakePlanner.due(s, s.dueAtMs, false).series!!
        assertEquals(cfg, asking.config)
    }

    @Test fun eachCheckHasItsOwnCode() {
        val s = started()
        val c1 = StillAwakePlanner.code(s)
        assertEquals(4, c1.length)
        assertEquals("stable within a check", c1, StillAwakePlanner.code(s))
        val codes = (1..20).map { StillAwakePlanner.code(s.copy(checkNumber = it)) }.toSet()
        assertTrue("codes vary between checks", codes.size > 10)
        assertNotEquals(StillAwakePlanner.code(s), StillAwakePlanner.code(s.copy(seed = 43)))
    }

    @Test fun nonsenseConfigIsClamped() {
        val s = StillAwakePlanner.start(StillAwakeConfig(delayMin = 0, responseSec = 0, checks = 0, maxMisses = 0), t0, 1).series!!
        assertEquals(t0 + min, s.dueAtMs)
        assertEquals(1, s.passesLeft)
        val asking = StillAwakePlanner.due(s, s.dueAtMs, false).series!!
        assertEquals(s.dueAtMs + 10_000, asking.dueAtMs)
    }
}
