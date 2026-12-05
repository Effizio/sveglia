package it.davidemiocic.sveglia;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

/** Riceve soltanto le scadenze programmate dall'app. */
public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!AlarmScheduler.ACTION_FIRE.equals(intent.getAction())) return;
        int id = intent.getIntExtra(AlarmScheduler.EXTRA_ID, -1);
        long at = intent.getLongExtra(AlarmScheduler.EXTRA_AT, 0);
        if (!AlarmScheduler.isDue(context, id, at)) return;
        Intent service = new Intent(context, AlarmService.class).setAction(AlarmService.ACTION_START)
                .putExtra(AlarmScheduler.EXTRA_ID, id).putExtra(AlarmScheduler.EXTRA_AT, at);
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service);
            else context.startService(service);
        } catch (IllegalStateException | SecurityException exception) {
            Log.w("Sveglia", "Android non ha consentito l'avvio della sveglia", exception);
            AlarmScheduler.enqueue(context, id, at);
            AlarmScheduler.recoverAfterStartFailure(context, id);
            AlarmService.notifyFallback(context);
        }
    }
}
