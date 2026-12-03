package it.davidemiocic.sveglia;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/** Scheda Cronometro con giri. Continua a contare anche se chiudi l'app. */
public class StopwatchTab {
    private static final String KEY_BASE = "sw_base";       // elapsedRealtime di partenza se in corso
    private static final String KEY_ACCUM = "sw_accum";     // ms accumulati prima dell'ultima partenza
    private static final String KEY_RUNNING = "sw_running";
    private static final String KEY_LAPS = "sw_laps";       // tempi dei giri separati da virgola

    private final Activity act;
    private final LinearLayout root;
    private final TextView display;
    private final LinearLayout laps;
    private final Button startBtn, lapBtn;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (running()) display.setText(format(elapsed()));
            handler.postDelayed(this, 40);
        }
    };

    public StopwatchTab(Activity act) {
        this.act = act;
        root = Ui.column(act);
        int pad = Ui.dp(act, 16);
        root.setPadding(pad, pad, pad, pad);
        root.addView(Ui.text(act, "Cronometro", 30, Ui.TEXT, true));
        root.addView(Ui.spacer(act, 24));

        display = Ui.text(act, "00:00,00", 60, Ui.TEXT, true);
        display.setGravity(Gravity.CENTER);
        root.addView(display, Ui.matchWrap(act, 0));
        root.addView(Ui.spacer(act, 16));

        LinearLayout buttons = Ui.row(act);
        lapBtn = Ui.button(act, "Giro", Ui.CARD, Ui.TEXT);
        lapBtn.setOnClickListener(v -> lapOrReset());
        startBtn = Ui.button(act, "Avvia", Ui.ACCENT, Ui.BG);
        startBtn.setOnClickListener(v -> startOrStop());
        buttons.addView(lapBtn, Ui.weight(act, 1, 4));
        buttons.addView(startBtn, Ui.weight(act, 1, 4));
        root.addView(buttons, Ui.matchWrap(act, 0));

        laps = Ui.column(act);
        ScrollView sv = new ScrollView(act);
        sv.addView(laps);
        root.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private SharedPreferences prefs() {
        return AlarmStore.prefs(act);
    }

    public View view() {
        return root;
    }

    private boolean running() {
        return prefs().getBoolean(KEY_RUNNING, false);
    }

    private long elapsed() {
        long accum = prefs().getLong(KEY_ACCUM, 0);
        if (running()) {
            long base = prefs().getLong(KEY_BASE, SystemClock.elapsedRealtime());
            // Se il telefono è stato riavviato, elapsedRealtime è ripartito: evito valori negativi
            accum += Math.max(0, SystemClock.elapsedRealtime() - base);
        }
        return accum;
    }

    private static String format(long ms) {
        long cs = (ms / 10) % 100;
        long s = (ms / 1000) % 60;
        long m = (ms / 60000) % 60;
        long h = ms / 3600000;
        if (h > 0) return String.format(Locale.ITALY, "%d:%02d:%02d,%02d", h, m, s, cs);
        return String.format(Locale.ITALY, "%02d:%02d,%02d", m, s, cs);
    }

    private void startOrStop() {
        if (running()) {
            prefs().edit().putLong(KEY_ACCUM, elapsed()).putBoolean(KEY_RUNNING, false).apply();
        } else {
            prefs().edit().putLong(KEY_BASE, SystemClock.elapsedRealtime()).putBoolean(KEY_RUNNING, true).apply();
        }
        refresh();
    }

    private void lapOrReset() {
        if (running()) {
            String l = prefs().getString(KEY_LAPS, "");
            l = l.isEmpty() ? String.valueOf(elapsed()) : l + "," + elapsed();
            prefs().edit().putString(KEY_LAPS, l).apply();
        } else {
            prefs().edit().remove(KEY_ACCUM).remove(KEY_BASE).remove(KEY_LAPS)
                    .putBoolean(KEY_RUNNING, false).apply();
        }
        refresh();
    }

    private void refresh() {
        boolean run = running();
        startBtn.setText(run ? "Stop" : elapsed() > 0 ? "Riprendi" : "Avvia");
        lapBtn.setText(run ? "Giro" : "Azzera");
        lapBtn.setEnabled(run || elapsed() > 0);
        lapBtn.setAlpha(run || elapsed() > 0 ? 1f : 0.4f);
        display.setText(format(elapsed()));

        laps.removeAllViews();
        String l = prefs().getString(KEY_LAPS, "");
        if (l.isEmpty()) return;
        String[] parts = l.split(",");
        long prev = 0;
        long[] times = new long[parts.length];
        long[] splits = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                times[i] = Long.parseLong(parts[i]);
            } catch (NumberFormatException e) {
                times[i] = prev;
            }
            splits[i] = times[i] - prev;
            prev = times[i];
        }
        for (int i = parts.length - 1; i >= 0; i--) {
            LinearLayout row = Ui.row(act);
            int p = Ui.dp(act, 10);
            row.setPadding(p, p, p, p);
            TextView n = Ui.text(act, "Giro " + (i + 1), 16, Ui.TEXT_DIM, false);
            TextView sp = Ui.text(act, "+" + format(splits[i]), 16, Ui.TEXT_DIM, false);
            TextView t = Ui.text(act, format(times[i]), 16, Ui.TEXT, true);
            t.setGravity(Gravity.END);
            row.addView(n, Ui.weight(act, 1, 0));
            row.addView(sp, Ui.weight(act, 1, 0));
            row.addView(t, Ui.weight(act, 1, 0));
            laps.addView(row);
        }
    }

    public void onResume() {
        refresh();
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    public void onPause() {
        handler.removeCallbacks(tick);
    }
}
