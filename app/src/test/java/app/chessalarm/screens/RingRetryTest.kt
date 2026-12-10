package app.chessalarm.screens

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import app.chessalarm.alarm.AlarmReceiver
import app.chessalarm.alarm.AlarmScheduler
import app.chessalarm.alarm.StillAwakeController
import app.chessalarm.data.AppStore
import app.chessalarm.data.CheckStage
import app.chessalarm.data.RingKind
import app.chessalarm.ring.AlarmService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** When Android refuses to start the ringing service, an alarm-clock retry must still ring. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RingRetryTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private var refuse = true

    @Before fun setUp() {
        AppStore.init(ctx)
        AppStore.update(ctx) { it.copy(stillAwakeSeries = null) }
        AppStore.setActiveRing(ctx, null)
        // AppStore is a process-wide singleton, so app start-up recovery may have acted on the previous
        // test's state; start every test with an empty service queue.
        shadowOf(ctx as android.app.Application).clearStartedServices()
        AlarmService.starter = { c, i ->
            if (refuse) throw IllegalStateException("ForegroundServiceStartNotAllowedException (simulated)")
            ContextCompat.startForegroundService(c, i)
        }
    }

    @After fun tearDown() {
        AlarmService.starter = { c, i -> ContextCompat.startForegroundService(c, i) }
        StillAwakeController.clock = System::currentTimeMillis
    }

    private fun nextAlarm() = ctx.getSystemService(AlarmManager::class.java).nextAlarmClock

    private fun startedRing(kind: RingKind): Boolean {
        val i = shadowOf(ctx as android.app.Application).nextStartedService ?: return false
        return i.component?.className == AlarmService::class.java.name && i.getStringExtra(AlarmScheduler.EXTRA_KIND) == kind.name
    }

    @Test fun refusedStartSchedulesAnExactRetryThatRings() {
        val before = System.currentTimeMillis()
        assertFalse(AlarmService.start(ctx, 7L, RingKind.ALARM, resume = true))
        val at = nextAlarm()!!.triggerTime
        assertTrue("retry within a few seconds", at in before + 1000..before + 5000)

        refuse = false
        val op = shadowOf(ctx.getSystemService(AlarmManager::class.java)).nextScheduledAlarm!!.operation
        val intent = shadowOf(op).savedIntent
        AlarmReceiver().onReceive(ctx, intent)
        val started = shadowOf(ctx as android.app.Application).nextStartedService
        assertEquals("retry action", AlarmScheduler.ACTION_RING_RETRY, intent.action)
        assertTrue("retry started the ring", started?.getStringExtra(AlarmScheduler.EXTRA_KIND) == RingKind.ALARM.name)
    }

    @Test fun missedCheckStillRingsWhenTheFirstStartIsRefused() {
        var now = 1_800_000_000_000L
        StillAwakeController.clock = { now }
        StillAwakeController.start(ctx)
        now = AppStore.current.stillAwakeSeries!!.dueAtMs
        StillAwakeController.onDue(ctx) // asks
        now = AppStore.current.stillAwakeSeries!!.dueAtMs
        StillAwakeController.onDue(ctx) // missed: tries to ring, Android refuses
        assertEquals(CheckStage.RINGING, AppStore.current.stillAwakeSeries!!.stage)
        assertFalse(startedRing(RingKind.STILL_AWAKE))

        refuse = false
        val retry = shadowOf(shadowOf(ctx.getSystemService(AlarmManager::class.java)).nextScheduledAlarm!!.operation).savedIntent
        assertEquals(AlarmScheduler.ACTION_RING_RETRY, retry.action)
        AlarmReceiver().onReceive(ctx, retry)
        assertTrue("the re-ring happens anyway", startedRing(RingKind.STILL_AWAKE))
    }

    @Test fun retriesAreCapped() {
        AlarmScheduler.scheduleRingRetry(ctx, 1, RingKind.ALARM, true, AlarmScheduler.MAX_RING_RETRIES + 1)
        assertEquals(null, nextAlarm())
    }
}
