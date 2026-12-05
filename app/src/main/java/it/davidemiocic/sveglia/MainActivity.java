package it.davidemiocic.sveglia;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Schermata principale con tre schede: Sveglie, Timer, Cronometro. */
public class MainActivity extends Activity {
    private FrameLayout content;
    private final Button[] tabButtons = new Button[3];
    private AlarmsTab alarmsTab;
    private TimerTab timerTab;
    private StopwatchTab stopwatchTab;
    private int currentTab = 0;
    private TextView warning;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.styleSystemBars(this);
        AlarmService.createChannels(this);

        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        Ui.applyInsets(root);

        warning = Ui.text(this, "", 14, Ui.TEXT, false);
        warning.setBackground(Ui.rounded(this, Ui.DANGER, 12));
        int p = Ui.dp(this, 12);
        warning.setPadding(p, p, p, p);
        warning.setVisibility(View.GONE);
        root.addView(warning, Ui.matchWrap(this, 8));

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(Ui.CARD);
        String[] names = {"⏰  Sveglie", "⏳  Timer", "⏱  Cronometro"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            Button b = Ui.button(this, names[i], Ui.CARD, Ui.TEXT_DIM);
            b.setTextSize(14);
            b.setOnClickListener(v -> showTab(idx));
            tabButtons[i] = b;
            bar.addView(b, Ui.weight(this, 1, 4));
        }
        root.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        Button privacy = Ui.button(this, getString(R.string.privacy_title), Ui.BG, Ui.TEXT_DIM);
        privacy.setTextSize(13);
        privacy.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(R.string.privacy_title)
                .setMessage(R.string.privacy_body)
                .setPositiveButton(android.R.string.ok, null)
                .show());
        root.addView(privacy, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        setContentView(root);

        alarmsTab = new AlarmsTab(this);
        timerTab = new TimerTab(this);
        stopwatchTab = new StopwatchTab(this);

        if (savedInstanceState != null) currentTab = savedInstanceState.getInt("tab", 0);
        showTab(currentTab);
        askNotificationPermission();
        AlarmScheduler.rescheduleAll(this, false);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", currentTab);
    }

    private void showTab(int idx) {
        pauseCurrent();
        currentTab = idx;
        content.removeAllViews();
        View v = idx == 0 ? alarmsTab.view() : idx == 1 ? timerTab.view() : stopwatchTab.view();
        content.addView(v, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.TOP));
        for (int i = 0; i < 3; i++) {
            tabButtons[i].setTextColor(i == idx ? Ui.ACCENT : Ui.TEXT_DIM);
        }
        resumeCurrent();
    }

    private void pauseCurrent() {
        if (timerTab != null && currentTab == 1) timerTab.onPause();
        if (stopwatchTab != null && currentTab == 2) stopwatchTab.onPause();
    }

    private void resumeCurrent() {
        if (currentTab == 0) alarmsTab.refresh();
        else if (currentTab == 1) timerTab.onResume();
        else stopwatchTab.onResume();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (AlarmService.ringing != null) {
            startActivity(AlarmService.screenIntent(this, AlarmService.ringing));
        } else if (!AlarmScheduler.queued(this).isEmpty()) {
            startService(new Intent(this, AlarmService.class).setAction(AlarmService.ACTION_START)
                    .putExtra(AlarmService.EXTRA_OPEN_FROM_APP, true));
        }
        resumeCurrent();
        checkPermissions();
    }

    @Override
    protected void onPause() {
        super.onPause();
        pauseCurrent();
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    /** Mostra un avviso cliccabile se manca un permesso importante per far suonare le sveglie. */
    private void checkPermissions() {
        AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 31 && am != null && !am.canScheduleExactAlarms()) {
            showWarning("Per suonare all'orario esatto la sveglia ha bisogno del permesso \"Sveglie e promemoria\". Tocca qui per attivarlo.",
                    new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName())));
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            showWarning("Le notifiche sono disattivate: senza di esse la sveglia potrebbe non comparire. Tocca qui per attivarle.", i);
            return;
        }
        if (Build.VERSION.SDK_INT >= 34 && nm != null && !nm.canUseFullScreenIntent()) {
            showWarning("Per mostrare la sveglia a schermo intero serve il permesso \"Notifiche a schermo intero\". Tocca qui per attivarlo.",
                    new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + getPackageName())));
            return;
        }
        warning.setVisibility(View.GONE);
    }

    private void showWarning(String msg, Intent intent) {
        warning.setText(msg);
        warning.setVisibility(View.VISIBLE);
        warning.setOnClickListener(v -> {
            try {
                startActivity(intent);
            } catch (Exception e) {
                Intent app = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(app);
            }
        });
    }
}
