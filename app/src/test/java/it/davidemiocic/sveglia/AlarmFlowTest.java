package it.davidemiocic.sveglia;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.os.UserManager;
import android.provider.Settings;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

import java.time.Duration;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {34, 35, 36})
public class AlarmFlowTest {
    private Context context;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        AlarmStore.prefs(context).edit().clear().commit();
        Settings.Global.putInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 1);
    }

    private Alarm create(int days) {
        Alarm alarm = new Alarm();
        alarm.days = days;
        return AlarmStore.put(context, alarm);
    }

    private void fire(Alarm alarm, long at) {
        AlarmScheduler.setAlarm(context, alarm.id, at, false);
        AlarmScheduler.enqueue(context, alarm.id, at);
    }

    @Test public void receiversArePrivateAndDirectBootAware() throws Exception {
        PackageManager manager = context.getPackageManager();
        for (Class<?> receiver : new Class<?>[]{AlarmReceiver.class, RescheduleReceiver.class}) {
            ActivityInfo info = manager.getReceiverInfo(
                    new android.content.ComponentName(context, receiver), PackageManager.MATCH_DIRECT_BOOT_AWARE);
            assertFalse(info.exported);
            assertTrue(info.directBootAware);
        }
        new AlarmReceiver().onReceive(context, new Intent(Intent.ACTION_TIME_CHANGED));
        assertEquals(0, AlarmScheduler.queued(context).size());
    }

    @Test public void keepsBothSimultaneousAlarmsAndReschedulesOnlyTheRepeatingOne() {
        Alarm repeat = create(0x7f);
        Alarm once = create(0);
        long now = System.currentTimeMillis();
        fire(repeat, now);
        fire(once, now);
        AlarmScheduler.enqueue(context, once.id, now);
        List<AlarmScheduler.Occurrence> queue = AlarmScheduler.queued(context);
        assertEquals(2, queue.size());
        assertTrue(queue.get(0).matches(repeat.id, now));
        assertTrue(queue.get(1).matches(once.id, now));

        AlarmScheduler.complete(context, queue.get(0), false);
        assertTrue(AlarmScheduler.deadline(context, repeat.id) > now);
        assertEquals(once.id, AlarmScheduler.queued(context).get(0).id);
        AlarmScheduler.complete(context, queue.get(1), false);
        assertFalse(AlarmStore.get(context, once.id).enabled);
        assertTrue(AlarmScheduler.queued(context).isEmpty());
    }

    @Test public void clockJumpKeepsDueAlarmAndColdBootDoesNotReplayOldOneShot() {
        Alarm due = create(0);
        long old = System.currentTimeMillis() - AlarmScheduler.RING_LIMIT - 1000;
        AlarmScheduler.setAlarm(context, due.id, old, false);

        new RescheduleReceiver().onReceive(context, new Intent(Intent.ACTION_TIME_CHANGED));
        assertEquals(old, AlarmScheduler.deadline(context, due.id));
        assertTrue(AlarmScheduler.isDue(context, due.id, old));

        new RescheduleReceiver().onReceive(context, new Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED));
        assertEquals(0, AlarmScheduler.deadline(context, due.id));
        assertFalse(AlarmStore.get(context, due.id).enabled);
    }

    @Test public void repeatingAlarmHasNextOccurrenceEvenWhileCurrentOneIsWaiting() {
        Alarm repeat = create(0x7f);
        long now = System.currentTimeMillis();
        fire(repeat, now);
        long next = AlarmScheduler.deadline(context, repeat.id);
        assertTrue(next > now);
        new RescheduleReceiver().onReceive(context, new Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED));
        assertEquals(next, AlarmScheduler.deadline(context, repeat.id));
        AlarmScheduler.complete(context, AlarmScheduler.queued(context).get(0), true);
        long snooze = AlarmScheduler.deadline(context, repeat.id);
        assertTrue(snooze > now && snooze <= System.currentTimeMillis() + repeat.snoozeMin * 60_000L);
    }

    @Test public void restoresSnoozeBeforeUnlockAndRejectsPreviousDelivery() {
        Alarm alarm = create(0);
        long now = System.currentTimeMillis();
        fire(alarm, now);
        AlarmScheduler.complete(context, AlarmScheduler.queued(context).get(0), true);
        long snooze = AlarmScheduler.deadline(context, alarm.id);

        shadowOf(context.getSystemService(UserManager.class)).setUserUnlocked(false);
        new RescheduleReceiver().onReceive(context, new Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED));
        new RescheduleReceiver().onReceive(context, new Intent(Intent.ACTION_TIMEZONE_CHANGED));
        assertEquals(snooze, AlarmScheduler.deadline(context, alarm.id));
        assertFalse(AlarmScheduler.isDue(context, alarm.id, now));
        assertFalse(AlarmScheduler.isDue(context, alarm.id, snooze));
        assertTrue(AlarmStore.get(context, alarm.id).enabled);
    }

    @Test public void migratesBuildThreePreferencesOnceAfterUnlock() {
        context.getSharedPreferences("sveglia", Context.MODE_PRIVATE).edit()
                .putString("alarms", "[{\"id\":12,\"hour\":8},null,{\"id\":13,\"hour\":9}]")
                .putInt("next_id", 14).commit();
        UserManager users = context.getSystemService(UserManager.class);
        shadowOf(users).setUserUnlocked(false);
        assertTrue(AlarmStore.load(context).isEmpty());
        shadowOf(users).setUserUnlocked(true);
        assertEquals(2, AlarmStore.load(context).size());
        assertEquals(14, create(0).id);
        assertEquals(3, AlarmStore.load(context).size());
    }

    @Test public void timerUsesElapsedTimeAndIgnoresDeliveryAfterReset() {
        AlarmScheduler.startTimer(context, 60_000, null);
        long original = AlarmScheduler.deadline(context, AlarmScheduler.TIMER_ID);
        ShadowSystemClock.advanceBy(Duration.ofSeconds(15));
        // Robolectric moves the wall clock and uptime together. Corrupt only the wall estimate
        // to model a clock change while retaining the actual elapsed deadline.
        AlarmStore.prefs(context).edit().putLong(TimerTab.KEY_END, original + 3_600_000).commit();
        new RescheduleReceiver().onReceive(context, new Intent(Intent.ACTION_TIME_CHANGED));
        long updated = AlarmScheduler.deadline(context, AlarmScheduler.TIMER_ID);
        assertNotEquals(original + 3_600_000, updated);
        assertEquals(45_000, AlarmScheduler.timerRemaining(context));
        AlarmScheduler.stopTimer(context, AlarmScheduler.timerRemaining(context));
        assertFalse(AlarmScheduler.isDue(context, AlarmScheduler.TIMER_ID, updated));
        assertEquals(45_000, AlarmStore.prefs(context).getLong(TimerTab.KEY_REMAINING, 0));
    }

    @Test public void timerResumesAcrossBootAndOldCompletionCannotClearNewTimer() {
        AlarmScheduler.startTimer(context, 60_000, null);
        long old = AlarmScheduler.deadline(context, AlarmScheduler.TIMER_ID);
        Settings.Global.putInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 2);
        new RescheduleReceiver().onReceive(context, new Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED));
        long remaining = AlarmScheduler.timerRemaining(context);
        assertTrue(remaining >= 55_000 && remaining <= 60_000);
        ShadowSystemClock.advanceBy(Duration.ofMinutes(1));
        AlarmScheduler.enqueue(context, AlarmScheduler.TIMER_ID, old);
        AlarmScheduler.Occurrence expired = AlarmScheduler.queued(context).get(0);
        AlarmScheduler.startTimer(context, 90_000, null);
        AlarmScheduler.complete(context, expired, false);
        assertEquals(90_000, AlarmScheduler.timerRemaining(context));
    }
}
