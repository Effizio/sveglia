package it.davidemiocic.sveglia;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.Settings;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/** Mantiene un solo riproduttore, con ricaduta su un suono incluso nell'APK. */
final class AlarmAudio {
    static final AudioAttributes ATTRIBUTES = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
    private static final long PREPARE_TIMEOUT = 3000;
    private final Context context;
    private final Handler handler;
    private final AudioManager manager;
    private final List<Uri> candidates = new ArrayList<>();
    private final AudioManager.OnAudioFocusChangeListener focusListener = this::onFocusChanged;
    private MediaPlayer player;
    private Vibrator vibrator;
    private AudioFocusRequest focus;
    private boolean legacyFocus;
    private boolean vibrateByDefault;
    private boolean soundUnavailable;
    private boolean ducked;
    private boolean retriedFocus;
    private boolean prepared;
    private boolean pausedByFocus;
    private boolean gradual;
    private int next;
    private float volume;
    private final Runnable prepareTimeout = this::tryNext;
    private final Runnable retryFocus = this::requestFocus;
    private final Runnable ramp = new Runnable() {
        @Override public void run() {
            if (player == null || !prepared || pausedByFocus) return;
            volume = Math.min(1f, volume + 0.02f);
            applyVolume();
            if (volume < 1f) handler.postDelayed(this, 1000);
        }
    };

    AlarmAudio(Context context, Handler handler) {
        this.context = context;
        this.handler = handler;
        manager = context.getSystemService(AudioManager.class);
    }

    void start(Alarm alarm) {
        gradual = alarm != null && alarm.gradual;
        boolean unlocked = AlarmStore.isUnlocked(context);
        if (unlocked) {
            if (alarm != null && alarm.ringtone != null) candidates.add(Uri.parse(alarm.ringtone));
            candidates.add(Settings.System.DEFAULT_ALARM_ALERT_URI);
            candidates.add(Settings.System.DEFAULT_RINGTONE_URI);
        }
        candidates.add(Uri.parse("android.resource://" + context.getPackageName() + "/" + R.raw.alarm_fallback));
        requestFocus();
        vibrateByDefault = alarm == null || alarm.vibrate
                || manager.getStreamVolume(AudioManager.STREAM_ALARM) == 0;
        if (vibrateByDefault) vibrate();
        tryNext();
    }

    @SuppressWarnings("deprecation")
    private void requestFocus() {
        boolean granted;
        if (Build.VERSION.SDK_INT >= 26) {
            if (focus == null) {
                focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(ATTRIBUTES)
                        .setOnAudioFocusChangeListener(focusListener, handler).build();
            }
            granted = manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } else {
            legacyFocus = manager.requestAudioFocus(focusListener, AudioManager.STREAM_ALARM,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            granted = legacyFocus;
        }
        // Una richiesta iniziale negata non impedisce l'avviso. Dopo una perdita permanente
        // riproviamo una volta, mentre la vibrazione mantiene attiva la segnalazione.
        if (granted && pausedByFocus) onFocusChanged(AudioManager.AUDIOFOCUS_GAIN);
    }

    private void onFocusChanged(int change) {
        pausedByFocus = change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                || change == AudioManager.AUDIOFOCUS_LOSS;
        ducked = change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK;
        if (pausedByFocus) vibrate();
        if (change == AudioManager.AUDIOFOCUS_LOSS && !retriedFocus) {
            retriedFocus = true;
            handler.postDelayed(retryFocus, 2000);
        }
        if (change == AudioManager.AUDIOFOCUS_GAIN) {
            handler.removeCallbacks(retryFocus);
            if (!vibrateByDefault && !soundUnavailable) cancelVibration();
        }
        if (player == null || !prepared) return;
        try {
            applyVolume();
            if (pausedByFocus) player.pause();
            else if (!player.isPlaying()) player.start();
            handler.removeCallbacks(ramp);
            if (!pausedByFocus && volume < 1f) handler.postDelayed(ramp, 1000);
        } catch (IllegalStateException exception) {
            tryNext();
        }
    }

    private void applyVolume() {
        float gain = ducked ? volume * 0.3f : volume;
        player.setVolume(gain, gain);
    }

    private void tryNext() {
        releasePlayer();
        while (next < candidates.size()) {
            Uri uri = candidates.get(next++);
            MediaPlayer candidate = new MediaPlayer();
            player = candidate;
            try {
                candidate.setAudioAttributes(ATTRIBUTES);
                candidate.setDataSource(context, uri);
                candidate.setLooping(true);
                candidate.setOnErrorListener((failed, what, extra) -> {
                    if (player == failed) tryNext();
                    return true;
                });
                candidate.setOnPreparedListener(this::onPrepared);
                candidate.prepareAsync();
                handler.postDelayed(prepareTimeout, PREPARE_TIMEOUT);
                return;
            } catch (java.io.IOException | RuntimeException exception) {
                Log.w("Sveglia", "Sorgente audio indisponibile", exception);
                releasePlayer();
            }
        }
        soundUnavailable = true;
        vibrate();
    }

    private void onPrepared(MediaPlayer candidate) {
        if (player != candidate) return;
        handler.removeCallbacks(prepareTimeout);
        try {
            prepared = true;
            volume = gradual ? 0.05f : 1f;
            applyVolume();
            if (!pausedByFocus) candidate.start();
            if (gradual) handler.postDelayed(ramp, 1000);
        } catch (IllegalStateException exception) {
            tryNext();
        }
    }

    @SuppressWarnings("deprecation")
    private void vibrate() {
        if (vibrator != null) return;
        if (Build.VERSION.SDK_INT >= 31) {
            VibratorManager vibrators = context.getSystemService(VibratorManager.class);
            if (vibrators != null) vibrator = vibrators.getDefaultVibrator();
        } else {
            vibrator = context.getSystemService(Vibrator.class);
        }
        if (vibrator == null || !vibrator.hasVibrator()) return;
        long[] pattern = {0, 800, 600};
        if (Build.VERSION.SDK_INT >= 26) vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0), ATTRIBUTES);
        else vibrator.vibrate(pattern, 0, ATTRIBUTES);
    }

    private void releasePlayer() {
        handler.removeCallbacks(ramp);
        handler.removeCallbacks(prepareTimeout);
        if (player != null) player.release();
        player = null;
        prepared = false;
    }

    private void cancelVibration() {
        if (vibrator != null) vibrator.cancel();
        vibrator = null;
    }

    @SuppressWarnings("deprecation")
    void close() {
        releasePlayer();
        handler.removeCallbacks(retryFocus);
        cancelVibration();
        if (focus != null && Build.VERSION.SDK_INT >= 26) manager.abandonAudioFocusRequest(focus);
        if (legacyFocus) manager.abandonAudioFocus(focusListener);
    }
}
