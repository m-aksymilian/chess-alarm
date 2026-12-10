package app.chessalarm.alarm

import app.chessalarm.data.CheckStage
import app.chessalarm.data.StillAwakeConfig
import app.chessalarm.data.StillAwakeSeries

/** Something the Android side must do after a planner step. */
sealed interface CheckAction {
    /** Set the single wake-up alarm for [atMs] (replaces any earlier one). */
    data class Schedule(val atMs: Long) : CheckAction

    /** Remove the wake-up alarm. */
    data object Unschedule : CheckAction

    /** Show the "Are you awake?" prompt (full-screen over the lock screen). */
    data object ShowPrompt : CheckAction

    /** Remove the prompt. */
    data object ClearPrompt : CheckAction

    /** Ring the alarm again (the check was missed). */
    data object Ring : CheckAction
}

/** The new series (null = no check running) plus what to do. */
data class CheckStep(
    val series: StillAwakeSeries?,
    val actions: List<CheckAction>,
    /** For [StillAwakePlanner.answer]: whether the answer counted. */
    val accepted: Boolean = false,
)

/**
 * The rules of the "Are you still awake?" check, as a pure state machine:
 *
 * - After an alarm is solved it waits [StillAwakeConfig.delayMin], then asks.
 * - Answering in time counts as a pass. Answering needs a real task (code, hold, mate), never one tap.
 * - Not answering in time re-rings the alarm. A miss never counts as a pass, so skipping the
 *   re-ring just leads to another check. After [StillAwakeConfig.maxMisses] misses it gives up.
 * - Everything is driven by one persisted due time, so a reboot, force-stop or clock change is
 *   recovered by [recover]: overdue steps happen immediately instead of being lost.
 */
object StillAwakePlanner {
    /** A series older than this is dropped instead of recovered (e.g. the phone was off for a day). */
    const val STALE_AFTER_MS = 12 * 60 * 60_000L

    /** If another alarm is ringing when a step is due, try again this much later. */
    const val POSTPONE_MS = 60_000L

    private fun delayMs(c: StillAwakeConfig) = c.delayMin.coerceAtLeast(1) * 60_000L
    private fun responseMs(c: StillAwakeConfig) = c.responseSec.coerceAtLeast(10) * 1000L

    fun start(config: StillAwakeConfig, now: Long, seed: Long): CheckStep {
        val s = StillAwakeSeries(
            stage = CheckStage.WAITING,
            dueAtMs = now + delayMs(config),
            passesLeft = config.checks.coerceAtLeast(1),
            startedAtMs = now,
            seed = seed,
            config = config,
        )
        return CheckStep(s, listOf(CheckAction.ClearPrompt, CheckAction.Schedule(s.dueAtMs)))
    }

    /**
     * The wake-up alarm fired (or [recover] found the series overdue).
     * @param otherAlarmRinging another alarm is ringing right now; the step waits for it.
     */
    fun due(s: StillAwakeSeries, now: Long, otherAlarmRinging: Boolean): CheckStep {
        if (now - s.startedAtMs > STALE_AFTER_MS) return stop()
        // A wake-up that fires early (clock change) is simply set again for the right time.
        if (s.stage != CheckStage.RINGING && now < s.dueAtMs - 1000) return CheckStep(s, listOf(CheckAction.Schedule(s.dueAtMs)))
        if (otherAlarmRinging && s.stage != CheckStage.RINGING) {
            val later = s.copy(dueAtMs = now + POSTPONE_MS)
            // While asking, keep the prompt up (a reboot may have removed it) so it can still be answered.
            val prompt = if (s.stage == CheckStage.ASKING) listOf(CheckAction.ShowPrompt) else emptyList()
            return CheckStep(later, prompt + CheckAction.Schedule(later.dueAtMs))
        }
        return when (s.stage) {
            CheckStage.WAITING -> {
                val asking = s.copy(stage = CheckStage.ASKING, dueAtMs = now + responseMs(s.config))
                CheckStep(asking, listOf(CheckAction.ShowPrompt, CheckAction.Schedule(asking.dueAtMs)))
            }
            CheckStage.ASKING -> {
                val ringing = s.copy(stage = CheckStage.RINGING, dueAtMs = now, misses = s.misses + 1)
                CheckStep(ringing, listOf(CheckAction.ClearPrompt, CheckAction.Unschedule, CheckAction.Ring))
            }
            // Already ringing: make sure the ring is actually running.
            CheckStage.RINGING -> CheckStep(s, listOf(CheckAction.Ring))
        }
    }

    /** The user completed the answer task. Only counts while asking and before the deadline. */
    fun answer(s: StillAwakeSeries, now: Long): CheckStep {
        if (s.stage != CheckStage.ASKING || now > s.dueAtMs) return CheckStep(s, emptyList(), accepted = false)
        val left = s.passesLeft - 1
        if (left <= 0) return CheckStep(null, listOf(CheckAction.ClearPrompt, CheckAction.Unschedule), accepted = true)
        val next = s.copy(
            stage = CheckStage.WAITING,
            dueAtMs = now + delayMs(s.config),
            passesLeft = left,
            checkNumber = s.checkNumber + 1,
        )
        return CheckStep(next, listOf(CheckAction.ClearPrompt, CheckAction.Schedule(next.dueAtMs)), accepted = true)
    }

    /** The re-ring after a missed check ended (solved, skipped or emergency exit). */
    fun reRingEnded(s: StillAwakeSeries, now: Long, emergencyExit: Boolean): CheckStep {
        if (s.stage != CheckStage.RINGING) return CheckStep(s, emptyList())
        if (emergencyExit || s.misses >= s.config.maxMisses.coerceAtLeast(1)) return stop()
        // The miss doesn't count as a pass: check again.
        val next = s.copy(stage = CheckStage.WAITING, dueAtMs = now + delayMs(s.config), checkNumber = s.checkNumber + 1)
        return CheckStep(next, listOf(CheckAction.Schedule(next.dueAtMs)))
    }

    /**
     * After a reboot, app restart, update or clock change: put the wake-up back, and do overdue
     * steps now. A check that was asking when the phone went off rings as soon as it's back.
     * @param ringActive the still-awake re-ring is currently running (or persisted to resume).
     */
    fun recover(s: StillAwakeSeries, now: Long, ringActive: Boolean, otherAlarmRinging: Boolean): CheckStep {
        if (now - s.startedAtMs > STALE_AFTER_MS) return stop()
        return when {
            s.stage == CheckStage.RINGING -> if (ringActive) CheckStep(s, emptyList()) else CheckStep(s, listOf(CheckAction.Ring))
            now >= s.dueAtMs -> due(s, now, otherAlarmRinging)
            s.stage == CheckStage.ASKING -> CheckStep(s, listOf(CheckAction.ShowPrompt, CheckAction.Schedule(s.dueAtMs)))
            else -> CheckStep(s, listOf(CheckAction.Schedule(s.dueAtMs)))
        }
    }

    /** Cancel the series (only reachable behind a puzzle). */
    fun stop(): CheckStep = CheckStep(null, listOf(CheckAction.ClearPrompt, CheckAction.Unschedule))

    /** The 4-digit code for the current check (stable for the check, different for each check). */
    fun code(s: StillAwakeSeries): String {
        val r = java.util.Random(s.seed * 31 + s.checkNumber)
        return (1..4).joinToString("") { r.nextInt(10).toString() }
    }
}
