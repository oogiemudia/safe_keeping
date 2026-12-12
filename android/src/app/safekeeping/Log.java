package app.safekeeping;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** The Background log: what the app did on its own (update checks, installs, reminders), shown in Settings. */
final class Log {
    private Log() {}
    private static final int MAX = 12000;

    static synchronized void add(Context c, String line) {
        try {
            SharedPreferences p = c.getSharedPreferences("log", Context.MODE_PRIVATE);
            String stamp = new SimpleDateFormat("dd MMM HH:mm", Locale.UK).format(new Date());
            String all = stamp + "  " + line + "\n" + p.getString("log", "");
            if (all.length() > MAX) all = all.substring(0, MAX);
            p.edit().putString("log", all).apply();
        } catch (Exception e) { /* never stop the app for a log line */ }
    }

    static String get(Context c) { return c.getSharedPreferences("log", Context.MODE_PRIVATE).getString("log", ""); }
}
