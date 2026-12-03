package it.davidemiocic.sveglia;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Riceve lo scatto della sveglia e gli eventi di sistema (riavvio, cambio ora). */
public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        String action = intent.getAction();
        if (AlarmScheduler.ACTION_FIRE.equals(action)) {
            Intent s = new Intent(ctx, AlarmService.class);
            s.setAction(AlarmService.ACTION_START);
            s.putExtra(AlarmScheduler.EXTRA_ID, intent.getIntExtra(AlarmScheduler.EXTRA_ID, -1));
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(s);
            else ctx.startService(s);
        } else {
            AlarmScheduler.rescheduleAll(ctx);
        }
    }
}
