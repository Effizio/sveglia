package it.davidemiocic.sveglia;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;

/** Creazione e modifica di una sveglia. */
public class AlarmEditActivity extends Activity {
    private static final int REQ_RINGTONE = 10;
    private static final int[] SNOOZE_OPTIONS = {1, 5, 10, 15, 20, 30};
    private static final String[] CHALLENGE_NAMES = {"Nessuna", "Risolvi 3 calcoli", "Scuoti il telefono"};

    private Alarm alarm;
    private TimePicker picker;
    private EditText label;
    private final TextView[] dayViews = new TextView[7];
    private Button ringtoneBtn;
    private Button snoozeBtn;
    private Button challengeBtn;
    private Switch vibrateSw;
    private Switch gradualSw;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.styleSystemBars(this);

        int id = getIntent().getIntExtra(AlarmScheduler.EXTRA_ID, -1);
        alarm = id > 0 ? AlarmStore.get(this, id) : null;
        boolean isNew = alarm == null;
        if (isNew) alarm = new Alarm();

        LinearLayout col = Ui.column(this);
        int pad = Ui.dp(this, 16);
        col.setPadding(pad, pad, pad, pad);
        col.setBackgroundColor(Ui.BG);

        col.addView(Ui.text(this, isNew ? "Nuova sveglia" : "Modifica sveglia", 26, Ui.TEXT, true));

        picker = new TimePicker(this);
        picker.setIs24HourView(true);
        picker.setHour(alarm.hour);
        picker.setMinute(alarm.minute);
        LinearLayout.LayoutParams plp = Ui.matchWrap(this, 0);
        plp.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(picker, plp);

        // Giorni della settimana
        col.addView(sectionTitle("Ripeti"));
        LinearLayout days = Ui.row(this);
        for (int i = 0; i < 7; i++) {
            final int bit = 1 << i;
            TextView d = Ui.text(this, Alarm.DAY_SHORT[i].substring(0, 1), 16, Ui.TEXT, true);
            d.setGravity(Gravity.CENTER);
            int s = Ui.dp(this, 42);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, s, 1f);
            lp.setMargins(Ui.dp(this, 3), 0, Ui.dp(this, 3), 0);
            d.setOnClickListener(v -> {
                alarm.days ^= bit;
                paintDays();
            });
            dayViews[i] = d;
            days.addView(d, lp);
        }
        col.addView(days, Ui.matchWrap(this, 0));
        LinearLayout quick = Ui.row(this);
        quick.addView(smallButton("Lun–Ven", () -> { alarm.days = 0x1F; paintDays(); }), Ui.weight(this, 1, 4));
        quick.addView(smallButton("Weekend", () -> { alarm.days = 0x60; paintDays(); }), Ui.weight(this, 1, 4));
        quick.addView(smallButton("Tutti", () -> { alarm.days = 0x7F; paintDays(); }), Ui.weight(this, 1, 4));
        quick.addView(smallButton("Una volta", () -> { alarm.days = 0; paintDays(); }), Ui.weight(this, 1, 4));
        col.addView(quick, Ui.matchWrap(this, 0));
        paintDays();

        // Nome
        col.addView(sectionTitle("Nome"));
        label = new EditText(this);
        label.setText(alarm.label);
        label.setHint("Es. Lavoro, Palestra…");
        label.setTextColor(Ui.TEXT);
        label.setHintTextColor(Ui.TEXT_DIM);
        label.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        label.setSingleLine(true);
        col.addView(label, Ui.matchWrap(this, 0));

        // Suoneria
        col.addView(sectionTitle("Suoneria"));
        ringtoneBtn = Ui.button(this, "", Ui.CARD, Ui.TEXT);
        ringtoneBtn.setOnClickListener(v -> pickRingtone());
        col.addView(ringtoneBtn, Ui.matchWrap(this, 0));
        paintRingtone();

        vibrateSw = switchRow(col, "Vibrazione", alarm.vibrate);
        gradualSw = switchRow(col, "Volume crescente (1 minuto)", alarm.gradual);

        // Posticipa
        col.addView(sectionTitle("Posticipa"));
        snoozeBtn = Ui.button(this, "", Ui.CARD, Ui.TEXT);
        snoozeBtn.setOnClickListener(v -> chooseSnooze());
        col.addView(snoozeBtn, Ui.matchWrap(this, 0));
        paintSnooze();

        // Sfida per spegnere
        col.addView(sectionTitle("Per spegnerla"));
        challengeBtn = Ui.button(this, "", Ui.CARD, Ui.TEXT);
        challengeBtn.setOnClickListener(v -> chooseChallenge());
        col.addView(challengeBtn, Ui.matchWrap(this, 0));
        paintChallenge();

        col.addView(Ui.spacer(this, 20));
        LinearLayout actions = Ui.row(this);
        if (!isNew) {
            Button del = Ui.button(this, "Elimina", Ui.CARD, Ui.DANGER);
            del.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setMessage("Eliminare questa sveglia?")
                    .setPositiveButton("Elimina", (dlg, w) -> {
                        AlarmScheduler.cancel(this, alarm.id);
                        AlarmStore.delete(this, alarm.id);
                        finish();
                    })
                    .setNegativeButton("Annulla", null)
                    .show());
            actions.addView(del, Ui.weight(this, 1, 4));
        }
        Button save = Ui.button(this, "Salva", Ui.ACCENT, Ui.BG);
        save.setOnClickListener(v -> save());
        actions.addView(save, Ui.weight(this, 2, 4));
        col.addView(actions, Ui.matchWrap(this, 0));

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        Ui.applyInsets(sv);
        sv.addView(col);
        setContentView(sv);
    }

    private TextView sectionTitle(String s) {
        TextView t = Ui.text(this, s, 14, Ui.ACCENT, true);
        t.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, 6));
        return t;
    }

    private Button smallButton(String s, Runnable r) {
        Button b = Ui.button(this, s, Ui.CARD, Ui.TEXT_DIM);
        b.setTextSize(13);
        b.setMinHeight(Ui.dp(this, 40));
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private Switch switchRow(LinearLayout parent, String text, boolean checked) {
        Switch sw = new Switch(this);
        sw.setText(text);
        sw.setTextColor(Ui.TEXT);
        sw.setTextSize(16);
        sw.setChecked(checked);
        int p = Ui.dp(this, 12);
        sw.setPadding(0, p, 0, p);
        parent.addView(sw, Ui.matchWrap(this, 0));
        return sw;
    }

    private void paintDays() {
        for (int i = 0; i < 7; i++) {
            boolean on = (alarm.days & (1 << i)) != 0;
            dayViews[i].setBackground(Ui.rounded(this, on ? Ui.ACCENT : Ui.CARD, 21));
            dayViews[i].setTextColor(on ? Ui.BG : Ui.TEXT_DIM);
        }
    }

    private void paintRingtone() {
        String name = "Suoneria predefinita";
        if (alarm.ringtone != null) {
            try {
                Ringtone r = RingtoneManager.getRingtone(this, Uri.parse(alarm.ringtone));
                if (r != null) name = r.getTitle(this);
            } catch (Exception ignored) {
            }
        }
        ringtoneBtn.setText(getString(R.string.ringtone_selection, name));
    }

    private void paintSnooze() {
        snoozeBtn.setText(getResources().getQuantityString(R.plurals.snooze_selection, alarm.snoozeMin, alarm.snoozeMin));
    }

    private void paintChallenge() {
        challengeBtn.setText(getString(R.string.challenge_selection, CHALLENGE_NAMES[alarm.challenge]));
    }

    @SuppressWarnings("deprecation")
    private void pickRingtone() {
        Intent i = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER);
        i.putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM | RingtoneManager.TYPE_RINGTONE);
        i.putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Scegli la suoneria");
        i.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true);
        i.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false);
        Uri current = alarm.ringtone != null ? Uri.parse(alarm.ringtone)
                : RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        i.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, current);
        try {
            startActivityForResult(i, REQ_RINGTONE);
        } catch (Exception e) {
            Toast.makeText(this, "Selettore suonerie non disponibile", Toast.LENGTH_SHORT).show();
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_RINGTONE && resultCode == RESULT_OK && data != null) {
            Uri uri = android.os.Build.VERSION.SDK_INT >= 33
                    ? data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri.class)
                    : data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
            if (uri == null || RingtoneManager.isDefault(uri)) alarm.ringtone = null;
            else alarm.ringtone = uri.toString();
            paintRingtone();
        }
    }

    private void chooseSnooze() {
        String[] items = new String[SNOOZE_OPTIONS.length];
        int checked = 1;
        for (int i = 0; i < items.length; i++) {
            items[i] = SNOOZE_OPTIONS[i] + " minuti";
            if (SNOOZE_OPTIONS[i] == alarm.snoozeMin) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Posticipa di")
                .setSingleChoiceItems(items, checked, (dlg, which) -> {
                    alarm.snoozeMin = SNOOZE_OPTIONS[which];
                    paintSnooze();
                    dlg.dismiss();
                })
                .show();
    }

    private void chooseChallenge() {
        new AlertDialog.Builder(this)
                .setTitle("Per spegnere la sveglia")
                .setSingleChoiceItems(CHALLENGE_NAMES, alarm.challenge, (dlg, which) -> {
                    alarm.challenge = which;
                    paintChallenge();
                    dlg.dismiss();
                })
                .show();
    }

    private void save() {
        alarm.hour = picker.getHour();
        alarm.minute = picker.getMinute();
        alarm.label = label.getText().toString().trim();
        alarm.vibrate = vibrateSw.isChecked();
        alarm.gradual = gradualSw.isChecked();
        alarm.enabled = true;
        AlarmStore.put(this, alarm);
        long when = AlarmScheduler.schedule(this, alarm);
        Toast.makeText(this, "Sveglia impostata " + AlarmScheduler.untilText(when), Toast.LENGTH_LONG).show();
        finish();
    }
}
