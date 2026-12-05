package it.davidemiocic.sveglia;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Random;

/** Schermata che compare quando la sveglia suona. */
public class RingActivity extends Activity implements SensorEventListener {
    private static final int MATH_ROUNDS = 3;
    private static final int SHAKES_NEEDED = 20;

    private AlarmScheduler.Occurrence occurrence;
    private Alarm alarm;
    private TextView clock;
    private LinearLayout challengeBox;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();

    // calcoli
    private int mathAnswer;
    private int mathSolved;
    private TextView mathQuestion;
    private EditText mathInput;

    // scuoti
    private SensorManager sensors;
    private int shakes;
    private long lastShake;
    private ProgressBar shakeBar;
    private TextView shakeText;

    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            clock.setText(new SimpleDateFormat("HH:mm", Locale.ITALY).format(new Date()));
            handler.postDelayed(this, 1000);
        }
    };

    private final Runnable ringingChanged = () -> {
        if (AlarmService.ringing == null) finish();
        else render(AlarmService.ringing);
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        showOverLockScreen();
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> {});
        }
        showIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        showIntent(intent);
    }

    private void showIntent(Intent intent) {
        AlarmScheduler.Occurrence active = AlarmService.ringing;
        if (active == null || !active.matches(intent.getIntExtra(AlarmScheduler.EXTRA_ID, -1),
                intent.getLongExtra(AlarmScheduler.EXTRA_AT, 0))) {
            if (occurrence != active || active == null) finish();
            return;
        }
        if (occurrence != active) render(active);
    }

    private void render(AlarmScheduler.Occurrence active) {
        if (sensors != null) sensors.unregisterListener(this);
        occurrence = active;
        alarm = active.id == AlarmScheduler.TIMER_ID ? null : AlarmStore.get(this, active.id);

        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = Ui.dp(this, 24);
        root.setPadding(pad, Ui.dp(this, 60), pad, pad);

        clock = Ui.text(this, "", 84, Ui.TEXT, true);
        clock.setGravity(Gravity.CENTER);
        root.addView(clock);

        String title = active.id == AlarmScheduler.TIMER_ID ? "⏳  Tempo scaduto!" : "⏰  Sveglia";
        if (alarm != null && AlarmStore.isUnlocked(this) && !alarm.label.isEmpty()) {
            title = "⏰  " + alarm.label;
        }
        TextView t = Ui.text(this, title, 24, Ui.ACCENT, true);
        t.setGravity(Gravity.CENTER);
        root.addView(t, Ui.matchWrap(this, 8));

        challengeBox = Ui.column(this);
        challengeBox.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(challengeBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        if (alarm != null) {
            Button snooze = Ui.button(this, "😴  Posticipa " + alarm.snoozeMin + " min", Ui.CARD, Ui.TEXT);
            snooze.setTextSize(20);
            snooze.setMinHeight(Ui.dp(this, 64));
            snooze.setOnClickListener(v -> sendToService(AlarmService.ACTION_SNOOZE));
            root.addView(snooze, Ui.matchWrap(this, 6));
        }

        Button stop = Ui.button(this, "Ferma", Ui.ACCENT, Ui.BG);
        stop.setTextSize(22);
        stop.setMinHeight(Ui.dp(this, 72));
        stop.setOnClickListener(v -> onStopPressed(stop));
        root.addView(stop, Ui.matchWrap(this, 6));

        Ui.applyInsets(root);
        setContentView(root);
        handler.removeCallbacks(clockTick);
        clockTick.run();
    }

    @SuppressWarnings("deprecation")
    private void showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Ui.styleSystemBars(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (occurrence == null || AlarmService.ringing == null) {
            finish();
            return;
        }
        AlarmService.ringingChanged = ringingChanged;
        if (occurrence != AlarmService.ringing) render(AlarmService.ringing);
        handler.removeCallbacks(clockTick);
        handler.post(clockTick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(clockTick);
        if (AlarmService.ringingChanged == ringingChanged) AlarmService.ringingChanged = null;
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(clockTick);
        if (sensors != null) sensors.unregisterListener(this);
        super.onDestroy();
    }

    // Android 13+ usa il callback registrato in onCreate.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        // Il tasto indietro non spegne la sveglia
    }

    private void sendToService(String action) {
        Intent i = new Intent(this, AlarmService.class);
        if (occurrence == null) return;
        i.setAction(action);
        i.putExtra(AlarmScheduler.EXTRA_ID, occurrence.id);
        i.putExtra(AlarmScheduler.EXTRA_AT, occurrence.at);
        startService(i);
    }

    private void onStopPressed(Button stop) {
        if (alarm == null || alarm.challenge == Alarm.CHALLENGE_NONE) {
            sendToService(AlarmService.ACTION_STOP);
            return;
        }
        stop.setVisibility(View.GONE);
        if (alarm.challenge == Alarm.CHALLENGE_MATH) startMath();
        else startShake();
    }

    // ---------- Sfida: calcoli ----------

    private void startMath() {
        challengeBox.removeAllViews();
        challengeBox.addView(Ui.spacer(this, 30));
        mathQuestion = Ui.text(this, "", 40, Ui.TEXT, true);
        mathQuestion.setGravity(Gravity.CENTER);
        challengeBox.addView(mathQuestion, Ui.matchWrap(this, 8));

        mathInput = new EditText(this);
        mathInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
        mathInput.setTextSize(32);
        mathInput.setTextColor(Ui.TEXT);
        mathInput.setGravity(Gravity.CENTER);
        mathInput.setHint("?");
        mathInput.setHintTextColor(Ui.TEXT_DIM);
        mathInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        mathInput.setOnEditorActionListener((v, id, ev) -> {
            checkMath();
            return true;
        });
        challengeBox.addView(mathInput, Ui.matchWrap(this, 8));

        Button ok = Ui.button(this, "Conferma", Ui.ACCENT, Ui.BG);
        ok.setOnClickListener(v -> checkMath());
        challengeBox.addView(ok, Ui.matchWrap(this, 8));

        mathSolved = 0;
        nextMath();
        mathInput.requestFocus();
    }

    private void nextMath() {
        int type = random.nextInt(3);
        int a, b;
        String q;
        if (type == 0) {
            a = 12 + random.nextInt(78);
            b = 12 + random.nextInt(78);
            mathAnswer = a + b;
            q = a + " + " + b;
        } else if (type == 1) {
            a = 40 + random.nextInt(60);
            b = 11 + random.nextInt(a - 11);
            mathAnswer = a - b;
            q = a + " − " + b;
        } else {
            a = 3 + random.nextInt(10);
            b = 3 + random.nextInt(10);
            mathAnswer = a * b;
            q = a + " × " + b;
        }
        mathQuestion.setText(getString(R.string.math_progress, q, mathSolved + 1, MATH_ROUNDS));
        mathQuestion.setTextSize(34);
        mathInput.setText("");
    }

    private void checkMath() {
        String s = mathInput.getText().toString().trim();
        int value;
        try {
            value = Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return;
        }
        if (value == mathAnswer) {
            mathSolved++;
            if (mathSolved >= MATH_ROUNDS) {
                sendToService(AlarmService.ACTION_STOP);
            } else {
                nextMath();
            }
        } else {
            mathInput.setText("");
            mathInput.setError("Sbagliato, riprova");
            nextMath();
        }
    }

    // ---------- Sfida: scuoti ----------

    private void startShake() {
        challengeBox.removeAllViews();
        challengeBox.addView(Ui.spacer(this, 40));
        shakeText = Ui.text(this, "Scuoti forte il telefono!", 26, Ui.TEXT, true);
        shakeText.setGravity(Gravity.CENTER);
        challengeBox.addView(shakeText, Ui.matchWrap(this, 8));
        shakeBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        shakeBar.setMax(SHAKES_NEEDED);
        shakeBar.setProgress(0);
        LinearLayout.LayoutParams lp = Ui.matchWrap(this, 16);
        lp.height = Ui.dp(this, 24);
        challengeBox.addView(shakeBar, lp);

        sensors = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        Sensor acc = sensors != null ? sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) : null;
        if (acc == null) {
            // Nessun sensore: ripiego sui calcoli
            startMath();
            return;
        }
        shakes = 0;
        sensors.registerListener(this, acc, SensorManager.SENSOR_DELAY_GAME);
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        float gx = e.values[0] / SensorManager.GRAVITY_EARTH;
        float gy = e.values[1] / SensorManager.GRAVITY_EARTH;
        float gz = e.values[2] / SensorManager.GRAVITY_EARTH;
        double g = Math.sqrt(gx * gx + gy * gy + gz * gz);
        long now = System.currentTimeMillis();
        if (g > 2.2 && now - lastShake > 250) {
            lastShake = now;
            shakes++;
            shakeBar.setProgress(shakes);
            shakeText.setText(getString(R.string.shake_progress, shakes, SHAKES_NEEDED));
            if (shakes >= SHAKES_NEEDED) {
                sensors.unregisterListener(this);
                sendToService(AlarmService.ACTION_STOP);
            }
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }
}
