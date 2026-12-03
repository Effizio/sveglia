package it.davidemiocic.sveglia;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Calendar;

/** Una sveglia. I giorni sono un bit per giorno: bit 0 = lunedì ... bit 6 = domenica. 0 = una sola volta. */
public class Alarm {
    public static final int CHALLENGE_NONE = 0;
    public static final int CHALLENGE_MATH = 1;
    public static final int CHALLENGE_SHAKE = 2;

    public static final String[] DAY_SHORT = {"Lun", "Mar", "Mer", "Gio", "Ven", "Sab", "Dom"};

    public int id;
    public int hour = 7;
    public int minute = 0;
    public int days = 0;
    public String label = "";
    public boolean enabled = true;
    public String ringtone = null;
    public boolean vibrate = true;
    public boolean gradual = true;
    public int snoozeMin = 5;
    public int challenge = CHALLENGE_NONE;

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("hour", hour);
        o.put("minute", minute);
        o.put("days", days);
        o.put("label", label == null ? "" : label);
        o.put("enabled", enabled);
        o.put("ringtone", ringtone == null ? "" : ringtone);
        o.put("vibrate", vibrate);
        o.put("gradual", gradual);
        o.put("snoozeMin", snoozeMin);
        o.put("challenge", challenge);
        return o;
    }

    public static Alarm fromJson(JSONObject o) {
        Alarm a = new Alarm();
        a.id = o.optInt("id");
        a.hour = o.optInt("hour", 7);
        a.minute = o.optInt("minute", 0);
        a.days = o.optInt("days", 0);
        a.label = o.optString("label", "");
        a.enabled = o.optBoolean("enabled", true);
        String r = o.optString("ringtone", "");
        a.ringtone = r.isEmpty() ? null : r;
        a.vibrate = o.optBoolean("vibrate", true);
        a.gradual = o.optBoolean("gradual", true);
        a.snoozeMin = o.optInt("snoozeMin", 5);
        a.challenge = o.optInt("challenge", CHALLENGE_NONE);
        return a;
    }

    /** Lunedì = 0 ... domenica = 6 */
    public static int dayIndex(Calendar c) {
        return (c.get(Calendar.DAY_OF_WEEK) + 5) % 7;
    }

    /** Prossimo momento (ms) in cui la sveglia deve suonare, dopo "now". */
    public long nextTrigger(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, hour);
        c.set(Calendar.MINUTE, minute);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        for (int i = 0; i < 8; i++) {
            if (c.getTimeInMillis() > now && (days == 0 || (days & (1 << dayIndex(c))) != 0)) {
                return c.getTimeInMillis();
            }
            c.add(Calendar.DAY_OF_MONTH, 1);
            c.set(Calendar.HOUR_OF_DAY, hour);
            c.set(Calendar.MINUTE, minute);
        }
        return c.getTimeInMillis();
    }

    public String timeText() {
        return String.format(java.util.Locale.ITALY, "%02d:%02d", hour, minute);
    }

    public String daysText() {
        if (days == 0) return "Una volta";
        if (days == 0x7F) return "Tutti i giorni";
        if (days == 0x1F) return "Lun – Ven";
        if (days == 0x60) return "Weekend";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            if ((days & (1 << i)) != 0) {
                if (sb.length() > 0) sb.append(" ");
                sb.append(DAY_SHORT[i]);
            }
        }
        return sb.toString();
    }
}
