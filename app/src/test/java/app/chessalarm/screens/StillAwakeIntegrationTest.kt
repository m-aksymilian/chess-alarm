package app.chessalarm.screens

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.chessalarm.alarm.AlarmReceiver
import app.chessalarm.alarm.AlarmScheduler
import app.chessalarm.alarm.BootReceiver
import app.chessalarm.alarm.Notifications
import app.chessalarm.alarm.StillAwakeController
import app.chessalarm.data.AppStore
import app.chessalarm.data.CheckStage
import app.chessalarm.data.RingKind
import app.chessalarm.ring.AlarmService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Drives the still-awake check through the real receivers, AlarmManager and notifications. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StillAwakeIntegrationTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private var now = 1_800_000_000_000L
    private val min = 60_000L

    @Before fun setUp() {
        StillAwakeController.clock = { now }
        AppStore.init(ctx)
        AppStore.update(ctx) { it.copy(stillAwakeSeries = null) }
        AppStore.setActiveRing(ctx, null)
        // AppStore is a process-wide singleton, so app start-up recovery may have acted on the previous
        // test's state; start every test with an empty service queue.
        shadowOf(ctx as android.app.Application).clearStartedServices()
    }

    @After fun tearDown() {
        StillAwakeController.clock = System::currentTimeMillis
    }

    private val series get() = AppStore.current.stillAwakeSeries
    private fun nextAlarmAt() = ctx.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime
    private fun fireDue() = AlarmReceiver().onReceive(ctx, Intent(ctx, AlarmReceiver::class.java).setAction(AlarmScheduler.ACTION_STILL_AWAKE_DUE))
    private fun promptShown() = shadowOf(ctx.getSystemService(NotificationManager::class.java)).allNotifications
        .any { it.channelId == Notifications.CHANNEL_STILL_AWAKE }
    private fun ringStarted(): Boolean {
        val i = shadowOf(ctx as android.app.Application).nextStartedService ?: return false
        return i.component?.className == AlarmService::class.java.name &&
            i.getStringExtra(AlarmScheduler.EXTRA_KIND) == RingKind.STILL_AWAKE.name
    }

    @Test fun fullFlowUsesExactAlarmClockWakeUps() {
        StillAwakeController.start(ctx)
        assertEquals(CheckStage.WAITING, series!!.stage)
        assertEquals("exact, Doze-proof wake-up", series!!.dueAtMs, nextAlarmAt())

        now = series!!.dueAtMs
        fireDue()
        assertEquals(CheckStage.ASKING, series!!.stage)
        assertTrue("prompt posted", promptShown())
        val prompt = shadowOf(ctx.getSystemService(NotificationManager::class.java)).allNotifications
            .first { it.channelId == Notifications.CHANNEL_STILL_AWAKE }
        assertNotNull("opens full-screen over the lock screen", prompt.fullScreenIntent)
        assertTrue("no one-tap answer button", prompt.actions == null || prompt.actions.isEmpty())
        assertEquals("deadline wake-up", series!!.dueAtMs, nextAlarmAt())

        now += 20_000
        assertTrue(StillAwakeController.answer(ctx))
        assertFalse("prompt cleared", promptShown())
        // Default config: one check, so passing ends the series.
        assertNull(series)
    }

    @Test fun missedDeadlineRingsTheAlarm() {
        StillAwakeController.start(ctx)
        now = series!!.dueAtMs; fireDue()
        now = series!!.dueAtMs; fireDue()
        assertEquals(CheckStage.RINGING, series!!.stage)
        assertTrue("re-ring started", ringStarted())
        assertFalse("prompt cleared", promptShown())
    }

    @Test fun rebootWhileAskingRingsAsSoonAsThePhoneIsBack() {
        StillAwakeController.start(ctx)
        now = series!!.dueAtMs; fireDue()
        // The phone is switched off; AlarmManager forgets everything. It comes back 10 minutes later.
        now += 10 * min
        BootReceiver().onReceive(ctx, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertEquals(CheckStage.RINGING, series!!.stage)
        assertTrue(ringStarted())
    }

    @Test fun rebootBeforeTheCheckPutsTheWakeUpBack() {
        StillAwakeController.start(ctx)
        val due = series!!.dueAtMs
        ctx.getSystemService(AlarmManager::class.java).cancel(
            android.app.PendingIntent.getBroadcast(
                ctx, 1_000_001, Intent(ctx, AlarmReceiver::class.java).setAction(AlarmScheduler.ACTION_STILL_AWAKE_DUE),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        now += min
        BootReceiver().onReceive(ctx, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(CheckStage.WAITING, series!!.stage)
        assertEquals(due, nextAlarmAt())
    }

    @Test fun turningTheFeatureOffDoesNotStopARunningCheck() {
        StillAwakeController.start(ctx)
        AppStore.update(ctx) { it.copy(settings = it.settings.copy(stillAwakeCheck = false)) }
        now = series!!.dueAtMs; fireDue()
        assertEquals(CheckStage.ASKING, series!!.stage)
        assertTrue(promptShown())
    }

    @Test fun cancelEndsEverything() {
        StillAwakeController.start(ctx)
        now = series!!.dueAtMs; fireDue()
        StillAwakeController.cancel(ctx)
        assertNull(series)
        assertFalse(promptShown())
        assertNull(nextAlarmAt())
    }

    @Test fun lateAnswerIsRejected() {
        StillAwakeController.start(ctx)
        now = series!!.dueAtMs; fireDue()
        now = series!!.dueAtMs + 1
        assertFalse(StillAwakeController.answer(ctx))
        assertEquals(CheckStage.ASKING, series!!.stage)
    }
}
