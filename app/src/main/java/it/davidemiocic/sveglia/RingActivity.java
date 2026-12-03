package it.davidemiocic.sveglia;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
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

    private int alarmId;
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

    private final BroadcastReceiver finished = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            finish();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        showOverLockScreen();

        alarmId = getIntent().getIntExtra(AlarmScheduler.EXTRA_ID, -1);
        alarm = alarmId == AlarmScheduler.TIMER_ID ? null : AlarmStore.get(this, alarmId);

        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = Ui.dp(this, 24);
        root.setPadding(pad, Ui.dp(this, 60), pad, pad);

        clock = Ui.text(this, "", 84, Ui.TEXT, true);
        clock.setGravity(Gravity.CENTER);
        root.addView(clock);

        String title = alarm == null ? "⏳  Tempo scaduto!" :
                (alarm.label.isEmpty() ? "⏰  Sveglia" : "⏰  " + alarm.label);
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

        setContentView(root);

        IntentFilter f = new IntentFilter(AlarmService.BROADCAST_FINISHED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(finished, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(finished, f);
    }

    @SuppressWarnings("deprecation")
    private void showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null) km.requestDismissKeyguard(this, null);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                    | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(clockTick);
        // Se la sveglia non sta più suonando (es. fermata dalla notifica) chiudo la schermata
        if (AlarmService.ringingId == -1) finish();
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(clockTick);
    }

    @Override
    protected void onDestroy() {
        try {
            unregisterReceiver(finished);
        } catch (Exception ignored) {
        }
        if (sensors != null) sensors.unregisterListener(this);
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        // Il tasto indietro non spegne la sveglia
    }

    private void sendToService(String action) {
        Intent i = new Intent(this, AlarmService.class);
        i.setAction(action);
        try {
            startService(i);
        } catch (Exception ignored) {
        }
        finish();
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
        mathQuestion.setText(q + " = ?\n" + "(" + (mathSolved + 1) + " di " + MATH_ROUNDS + ")");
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
            shakeText.setText("Scuoti forte il telefono!\n" + shakes + " / " + SHAKES_NEEDED);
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
