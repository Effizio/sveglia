package it.davidemiocic.sveglia;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Salva le sveglie e lo stato di timer/cronometro nelle preferenze dell'app. */
public final class AlarmStore {
    private static final String PREFS = "sveglia";
    private static final String KEY_ALARMS = "alarms";
    private static final String KEY_NEXT_ID = "next_id";

    private AlarmStore() {}

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static List<Alarm> load(Context ctx) {
        List<Alarm> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(ctx).getString(KEY_ALARMS, "[]"));
            for (int i = 0; i < arr.length(); i++) list.add(Alarm.fromJson(arr.getJSONObject(i)));
        } catch (JSONException ignored) {
        }
        Collections.sort(list, (a, b) -> (a.hour * 60 + a.minute) - (b.hour * 60 + b.minute));
        return list;
    }

    public static void save(Context ctx, List<Alarm> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Alarm a : list) arr.put(a.toJson());
        } catch (JSONException ignored) {
        }
        prefs(ctx).edit().putString(KEY_ALARMS, arr.toString()).apply();
    }

    public static Alarm get(Context ctx, int id) {
        for (Alarm a : load(ctx)) if (a.id == id) return a;
        return null;
    }

    /** Aggiunge o sostituisce la sveglia; assegna un id se nuova. */
    public static Alarm put(Context ctx, Alarm alarm) {
        List<Alarm> list = load(ctx);
        if (alarm.id <= 0) {
            int next = prefs(ctx).getInt(KEY_NEXT_ID, 1);
            alarm.id = next;
            prefs(ctx).edit().putInt(KEY_NEXT_ID, next + 1).apply();
            list.add(alarm);
        } else {
            boolean found = false;
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).id == alarm.id) {
                    list.set(i, alarm);
                    found = true;
                }
            }
            if (!found) list.add(alarm);
        }
        save(ctx, list);
        return alarm;
    }

    public static void delete(Context ctx, int id) {
        List<Alarm> list = load(ctx);
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).id == id) list.remove(i);
        save(ctx, list);
    }
}
