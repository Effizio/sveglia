package it.davidemiocic.sveglia;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.TextView;

import java.util.Locale;

/** Scheda Timer: conto alla rovescia che suona anche a telefono bloccato. */
public class TimerTab {
    public static final String KEY_END = "timer_end";           // ora di fine (ms) se in corso
    public static final String KEY_REMAINING = "timer_remaining"; // ms rimanenti se in pausa
    private static final String KEY_LAST = "timer_last";          // ultima durata impostata (ms)

    private final Activity act;
    private final LinearLayout root;
    private final LinearLayout pickers;
    private final NumberPicker hPick, mPick, sPick;
    private final TextView display;
    private final Button startBtn, resetBtn;
    private final LinearLayout presets;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            update();
            handler.postDelayed(this, 200);
        }
    };

    public TimerTab(Activity act) {
        this.act = act;
        root = Ui.column(act);
        int pad = Ui.dp(act, 16);
        root.setPadding(pad, pad, pad, pad);
        root.addView(Ui.text(act, "Timer", 30, Ui.TEXT, true));
        root.addView(Ui.spacer(act, 24));

        display = Ui.text(act, "00:00:00", 64, Ui.TEXT, true);
        display.setGravity(Gravity.CENTER);
        root.addView(display, Ui.matchWrap(act, 0));

        pickers = Ui.row(act);
        pickers.setGravity(Gravity.CENTER);
        hPick = picker(23);
        mPick = picker(59);
        sPick = picker(59);
        pickers.addView(labeled(hPick, "ore"));
        pickers.addView(labeled(mPick, "min"));
        pickers.addView(labeled(sPick, "sec"));
        root.addView(pickers, Ui.matchWrap(act, 0));

        long last = prefs().getLong(KEY_LAST, 5 * 60000L);
        setPickers(last);

        presets = Ui.row(act);
        int[] mins = {1, 3, 5, 10, 15, 30};
        for (int m : mins) {
            Button b = Ui.button(act, m + "'", Ui.CARD, Ui.TEXT);
            b.setTextSize(14);
            b.setMinHeight(Ui.dp(act, 40));
            b.setOnClickListener(v -> setPickers(m * 60000L));
            presets.addView(b, Ui.weight(act, 1, 3));
        }
        root.addView(presets, Ui.matchWrap(act, 0));
        root.addView(Ui.spacer(act, 16));

        LinearLayout buttons = Ui.row(act);
        resetBtn = Ui.button(act, "Azzera", Ui.CARD, Ui.TEXT);
        resetBtn.setOnClickListener(v -> reset());
        startBtn = Ui.button(act, "Avvia", Ui.ACCENT, Ui.BG);
        startBtn.setOnClickListener(v -> startOrPause());
        buttons.addView(resetBtn, Ui.weight(act, 1, 4));
        buttons.addView(startBtn, Ui.weight(act, 2, 4));
        root.addView(buttons, Ui.matchWrap(act, 0));
    }

    private SharedPreferences prefs() {
        return AlarmStore.prefs(act);
    }

    private NumberPicker picker(int max) {
        NumberPicker p = new NumberPicker(act);
        p.setMinValue(0);
        p.setMaxValue(max);
        p.setFormatter(v -> String.format(Locale.ITALY, "%02d", v));
        return p;
    }

    private View labeled(NumberPicker p, String s) {
        LinearLayout c = Ui.column(act);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.addView(p);
        c.addView(Ui.text(act, s, 13, Ui.TEXT_DIM, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Ui.dp(act, 10), 0, Ui.dp(act, 10), 0);
        c.setLayoutParams(lp);
        return c;
    }

    private void setPickers(long ms) {
        long s = ms / 1000;
        hPick.setValue((int) Math.min(23, s / 3600));
        mPick.setValue((int) ((s / 60) % 60));
        sPick.setValue((int) (s % 60));
    }

    private long pickerMs() {
        return (hPick.getValue() * 3600L + mPick.getValue() * 60L + sPick.getValue()) * 1000L;
    }

    public View view() {
        return root;
    }

    private void startOrPause() {
        long end = prefs().getLong(KEY_END, 0);
        if (end > 0) {
            // pausa
            AlarmScheduler.cancel(act, AlarmScheduler.TIMER_ID);
            prefs().edit().remove(KEY_END)
                    .putLong(KEY_REMAINING, Math.max(0, end - System.currentTimeMillis())).apply();
        } else {
            long remaining = prefs().getLong(KEY_REMAINING, 0);
            if (remaining <= 0) {
                remaining = pickerMs();
                if (remaining <= 0) return;
                prefs().edit().putLong(KEY_LAST, remaining).apply();
            }
            long newEnd = System.currentTimeMillis() + remaining;
            prefs().edit().putLong(KEY_END, newEnd).remove(KEY_REMAINING).apply();
            AlarmScheduler.setAt(act, AlarmScheduler.TIMER_ID, newEnd);
        }
        update();
    }

    private void reset() {
        AlarmScheduler.cancel(act, AlarmScheduler.TIMER_ID);
        prefs().edit().remove(KEY_END).remove(KEY_REMAINING).apply();
        update();
    }

    private void update() {
        long end = prefs().getLong(KEY_END, 0);
        long remaining = prefs().getLong(KEY_REMAINING, 0);
        boolean running = end > 0;
        boolean paused = !running && remaining > 0;
        if (running) remaining = Math.max(0, end - System.currentTimeMillis());

        pickers.setVisibility(running || paused ? View.GONE : View.VISIBLE);
        presets.setVisibility(running || paused ? View.GONE : View.VISIBLE);
        display.setVisibility(running || paused ? View.VISIBLE : View.GONE);
        startBtn.setText(running ? "Pausa" : paused ? "Riprendi" : "Avvia");
        resetBtn.setEnabled(running || paused);
        resetBtn.setAlpha(running || paused ? 1f : 0.4f);

        long s = (remaining + 999) / 1000;
        display.setText(String.format(Locale.ITALY, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60));
    }

    public void onResume() {
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    public void onPause() {
        handler.removeCallbacks(tick);
    }
}
