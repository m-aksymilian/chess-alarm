package app.chessalarm

import app.chessalarm.alarm.CheckAction
import app.chessalarm.alarm.CheckStep
import app.chessalarm.alarm.StillAwakePlanner
import app.chessalarm.data.CheckStage
import app.chessalarm.data.StillAwakeConfig
import app.chessalarm.data.StillAwakeSeries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.random.Random

/**
 * Randomised stress test of the still-awake check: thousands of mornings of random alarm firings,
 * answers, reboots, re-ring endings and clashing alarms. After every event the invariants that make
 * the check reliable must hold.
 */
class StillAwakeFuzzTest {

    /** A tiny model of the phone: the one wake-up alarm, the prompt, and the re-ring. */
    private class Phone(var now: Long) {
        var series: StillAwakeSeries? = null
        var wakeUp: Long? = null
        var prompt = false
        var ringing = false // persisted like ActiveRing: survives reboots until the ring ends
        var otherAlarm = false
        var rings = 0

        fun apply(step: CheckStep) {
            series = step.series
            for (a in step.actions) when (a) {
                is CheckAction.Schedule -> wakeUp = a.atMs
                CheckAction.Unschedule -> wakeUp = null
                CheckAction.ShowPrompt -> prompt = true
                CheckAction.ClearPrompt -> prompt = false
                CheckAction.Ring -> { if (!ringing) rings++; ringing = true }
            }
        }

        fun check(where: String) {
            val s = series
            if (s == null) {
                if (wakeUp != null) fail("$where: wake-up left behind after the series ended")
                if (prompt) fail("$where: prompt left behind after the series ended")
                return
            }
            when (s.stage) {
                CheckStage.WAITING -> {
                    if (wakeUp != s.dueAtMs) fail("$where: waiting but wake-up=$wakeUp, due=${s.dueAtMs}")
                    if (prompt) fail("$where: prompt shown while waiting")
                }
                CheckStage.ASKING -> {
                    if (wakeUp != s.dueAtMs) fail("$where: asking but no deadline wake-up")
                    if (!prompt) fail("$where: asking but no prompt")
                }
                CheckStage.RINGING -> if (!ringing) fail("$where: check missed but nothing is ringing")
            }
            if (s.passesLeft < 1) fail("$where: passesLeft=${s.passesLeft}")
            if (s.misses > s.config.maxMisses.coerceAtLeast(1)) fail("$where: misses beyond the limit")
        }
    }

    private fun morning(seed: Long, answerChance: Double) {
        val r = Random(seed)
        val cfg = StillAwakeConfig(
            delayMin = r.nextInt(1, 6), responseSec = r.nextInt(15, 120), checks = r.nextInt(1, 4), maxMisses = r.nextInt(1, 5),
        )
        val p = Phone(1_800_000_000_000L + r.nextLong(0, 1_000_000_000))
        p.apply(StillAwakePlanner.start(cfg, p.now, seed))
        p.check("start")
        var events = 0
        while (p.series != null) {
            events++
            if (events > 500) fail("seed $seed: series never ended (${p.series})")
            when (r.nextInt(100)) {
                in 0..44 -> { // the scheduled wake-up fires (possibly a bit late)
                    val at = p.wakeUp
                    if (at != null) {
                        p.now = maxOf(p.now, at) + r.nextLong(0, 3000)
                        p.wakeUp = null
                        p.apply(StillAwakePlanner.due(p.series!!, p.now, p.otherAlarm))
                    } else if (p.series?.stage == CheckStage.RINGING) {
                        // Nothing scheduled while ringing: the ring ends at some point.
                        p.now += r.nextLong(5_000, 120_000)
                        p.ringing = false
                        p.apply(StillAwakePlanner.reRingEnded(p.series!!, p.now, emergencyExit = r.nextInt(30) == 0))
                    }
                }
                in 45..64 -> if (r.nextDouble() < answerChance && p.series != null) { // the user answers
                    p.now += r.nextLong(0, 90_000)
                    p.apply(StillAwakePlanner.answer(p.series!!, p.now))
                }
                in 65..74 -> { // reboot / force-stop: the alarm and prompt are gone, the phone comes back later
                    p.wakeUp = null
                    p.prompt = false
                    p.now += r.nextLong(0, 20 * 60_000)
                    p.apply(StillAwakePlanner.recover(p.series!!, p.now, ringActive = p.ringing, otherAlarmRinging = p.otherAlarm))
                }
                in 75..89 -> if (p.ringing && p.series?.stage == CheckStage.RINGING) { // the re-ring ends
                    p.now += r.nextLong(5_000, 180_000)
                    p.ringing = false
                    p.apply(StillAwakePlanner.reRingEnded(p.series!!, p.now, emergencyExit = r.nextInt(30) == 0))
                }
                else -> p.otherAlarm = !p.otherAlarm && r.nextInt(3) == 0 // another alarm starts/stops ringing
            }
            p.check("seed $seed event $events")
        }
        assertNull(p.wakeUp)
    }

    @Test fun twoThousandRandomMorningsKeepEveryInvariant() {
        // FUZZ_MORNINGS=100000 for a deeper local run.
        val n = System.getenv("FUZZ_MORNINGS")?.toLongOrNull() ?: 2000L
        for (seed in 1L..n) morning(seed, answerChance = listOf(0.0, 0.3, 0.5, 0.9)[(seed % 4).toInt()])
    }

    @Test fun someoneWhoNeverAnswersIsRungUntilTheLimit() {
        for (seed in 1L..300L) {
            val r = Random(seed)
            val cfg = StillAwakeConfig(checks = r.nextInt(1, 4), maxMisses = r.nextInt(1, 6))
            val p = Phone(1_800_000_000_000L)
            p.apply(StillAwakePlanner.start(cfg, p.now, seed))
            var guard = 0
            while (p.series != null && guard++ < 100) {
                val s = p.series!!
                if (s.stage == CheckStage.RINGING) {
                    p.now += 60_000
                    p.ringing = false
                    p.apply(StillAwakePlanner.reRingEnded(s, p.now, false))
                } else {
                    p.now = p.wakeUp!!
                    p.wakeUp = null
                    p.apply(StillAwakePlanner.due(s, p.now, false))
                }
                p.check("seed $seed")
            }
            assertNull("seed $seed ended", p.series)
            assertEquals("seed $seed: rang once per missed check", cfg.maxMisses, p.rings)
        }
    }

    @Test fun someoneWhoAlwaysAnswersIsNeverRung() {
        for (seed in 1L..300L) {
            val r = Random(seed)
            val cfg = StillAwakeConfig(checks = r.nextInt(1, 6), responseSec = r.nextInt(15, 300))
            val p = Phone(1_800_000_000_000L)
            p.apply(StillAwakePlanner.start(cfg, p.now, seed))
            var passed = 0
            while (p.series != null) {
                p.now = p.wakeUp!!
                p.wakeUp = null
                p.apply(StillAwakePlanner.due(p.series!!, p.now, false))
                p.now += r.nextLong(0, cfg.responseSec * 1000L)
                val step = StillAwakePlanner.answer(p.series!!, p.now)
                assertTrue("seed $seed: in-time answer accepted", step.accepted)
                p.apply(step)
                passed++
                p.check("seed $seed")
            }
            assertEquals(0, p.rings)
            assertEquals(cfg.checks, passed)
        }
    }
}
