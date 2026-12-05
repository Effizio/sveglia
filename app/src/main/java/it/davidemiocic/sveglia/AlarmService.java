package it.davidemiocic.sveglia;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;

import java.util.List;

/** Suona gli eventi in coda, uno alla volta. Ogni azione identifica la sua occorrenza. */
public class AlarmService extends Service {
    static final String EXTRA_OPEN_FROM_APP = "open_from_app";
    public static final String ACTION_START = "it.davidemiocic.sveglia.START";
    public static final String ACTION_STOP = "it.davidemiocic.sveglia.STOP";
    public static final String ACTION_SNOOZE = "it.davidemiocic.sveglia.SNOOZE";

    private static final String CHANNEL_RING = "sveglia_suona";
    private static final String CHANNEL_FALLBACK = "sveglia_fallback";
    private static final String CHANNEL_MISSED = "sveglia_info";
    private static final int NOTIFICATION_ID = 1;

    static AlarmScheduler.Occurrence ringing;
    static Runnable ringingChanged;
    private PowerManager.WakeLock wakeLock;
    private AlarmAudio audio;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoStop = () -> finishCurrent(false, true);

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    static void createChannels(Context context) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel ring = new NotificationChannel(CHANNEL_RING, "Sveglia che suona",
                NotificationManager.IMPORTANCE_HIGH);
        ring.setSound(null, null);
        ring.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        manager.createNotificationChannel(ring);
        NotificationChannel fallback = new NotificationChannel(CHANNEL_FALLBACK, "Avvisi sveglia",
                NotificationManager.IMPORTANCE_HIGH);
        fallback.setSound(Settings.System.DEFAULT_ALARM_ALERT_URI, AlarmAudio.ATTRIBUTES);
        fallback.enableVibration(true);
        manager.createNotificationChannel(fallback);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL_MISSED, "Informazioni sveglia",
                NotificationManager.IMPORTANCE_LOW));
    }

    @SuppressWarnings("deprecation")
    private static Notification.Builder builder(Context context, String channel) {
        if (Build.VERSION.SDK_INT >= 26) return new Notification.Builder(context, channel);
        return new Notification.Builder(context);
    }

    private static boolean notificationsAllowed(Context context) {
        return Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    static void notifyFallback(Context context) {
        if (!notificationsAllowed(context)) return;
        createChannels(context);
        PendingIntent open = PendingIntent.getActivity(context, 0,
                new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification notification = builder(context, CHANNEL_FALLBACK)
                .setSmallIcon(R.drawable.ic_sveglia)
                .setCategory(Notification.CATEGORY_ALARM)
                .setContentTitle("Sveglia o timer in attesa")
                .setContentText("Apri Sveglia per riprendere la segnalazione.")
                .setContentIntent(open).setAutoCancel(true).build();
        context.getSystemService(NotificationManager.class).notify(2, notification);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        int id = intent == null ? -1 : intent.getIntExtra(AlarmScheduler.EXTRA_ID, -1);
        long at = intent == null ? 0 : intent.getLongExtra(AlarmScheduler.EXTRA_AT, 0);
        if (ACTION_START.equals(action) || intent == null) {
            AlarmScheduler.enqueue(this, id, at);
            if (ringing == null && !ringNext()) {
                // startForegroundService richiede la promozione anche se la scadenza è stata annullata.
                createChannels(this);
                foreground(builder(this, CHANNEL_RING).setSmallIcon(R.drawable.ic_sveglia)
                        .setContentTitle(getString(R.string.app_name)).build());
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelfResult(startId);
                return START_NOT_STICKY;
            }
            if (intent != null && intent.getBooleanExtra(EXTRA_OPEN_FROM_APP, false)) {
                startActivity(screenIntent(this, ringing).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        } else if (ringing != null && ringing.matches(id, at)) {
            if (ACTION_STOP.equals(action)) finishCurrent(false, false);
            if (ACTION_SNOOZE.equals(action) && id != AlarmScheduler.TIMER_ID) finishCurrent(true, false);
        } else if (ringing == null) {
            stopSelfResult(startId);
        }
        return ringing == null ? START_NOT_STICKY : START_STICKY;
    }

    private boolean ringNext() {
        List<AlarmScheduler.Occurrence> events = AlarmScheduler.queued(this);
        for (AlarmScheduler.Occurrence event : events) {
            Alarm alarm = AlarmStore.get(this, event.id);
            if ((event.id != AlarmScheduler.TIMER_ID && (alarm == null || !alarm.enabled))
                    || System.currentTimeMillis() - event.queuedAt >= AlarmScheduler.QUEUE_LIMIT) {
                AlarmScheduler.complete(this, event, false);
                continue;
            }
            ringing = event;
            startRinging(event, alarm);
            return true;
        }
        return false;
    }

    private void startRinging(AlarmScheduler.Occurrence event, Alarm alarm) {
        createChannels(this);
        NotificationManager manager = getSystemService(NotificationManager.class);
        boolean showLabel = AlarmStore.isUnlocked(this) && alarm != null && !alarm.label.isEmpty();
        String title = alarm == null ? "Tempo scaduto!" : showLabel ? alarm.label : "Sveglia " + alarm.timeText();
        PendingIntent screen = PendingIntent.getActivity(this, 0,
                screenIntent(this, event)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION),
                PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder notification = builder(this, CHANNEL_RING)
                .setSmallIcon(R.drawable.ic_sveglia)
                .setContentTitle(title)
                .setContentText(alarm == null ? "Il timer è finito" : "Tocca per aprire la sveglia")
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOngoing(true)
                .setContentIntent(screen);
        if (Build.VERSION.SDK_INT < 34 || manager.canUseFullScreenIntent()) {
            notification.setFullScreenIntent(screen, true);
        }
        if (Build.VERSION.SDK_INT < 26) setLegacyPriority(notification);
        if (alarm != null) notification.addAction(action(ACTION_SNOOZE, "Posticipa " + alarm.snoozeMin + " min", event));
        if (alarm == null || alarm.challenge == Alarm.CHALLENGE_NONE) {
            notification.addAction(action(ACTION_STOP, "Ferma", event));
        }
        foreground(notification.build());
        manager.cancel(2);

        PowerManager power = getSystemService(PowerManager.class);
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sveglia:suona");
        wakeLock.acquire(AlarmScheduler.RING_LIMIT + 60_000);

        audio = new AlarmAudio(this, handler);
        audio.start(alarm);
        handler.postDelayed(autoStop, AlarmScheduler.RING_LIMIT);
    }

    @SuppressWarnings("deprecation")
    private static void setLegacyPriority(Notification.Builder notification) {
        notification.setPriority(Notification.PRIORITY_MAX);
    }

    static Intent screenIntent(Context context, AlarmScheduler.Occurrence event) {
        return eventIntent(context, RingActivity.class, "screen", event);
    }

    private static Intent eventIntent(Context context, Class<?> component, String action,
            AlarmScheduler.Occurrence event) {
        return new Intent(context, component).setAction(action)
                .setData(AlarmScheduler.intentData(context, action + "/" + event.id + "/" + event.at))
                .putExtra(AlarmScheduler.EXTRA_ID, event.id).putExtra(AlarmScheduler.EXTRA_AT, event.at);
    }

    private Notification.Action action(String action, String label, AlarmScheduler.Occurrence event) {
        PendingIntent pending = PendingIntent.getService(this, 0, eventIntent(this, AlarmService.class, action, event),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder((android.graphics.drawable.Icon) null, label, pending).build();
    }

    private void foreground(Notification notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void finishCurrent(boolean snooze, boolean timedOut) {
        AlarmScheduler.Occurrence previous = ringing;
        if (previous == null) return;
        releasePlayback();
        AlarmScheduler.complete(this, previous, snooze);
        if (timedOut && notificationsAllowed(this)) {
            getSystemService(NotificationManager.class).notify(previous.key(), 3, builder(this, CHANNEL_MISSED)
                    .setSmallIcon(R.drawable.ic_sveglia).setContentTitle("Avviso non fermato")
                    .setContentText("La segnalazione è terminata dopo 10 minuti.")
                    .setAutoCancel(true).build());
        }
        ringing = null;
        if (!ringNext()) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
        if (ringingChanged != null) ringingChanged.run();
    }

    private void releasePlayback() {
        handler.removeCallbacksAndMessages(null);
        if (audio != null) audio.close();
        audio = null;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        wakeLock = null;
    }

    @Override public void onDestroy() {
        releasePlayback();
        ringing = null;
        super.onDestroy();
    }
}
