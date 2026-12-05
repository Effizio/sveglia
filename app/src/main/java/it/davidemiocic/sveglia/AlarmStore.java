package it.davidemiocic.sveglia;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.UserManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Salva le sveglie e lo stato di timer/cronometro nelle preferenze dell'app. */
public final class AlarmStore {
    private static final String PREFS = "sveglia";
    private static final String KEY_ALARMS = "alarms";
    private static final String KEY_NEXT_ID = "next_id";

    private AlarmStore() {}

    static boolean isUnlocked(Context ctx) {
        UserManager users = ctx.getSystemService(UserManager.class);
        return users != null && users.isUserUnlocked();
    }

    public static synchronized SharedPreferences prefs(Context ctx) {
        Context app = ctx.getApplicationContext();
        Context device = app.createDeviceProtectedStorageContext();
        SharedPreferences prefs = device.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!prefs.getBoolean("storage_migrated", false) && isUnlocked(app)) {
            // The destination may already have state written before the first unlock.
            SharedPreferences.Editor migration = prefs.edit();
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getAll().forEach((key, value) -> {
                if (prefs.contains(key)) return;
                if (value instanceof String) migration.putString(key, (String) value);
                else if (value instanceof Long) migration.putLong(key, (Long) value);
                else if (value instanceof Integer) migration.putInt(key, (Integer) value);
                else if (value instanceof Boolean) migration.putBoolean(key, (Boolean) value);
            });
            persist(migration.putBoolean("storage_migrated", true));
        }
        return prefs;
    }

    static void persist(SharedPreferences.Editor editor) {
        // La scadenza deve sopravvivere alla terminazione del processo dopo la consegna.
        if (!editor.commit()) android.util.Log.e("Sveglia", "Salvataggio delle sveglie non riuscito");
    }

    public static List<Alarm> load(Context ctx) {
        List<Alarm> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(ctx).getString(KEY_ALARMS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject value = arr.optJSONObject(i);
                if (value != null) {
                    Alarm alarm = Alarm.fromJson(value);
                    if (alarm.id > 0) list.add(alarm);
                }
            }
        } catch (JSONException ignored) {
        }
        Collections.sort(list, (a, b) -> (a.hour * 60 + a.minute) - (b.hour * 60 + b.minute));
        return list;
    }

    private static void save(Context ctx, List<Alarm> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Alarm a : list) arr.put(a.toJson());
        } catch (JSONException ignored) {
        }
        persist(prefs(ctx).edit().putString(KEY_ALARMS, arr.toString()));
    }

    public static Alarm get(Context ctx, int id) {
        for (Alarm a : load(ctx)) if (a.id == id) return a;
        return null;
    }

    /** Aggiunge o sostituisce la sveglia; assegna un id se nuova. */
    public static synchronized Alarm put(Context ctx, Alarm alarm) {
        List<Alarm> list = load(ctx);
        if (alarm.id <= 0) {
            int next = prefs(ctx).getInt(KEY_NEXT_ID, 1);
            if (next == AlarmScheduler.TIMER_ID) next++;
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

    public static synchronized void delete(Context ctx, int id) {
        List<Alarm> list = load(ctx);
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).id == id) list.remove(i);
        save(ctx, list);
    }
}
