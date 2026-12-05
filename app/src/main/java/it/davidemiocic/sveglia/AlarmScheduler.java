package it.davidemiocic.sveglia;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Persiste le scadenze prima di registrarle con AlarmManager. */
public final class AlarmScheduler {
    public static final int TIMER_ID = 999999;
    static final int RECOVERY_ID = 0;
    public static final String ACTION_FIRE = "it.davidemiocic.sveglia.FIRE";
    public static final String EXTRA_ID = "id";
    static final String EXTRA_AT = "at";
    private static final String RING_PREFIX = "ring_";
    private static final String TIMER_ELAPSED = "timer_elapsed";
    private static final String TIMER_BOOT = "timer_boot";
    static final long RING_LIMIT = 10 * 60 * 1000L;
    static final long QUEUE_LIMIT = 24 * 60 * 60 * 1000L;

    private AlarmScheduler() {}

    static final class Occurrence {
        final int id;
        final long at;
        final long queuedAt;

        Occurrence(int id, long at, long queuedAt) {
            this.id = id;
            this.at = at;
            this.queuedAt = queuedAt;
        }

        boolean matches(int otherId, long otherAt) {
            return id == otherId && at == otherAt;
        }

        String key() {
            return RING_PREFIX + id + "_" + at;
        }
    }

    private static String deadlineKey(int id) {
        return id == TIMER_ID ? TimerTab.KEY_END : "alarm_at_" + id;
    }

    private static String snoozeKey(int id) {
        return "snoozed_" + id;
    }

    static long deadline(Context context, int id) {
        return AlarmStore.prefs(context).getLong(deadlineKey(id), 0);
    }

    static Uri intentData(Context context, String path) {
        return new Uri.Builder().scheme("sveglia").authority(context.getPackageName())
                .appendEncodedPath(path).build();
    }

    private static PendingIntent fireIntent(Context context, int id, long at, int flags) {
        Intent fire = new Intent(context, AlarmReceiver.class).setAction(ACTION_FIRE)
                .setData(intentData(context, "fire/" + id))
                .putExtra(EXTRA_ID, id).putExtra(EXTRA_AT, at);
        return PendingIntent.getBroadcast(context, id, fire, flags | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void register(Context context, int id, long token, long when) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (manager == null) return;
        PendingIntent fire = fireIntent(context, id, token, PendingIntent.FLAG_UPDATE_CURRENT);
        boolean elapsed = id == TIMER_ID;
        int type = elapsed ? AlarmManager.ELAPSED_REALTIME_WAKEUP : AlarmManager.RTC_WAKEUP;
        try {
            if (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()) {
                if (elapsed || id == RECOVERY_ID) {
                    manager.setExactAndAllowWhileIdle(type, when, fire);
                } else {
                    PendingIntent show = PendingIntent.getActivity(context, id,
                            new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
                    manager.setAlarmClock(new AlarmManager.AlarmClockInfo(when, show), fire);
                }
                return;
            }
        } catch (SecurityException exception) {
            Log.w("Sveglia", "Permesso per le sveglie esatte cambiato", exception);
        }
        manager.setAndAllowWhileIdle(type, when, fire);
    }

    private static void cancelRegistration(Context context, int id) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        PendingIntent fire = fireIntent(context, id, 0, PendingIntent.FLAG_NO_CREATE);
        if (manager != null && fire != null) manager.cancel(fire);
        // Il PendingIntent della build 3 aveva lo stesso request code senza URI.
        PendingIntent legacy = PendingIntent.getBroadcast(context, id,
                new Intent(context, AlarmReceiver.class).setAction(ACTION_FIRE),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (manager != null && legacy != null) {
            manager.cancel(legacy);
            legacy.cancel();
        }
    }

    public static void cancel(Context context, int id) {
        AlarmStore.persist(AlarmStore.prefs(context).edit().remove(deadlineKey(id)).remove(snoozeKey(id)));
        cancelRegistration(context, id);
    }

    public static long schedule(Context context, Alarm alarm) {
        if (!alarm.enabled) {
            cancel(context, alarm.id);
            return -1;
        }
        long at = alarm.nextTrigger(System.currentTimeMillis());
        setAlarm(context, alarm.id, at, false);
        return at;
    }

    static void setAlarm(Context context, int id, long at, boolean snoozed) {
        AlarmStore.persist(AlarmStore.prefs(context).edit().putLong(deadlineKey(id), at)
                .putBoolean(snoozeKey(id), snoozed));
        cancelRegistration(context, id);
        register(context, id, at, at);
    }

    private static int bootCount(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    static void restoreTimerAfterLockedBoot(Context context) {
        AlarmStore.persist(AlarmStore.prefs(context).edit().remove(TIMER_ELAPSED));
    }

    private static long timerElapsedDeadline(Context context) {
        SharedPreferences prefs = AlarmStore.prefs(context);
        long end = prefs.getLong(TimerTab.KEY_END, 0);
        if (end == 0) return 0;
        long elapsed = prefs.getLong(TIMER_ELAPSED, 0);
        int boot = bootCount(context);
        if (elapsed == 0 || prefs.getInt(TIMER_BOOT, -2) != boot) {
            elapsed = SystemClock.elapsedRealtime() + Math.max(0, end - System.currentTimeMillis());
            AlarmStore.persist(prefs.edit().putLong(TIMER_ELAPSED, elapsed).putInt(TIMER_BOOT, boot));
        }
        return elapsed;
    }

    static long timerRemaining(Context context) {
        return Math.max(0, timerElapsedDeadline(context) - SystemClock.elapsedRealtime());
    }

    static void startTimer(Context context, long duration, String lastKey) {
        long end = System.currentTimeMillis() + duration;
        long elapsed = SystemClock.elapsedRealtime() + duration;
        SharedPreferences prefs = AlarmStore.prefs(context);
        SharedPreferences.Editor edit = prefs.edit().putLong(TimerTab.KEY_END, end)
                .putLong(TIMER_ELAPSED, elapsed).putInt(TIMER_BOOT, bootCount(context))
                .remove(TimerTab.KEY_REMAINING);
        if (lastKey != null) edit.putLong(lastKey, duration);
        AlarmStore.persist(edit);
        register(context, TIMER_ID, end, elapsed);
    }

    static void stopTimer(Context context, long remaining) {
        AlarmStore.persist(clearTimer(AlarmStore.prefs(context).edit())
                .putLong(TimerTab.KEY_REMAINING, remaining));
        cancelRegistration(context, TIMER_ID);
    }

    private static SharedPreferences.Editor clearTimer(SharedPreferences.Editor editor) {
        return editor.remove(TimerTab.KEY_END).remove(TIMER_ELAPSED).remove(TIMER_BOOT)
                .remove(TimerTab.KEY_REMAINING);
    }

    static boolean isDue(Context context, int id, long at) {
        if (id == RECOVERY_ID) return !queued(context).isEmpty();
        if (id < 0 || at <= 0 || deadline(context, id) != at) return false;
        if (id == TIMER_ID) return timerRemaining(context) == 0;
        Alarm alarm = AlarmStore.get(context, id);
        return alarm != null && alarm.enabled && at <= System.currentTimeMillis();
    }

    static void enqueue(Context context, int id, long at) {
        if (id == RECOVERY_ID || !isDue(context, id, at)) return;
        Occurrence event = new Occurrence(id, at, System.currentTimeMillis());
        SharedPreferences.Editor editor = AlarmStore.prefs(context).edit();
        long following = 0;
        if (id == TIMER_ID) {
            clearTimer(editor);
        } else {
            Alarm alarm = AlarmStore.get(context, id);
            editor.remove(snoozeKey(id));
            if (alarm.days == 0) {
                editor.remove(deadlineKey(id));
            } else {
                following = alarm.nextTrigger(event.queuedAt);
                editor.putLong(deadlineKey(id), following).putLong(nextKey(event), following);
            }
        }
        AlarmStore.persist(editor.putLong(event.key(), event.queuedAt));
        if (following > 0) register(context, id, following, following);
    }

    static List<Occurrence> queued(Context context) {
        List<Occurrence> events = new ArrayList<>();
        for (Map.Entry<String, ?> entry : AlarmStore.prefs(context).getAll().entrySet()) {
            if (!entry.getKey().startsWith(RING_PREFIX) || !(entry.getValue() instanceof Long)) continue;
            String[] parts = entry.getKey().split("_");
            if (parts.length != 3) continue;
            try {
                events.add(new Occurrence(Integer.parseInt(parts[1]), Long.parseLong(parts[2]),
                        (Long) entry.getValue()));
            } catch (NumberFormatException exception) {
                Log.w("Sveglia", "Occorrenza salvata non valida", exception);
            }
        }
        events.sort(Comparator.comparingLong((Occurrence event) -> event.queuedAt)
                .thenComparingLong(event -> event.at).thenComparingInt(event -> event.id));
        return events;
    }

    private static String nextKey(Occurrence event) {
        return "next_for_" + event.key();
    }

    static void complete(Context context, Occurrence event, boolean snooze) {
        SharedPreferences prefs = AlarmStore.prefs(context);
        long deadline = deadline(context, event.id);
        boolean unchanged = deadline == prefs.getLong(nextKey(event), 0);
        if (event.id != TIMER_ID && unchanged) {
            Alarm alarm = AlarmStore.get(context, event.id);
            if (alarm != null && alarm.enabled) {
                if (snooze) {
                    setAlarm(context, alarm.id, System.currentTimeMillis() + alarm.snoozeMin * 60_000L, true);
                } else if (alarm.days == 0) {
                    alarm.enabled = false;
                    AlarmStore.put(context, alarm);
                }
            }
        }
        AlarmStore.persist(prefs.edit().remove(event.key()).remove(nextKey(event)));
    }

    static void scheduleRecovery(Context context) {
        register(context, RECOVERY_ID, 0, System.currentTimeMillis() + 1000);
    }

    static void recoverAfterStartFailure(Context context, int id) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (id != RECOVERY_ID && (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms())) {
            scheduleRecovery(context);
        }
    }

    static void rescheduleAll(Context context, boolean wallTimeChanged) {
        List<Occurrence> ringing = queued(context);
        for (Alarm alarm : AlarmStore.load(context)) {
            if (!alarm.enabled) continue;
            long at = deadline(context, alarm.id);
            if (at == 0 && ringing.stream().anyMatch(event -> event.id == alarm.id)) continue;
            long now = System.currentTimeMillis();
            boolean snoozed = AlarmStore.prefs(context).getBoolean(snoozeKey(alarm.id), false);
            boolean missed = !wallTimeChanged && at > 0 && now - at >= RING_LIMIT;
            if (missed && alarm.days == 0) {
                alarm.enabled = false;
                AlarmStore.put(context, alarm);
                cancel(context, alarm.id);
            } else if (at == 0 || missed || (wallTimeChanged && !snoozed && at > now)) {
                long replacement = schedule(context, alarm);
                // Un cambio di fuso sposta anche la prossima ricorrenza già calcolata della sveglia in coda.
                for (Occurrence event : ringing) {
                    SharedPreferences prefs = AlarmStore.prefs(context);
                    if (event.id == alarm.id && prefs.getLong(nextKey(event), -1) == at) {
                        AlarmStore.persist(prefs.edit().putLong(nextKey(event), replacement));
                    }
                }
            } else {
                register(context, alarm.id, at, Math.max(at, now + 1000));
            }
        }
        long timer = deadline(context, TIMER_ID);
        if (timer != 0) register(context, TIMER_ID, timer, timerElapsedDeadline(context));
        if (!ringing.isEmpty() && AlarmService.ringing == null) {
            scheduleRecovery(context);
        }
    }

    static void updateTimerWallDeadline(Context context) {
        long end = deadline(context, TIMER_ID);
        if (end == 0) return;
        long elapsed = timerElapsedDeadline(context);
        long wall = System.currentTimeMillis() + Math.max(0, elapsed - SystemClock.elapsedRealtime());
        AlarmStore.persist(AlarmStore.prefs(context).edit().putLong(TimerTab.KEY_END, wall));
        register(context, TIMER_ID, wall, elapsed);
    }

    public static String untilText(long when) {
        long min = Math.max(0, (when - System.currentTimeMillis() + 59999) / 60000);
        long days = min / (60 * 24);
        long hours = (min / 60) % 24;
        StringBuilder text = new StringBuilder("tra ");
        if (days > 0) text.append(days).append(days == 1 ? " giorno " : " giorni ");
        if (hours > 0) text.append(hours).append(" h ");
        return text.append(min % 60).append(" min").toString();
    }
}
