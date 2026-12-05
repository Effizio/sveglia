package it.davidemiocic.sveglia;

import android.app.Activity;
import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** Scheda con l'elenco delle sveglie. */
public class AlarmsTab {
    private final Activity act;
    private final FrameLayout root;
    private final LinearLayout list;
    private final TextView nextText;

    public AlarmsTab(Activity act) {
        this.act = act;
        root = new FrameLayout(act);

        LinearLayout col = Ui.column(act);
        int pad = Ui.dp(act, 16);
        col.setPadding(pad, pad, pad, Ui.dp(act, 96));

        col.addView(Ui.text(act, "Sveglie", 30, Ui.TEXT, true));
        nextText = Ui.text(act, "", 15, Ui.TEXT_DIM, false);
        col.addView(nextText);
        col.addView(Ui.spacer(act, 12));

        list = Ui.column(act);
        col.addView(list);

        ScrollView sv = new ScrollView(act);
        sv.addView(col);
        root.addView(sv);

        Button add = Ui.button(act, "＋  Nuova sveglia", Ui.ACCENT, Ui.BG);
        add.setOnClickListener(v -> act.startActivity(new Intent(act, AlarmEditActivity.class)));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Ui.dp(act, 16);
        root.addView(add, lp);
    }

    public View view() {
        return root;
    }

    public void refresh() {
        list.removeAllViews();
        List<Alarm> alarms = AlarmStore.load(act);
        long now = System.currentTimeMillis();
        long next = Long.MAX_VALUE;
        for (Alarm a : alarms) {
            if (a.enabled) {
                long scheduled = AlarmScheduler.deadline(act, a.id);
                if (scheduled > now) next = Math.min(next, scheduled);
            }
            list.addView(card(a), Ui.matchWrap(act, 0));
            list.addView(Ui.spacer(act, 10));
        }
        if (alarms.isEmpty()) {
            TextView empty = Ui.text(act, "Nessuna sveglia.\nTocca \"Nuova sveglia\" per crearne una.",
                    16, Ui.TEXT_DIM, false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Ui.dp(act, 60), 0, 0);
            list.addView(empty, Ui.matchWrap(act, 0));
        }
        nextText.setText(next == Long.MAX_VALUE ? "Nessuna sveglia attiva"
                : "Prossima sveglia " + AlarmScheduler.untilText(next));
    }

    private View card(Alarm a) {
        LinearLayout card = Ui.row(act);
        card.setBackground(Ui.rounded(act, a.enabled ? Ui.CARD : Ui.CARD_OFF, 18));
        int p = Ui.dp(act, 16);
        card.setPadding(p, p, p, p);

        LinearLayout info = Ui.column(act);
        TextView time = Ui.text(act, a.timeText(), 40, a.enabled ? Ui.TEXT : Ui.TEXT_DIM, true);
        info.addView(time);
        StringBuilder sub = new StringBuilder(a.daysText());
        if (!a.label.isEmpty()) sub.append("  ·  ").append(a.label);
        if (a.challenge == Alarm.CHALLENGE_MATH) sub.append("  ·  🧮");
        if (a.challenge == Alarm.CHALLENGE_SHAKE) sub.append("  ·  📳");
        info.addView(Ui.text(act, sub.toString(), 14, Ui.TEXT_DIM, false));
        card.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(act);
        sw.setChecked(a.enabled);
        sw.setOnCheckedChangeListener((btn, checked) -> {
            Alarm latest = AlarmStore.get(act, a.id);
            if (latest == null) {
                refresh();
                return;
            }
            latest.enabled = checked;
            AlarmStore.put(act, latest);
            long when = AlarmScheduler.schedule(act, latest);
            if (when > 0) {
                Toast.makeText(act, "Sveglia impostata " + AlarmScheduler.untilText(when),
                        Toast.LENGTH_SHORT).show();
            }
            refresh();
        });
        card.addView(sw);

        card.setOnClickListener(v -> {
            Intent i = new Intent(act, AlarmEditActivity.class);
            i.putExtra(AlarmScheduler.EXTRA_ID, a.id);
            act.startActivity(i);
        });
        return card;
    }
}
