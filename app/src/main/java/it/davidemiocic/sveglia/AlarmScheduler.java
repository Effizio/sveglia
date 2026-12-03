package it.davidemiocic.sveglia;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Programma le sveglie (e la fine del timer) con AlarmManager. */
public final class AlarmScheduler {
    public static final int TIMER_ID = 999999;
    public static final String ACTION_FIRE = "it.davidemiocic.sveglia.FIRE";
    public static final String EXTRA_ID = "id";

    private AlarmScheduler() {}

    private static PendingIntent fireIntent(Context ctx, int id) {
        Intent i = new Intent(ctx, AlarmReceiver.class);
        i.setAction(ACTION_FIRE);
        i.putExtra(EXTRA_ID, id);
        return PendingIntent.getBroadcast(ctx, id, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    public static void setAt(Context ctx, int id, long when) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent fire = fireIntent(ctx, id);
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, fire);
            return;
        }
        Intent open = new Intent(ctx, MainActivity.class);
        PendingIntent show = PendingIntent.getActivity(ctx, id, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.setAlarmClock(new AlarmManager.AlarmClockInfo(when, show), fire);
    }

    public static void cancel(Context ctx, int id) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am != null) am.cancel(fireIntent(ctx, id));
    }

    /** Programma la prossima occorrenza della sveglia; restituisce l'orario o -1 se disattivata. */
    public static long schedule(Context ctx, Alarm a) {
        cancel(ctx, a.id);
        if (!a.enabled) return -1;
        long when = a.nextTrigger(System.currentTimeMillis());
        setAt(ctx, a.id, when);
        return when;
    }

    public static void rescheduleAll(Context ctx) {
        for (Alarm a : AlarmStore.load(ctx)) schedule(ctx, a);
        long timerEnd = AlarmStore.prefs(ctx).getLong(TimerTab.KEY_END, 0);
        if (timerEnd > 0) setAt(ctx, TIMER_ID, Math.max(timerEnd, System.currentTimeMillis() + 1000));
    }

    /** Testo tipo "tra 7 h 25 min". */
    public static String untilText(long when) {
        long min = Math.max(0, (when - System.currentTimeMillis() + 59999) / 60000);
        long d = min / (60 * 24);
        long h = (min / 60) % 24;
        long m = min % 60;
        StringBuilder sb = new StringBuilder("tra ");
        if (d > 0) sb.append(d).append(d == 1 ? " giorno " : " giorni ");
        if (h > 0) sb.append(h).append(" h ");
        sb.append(m).append(" min");
        return sb.toString();
    }
}
