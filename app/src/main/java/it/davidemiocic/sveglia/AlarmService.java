package it.davidemiocic.sveglia;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Fa suonare la sveglia: suoneria, volume crescente, vibrazione e notifica a schermo intero. */
public class AlarmService extends Service {
    public static final String ACTION_START = "it.davidemiocic.sveglia.START";
    public static final String ACTION_STOP = "it.davidemiocic.sveglia.STOP";
    public static final String ACTION_SNOOZE = "it.davidemiocic.sveglia.SNOOZE";
    public static final String BROADCAST_FINISHED = "it.davidemiocic.sveglia.FINISHED";

    public static final String CHANNEL_RING = "sveglia_suona";
    public static final String CHANNEL_INFO = "sveglia_info";
    private static final int NOTIF_ID = 1;
    private static final long AUTO_STOP_MS = 10 * 60 * 1000L;

    /** Id della sveglia che sta suonando (-1 se nessuna). */
    public static volatile int ringingId = -1;

    private MediaPlayer player;
    private Vibrator vibrator;
    private PowerManager.WakeLock wakeLock;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private float volume = 1f;

    private final Runnable volumeStep = new Runnable() {
        @Override
        public void run() {
            if (player == null) return;
            volume = Math.min(1f, volume + 0.02f);
            try {
                player.setVolume(volume, volume);
            } catch (Exception ignored) {
            }
            if (volume < 1f) handler.postDelayed(this, 1000);
        }
    };

    private final Runnable autoStop = () -> finishAlarm(true);

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    public static void createChannels(Context ctx) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ring = new NotificationChannel(CHANNEL_RING, "Sveglia che suona",
                NotificationManager.IMPORTANCE_HIGH);
        ring.setSound(null, null);
        ring.enableVibration(false);
        ring.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ring);
        NotificationChannel info = new NotificationChannel(CHANNEL_INFO, "Informazioni sveglia",
                NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(info);
    }

    @SuppressWarnings("deprecation")
    public static Notification.Builder builder(Context ctx, String channel) {
        if (Build.VERSION.SDK_INT >= 26) return new Notification.Builder(ctx, channel);
        return new Notification.Builder(ctx);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        int id = intent != null ? intent.getIntExtra(AlarmScheduler.EXTRA_ID, -1) : -1;
        if (ACTION_STOP.equals(action)) {
            finishAlarm(false);
        } else if (ACTION_SNOOZE.equals(action)) {
            snooze();
        } else if (ACTION_START.equals(action)) {
            startRinging(id);
        } else {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void startRinging(int id) {
        createChannels(this);
        Alarm alarm = id == AlarmScheduler.TIMER_ID ? null : AlarmStore.get(this, id);
        if (id != AlarmScheduler.TIMER_ID && alarm == null) {
            stopSelf();
            return;
        }
        // Se un'altra sveglia stava già suonando, la fermo (senza notificare la UI)
        stopSound();
        ringingId = id;

        String title = alarm == null ? "Tempo scaduto!" :
                (alarm.label.isEmpty() ? "Sveglia " + alarm.timeText() : alarm.label);

        Intent ui = new Intent(this, RingActivity.class);
        ui.putExtra(AlarmScheduler.EXTRA_ID, id);
        ui.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        PendingIntent full = PendingIntent.getActivity(this, 1, ui,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = builder(this, CHANNEL_RING)
                .setSmallIcon(R.drawable.ic_sveglia)
                .setContentTitle(title)
                .setContentText(alarm == null ? "Il timer è finito" : "Tocca per aprire la sveglia")
                .setCategory(Notification.CATEGORY_ALARM)
                .setPriority(Notification.PRIORITY_MAX)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setContentIntent(full)
                .setFullScreenIntent(full, true);

        boolean hasChallenge = alarm != null && alarm.challenge != Alarm.CHALLENGE_NONE;
        if (alarm != null) {
            Intent sn = new Intent(this, AlarmService.class).setAction(ACTION_SNOOZE);
            b.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Posticipa " + alarm.snoozeMin + " min",
                    PendingIntent.getService(this, 2, sn,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)).build());
        }
        if (!hasChallenge) {
            Intent st = new Intent(this, AlarmService.class).setAction(ACTION_STOP);
            b.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Ferma",
                    PendingIntent.getService(this, 3, st,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)).build());
        }

        Notification n = b.build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIF_ID, n);
        }

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sveglia:suona");
            wakeLock.acquire(AUTO_STOP_MS + 60000);
        }

        playSound(alarm);
        if (alarm == null || alarm.vibrate) startVibration();

        // Prova ad aprire subito la schermata (se il sistema lo consente)
        try {
            startActivity(ui);
        } catch (Exception ignored) {
        }

        handler.removeCallbacks(autoStop);
        handler.postDelayed(autoStop, AUTO_STOP_MS);
    }

    private Uri resolveUri(Alarm alarm) {
        if (alarm != null && alarm.ringtone != null) return Uri.parse(alarm.ringtone);
        Uri u = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM);
        if (u == null) u = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_RINGTONE);
        if (u == null) u = Settings.System.DEFAULT_ALARM_ALERT_URI;
        return u;
    }

    private void playSound(Alarm alarm) {
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        Uri[] candidates = {resolveUri(alarm), Settings.System.DEFAULT_ALARM_ALERT_URI,
                Settings.System.DEFAULT_RINGTONE_URI};
        for (Uri uri : candidates) {
            if (uri == null) continue;
            try {
                MediaPlayer mp = new MediaPlayer();
                mp.setAudioAttributes(attrs);
                mp.setDataSource(this, uri);
                mp.setLooping(true);
                mp.prepare();
                boolean gradual = alarm != null && alarm.gradual;
                volume = gradual ? 0.05f : 1f;
                mp.setVolume(volume, volume);
                mp.start();
                player = mp;
                if (gradual) handler.postDelayed(volumeStep, 1000);
                return;
            } catch (Exception ignored) {
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void startVibration() {
        vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (vibrator == null || !vibrator.hasVibrator()) return;
        long[] pattern = {0, 800, 600};
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM).build();
        if (Build.VERSION.SDK_INT >= 26) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0), attrs);
        } else {
            vibrator.vibrate(pattern, 0, attrs);
        }
    }

    private void stopSound() {
        handler.removeCallbacks(volumeStep);
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
            }
            player.release();
            player = null;
        }
        if (vibrator != null) {
            vibrator.cancel();
            vibrator = null;
        }
    }

    private void snooze() {
        int id = ringingId;
        Alarm alarm = AlarmStore.get(this, id);
        if (alarm == null) {
            finishAlarm(false);
            return;
        }
        long when = System.currentTimeMillis() + alarm.snoozeMin * 60000L;
        AlarmScheduler.setAt(this, id, when);
        String at = new SimpleDateFormat("HH:mm", Locale.ITALY).format(new Date(when));
        Toast.makeText(this, "Sveglia posticipata alle " + at, Toast.LENGTH_LONG).show();
        endService();
    }

    /** Ferma la sveglia e programma la prossima (o disattiva quelle "una volta"). */
    private void finishAlarm(boolean timedOut) {
        int id = ringingId;
        if (id == AlarmScheduler.TIMER_ID) {
            AlarmStore.prefs(this).edit()
                    .remove(TimerTab.KEY_END).remove(TimerTab.KEY_REMAINING).apply();
        } else if (id > 0) {
            Alarm alarm = AlarmStore.get(this, id);
            if (alarm != null) {
                if (alarm.days == 0) {
                    alarm.enabled = false;
                    AlarmStore.put(this, alarm);
                    AlarmScheduler.cancel(this, id);
                } else {
                    AlarmScheduler.schedule(this, alarm);
                }
            }
        }
        if (timedOut) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(2, builder(this, CHANNEL_INFO)
                        .setSmallIcon(R.drawable.ic_sveglia)
                        .setContentTitle("Sveglia non fermata")
                        .setContentText("La sveglia ha suonato per 10 minuti e si è spenta da sola.")
                        .setAutoCancel(true)
                        .build());
            }
        }
        endService();
    }

    private void endService() {
        handler.removeCallbacks(autoStop);
        stopSound();
        ringingId = -1;
        Intent done = new Intent(BROADCAST_FINISHED);
        done.setPackage(getPackageName());
        sendBroadcast(done);
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        wakeLock = null;
        if (Build.VERSION.SDK_INT >= 24) stopForeground(Service.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        stopSound();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }
}
