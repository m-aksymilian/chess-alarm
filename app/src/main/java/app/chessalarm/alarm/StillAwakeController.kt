package app.chessalarm.alarm

import android.content.Context
import android.util.Log
import app.chessalarm.data.AppStore
import app.chessalarm.data.CheckStage
import app.chessalarm.data.RingKind
import app.chessalarm.ring.AlarmService

/**
 * Runs [StillAwakePlanner] against real Android: persists the series, sets the single wake-up
 * alarm, shows the prompt and starts the re-ring. Every entry point is safe to call repeatedly.
 */
object StillAwakeController {
    private const val TAG = "StillAwake"

    /** Overridable clock for tests. */
    var clock: () -> Long = System::currentTimeMillis

    const val RING_ID = -2L

    /** An alarm was solved: start a new series (replacing any old one). */
    fun start(context: Context) {
        AppStore.init(context)
        val config = AppStore.current.settings.stillAwake
        apply(context, StillAwakePlanner.start(config, clock(), seed = clock() xor System.nanoTime()))
    }

    /** The wake-up alarm fired. */
    fun onDue(context: Context) {
        AppStore.init(context)
        val s = AppStore.current.stillAwakeSeries ?: return
        apply(context, StillAwakePlanner.due(s, clock(), otherAlarmRinging(context)))
    }

    /** The answer task was completed on the check screen. Returns whether it counted. */
    fun answer(context: Context): Boolean {
        AppStore.init(context)
        val s = AppStore.current.stillAwakeSeries ?: return false
        val step = StillAwakePlanner.answer(s, clock())
        apply(context, step)
        return step.accepted
    }

    /** The re-ring after a missed check ended. */
    fun reRingEnded(context: Context, emergencyExit: Boolean) {
        AppStore.init(context)
        val s = AppStore.current.stillAwakeSeries ?: return
        apply(context, StillAwakePlanner.reRingEnded(s, clock(), emergencyExit))
    }

    /** Boot, app start, update or clock change: restore the wake-up and catch up on overdue steps. */
    fun recover(context: Context) {
        AppStore.init(context)
        val s = AppStore.current.stillAwakeSeries ?: return
        val ring = AppStore.activeRing(context)
        val ringActive = ring?.kind == RingKind.STILL_AWAKE
        apply(context, StillAwakePlanner.recover(s, clock(), ringActive, otherAlarmRinging(context)))
    }

    /** Cancel the running series. The UI only offers this behind a solved puzzle. */
    fun cancel(context: Context) {
        AppStore.init(context)
        if (AppStore.current.stillAwakeSeries == null) return
        apply(context, StillAwakePlanner.stop())
    }

    private fun otherAlarmRinging(context: Context): Boolean {
        val ring = AppStore.activeRing(context) ?: return false
        return ring.kind != RingKind.STILL_AWAKE
    }

    private fun apply(context: Context, step: CheckStep) {
        AppStore.update(context) { it.copy(stillAwakeSeries = step.series) }
        for (a in step.actions) {
            Log.i(TAG, "$a (stage=${step.series?.stage})")
            when (a) {
                is CheckAction.Schedule -> AlarmScheduler.scheduleStillAwake(context, a.atMs)
                CheckAction.Unschedule -> AlarmScheduler.cancelStillAwake(context)
                CheckAction.ShowPrompt -> step.series?.let { Notifications.showStillAwakePrompt(context, it) }
                CheckAction.ClearPrompt -> Notifications.cancel(context, Notifications.ID_STILL_AWAKE)
                CheckAction.Ring -> AlarmService.start(context, RING_ID, RingKind.STILL_AWAKE)
            }
        }
    }

    /** For UI: the running series, if asking. */
    fun isAsking(): Boolean = AppStore.current.stillAwakeSeries?.stage == CheckStage.ASKING
}
