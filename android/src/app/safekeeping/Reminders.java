package app.safekeeping;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Paperwork reminders that keep coming back until the job is done (the family's app house style).
 * The page sends {"time":"19:00","items":[{"title":"Add your payslip for 30 Dec","from":"2027-01-01","k":"task"}]} whenever anything changes.
 * Every evening at the chosen time one notification lists what's overdue or due, and it keeps coming each day
 * until the job is ticked off in the app (ticking it removes it, or moves a repeating job to its next date).
 * Also brings the update checks back after a restart, and says when the app has been updated.
 */
public class Reminders extends BroadcastReceiver {
    static final String ACTION = "app.safekeeping.REMIND";
    static final String CHANNEL = "jobs";
    static final int EVENING = 1, TEST = 0;

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("reminders", Context.MODE_PRIVATE); }
    /** A random key only this app's own alarm carries: the receiver has to be open to the system (for restarts and
     *  updates), and this stops another app from setting off reminders through it. */
    static synchronized String key(Context c) {
        String k = prefs(c).getString("key", null);
        if (k == null) { k = java.util.UUID.randomUUID().toString(); prefs(c).edit().putString("key", k).apply(); }
        return k;
    }

    static void save(Context c, String json) {
        prefs(c).edit().putString("json", json).apply();
        schedule(c);
    }

    static JSONObject load(Context c) {
        try { return new JSONObject(prefs(c).getString("json", "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    static void schedule(Context c) {
        JSONObject o = load(c);
        int[] hm = hm(o.optString("time", "19:00"));
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, hm[0]);
        cal.set(Calendar.MINUTE, hm[1]);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis() + 30000) cal.add(Calendar.DAY_OF_MONTH, 1);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent i = new Intent(c, Reminders.class).setAction(ACTION).putExtra("slot", EVENING).putExtra("key", key(c));
        PendingIntent pi = PendingIntent.getBroadcast(c, EVENING, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        // inexact but allowed while the phone dozes; needs no special alarm permission
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), pi);
    }

    static int[] hm(String s) {
        int h = 19, m = 0;
        try { String[] p = s.split(":"); h = Integer.parseInt(p[0].trim()); m = Integer.parseInt(p[1].trim()); } catch (Exception e) { /* default */ }
        if (h < 0 || h > 23) h = 19;
        if (m < 0 || m > 59) m = 0;
        return new int[]{h, m};
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        String a = intent.getAction();
        if (ACTION.equals(a) && !key(c).equals(intent.getStringExtra("key"))) { Log.add(c, "Reminders: ignored a request that didn't come from this app"); return; }
        if (ACTION.equals(a)) post(c, intent.getIntExtra("slot", EVENING));
        schedule(c);   // boot, app update, or after each reminder: set the next one
        if (!ACTION.equals(a)) {
            Updates.schedule(c);
            if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) Updates.replaced(c);
            Log.add(c, Intent.ACTION_MY_PACKAGE_REPLACED.equals(a) ? "App updated: reminders and update checks set again" : "Phone restarted: reminders and update checks set again");
        }
    }

    static String today() { return new SimpleDateFormat("yyyy-MM-dd", Locale.UK).format(new Date()); }

    static long days(String a, String b) {
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.UK);
            return Math.round((f.parse(a).getTime() - f.parse(b).getTime()) / 86400000.0);
        } catch (Exception e) { return 0; }
    }

    /** What's on today's reminder, worked out without Android so the JVM test can check it: [title, body], or null. */
    static String[] build(JSONObject o, String t) {
        JSONArray items = o.optJSONArray("items");
        List<String> over = new ArrayList<String>(), now = new ArrayList<String>(), dates = new ArrayList<String>();
        if (items != null) for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            String from = it.optString("from", ""), until = it.optString("until", ""), title = it.optString("title", "");
            if (title.isEmpty() || from.isEmpty() || from.compareTo(t) > 0) continue;
            if (!until.isEmpty() && until.compareTo(t) < 0) continue;
            if ("date".equals(it.optString("k", "task"))) {
                long left = days(until.isEmpty() ? from : until, t);
                dates.add((left <= 0 ? "Today: " : left == 1 ? "Tomorrow: " : "In " + left + " days: ") + title);
            } else {
                long late = days(t, from);
                if (late > 0) over.add(title + " (" + late + (late == 1 ? " day" : " days") + " late)");
                else now.add(title);
            }
        }
        int n = over.size() + now.size();
        if (n == 0 && dates.isEmpty()) return null;
        StringBuilder body = new StringBuilder();
        if (!over.isEmpty()) body.append("Overdue: ").append(join(over)).append("\n");
        if (!now.isEmpty()) body.append("Due today: ").append(join(now)).append("\n");
        for (String d : dates) body.append(d).append("\n");
        String title = n == 0 ? "Safe Keeping: " + dates.get(0)
            : "Safe Keeping: " + n + (n == 1 ? " job" : " jobs") + (over.isEmpty() ? " due today" : " to do");
        return new String[]{title, body.toString().trim()};
    }

    /** Builds and posts the reminder. Returns a short description for the "test" button. */
    static String post(Context c, int slot) {
        String[] tb = build(load(c), today());
        if (tb == null) {
            if (slot != TEST) return "Nothing due";
            notify(c, slot, "Safe Keeping: nothing due today", "Reminders are working. You'll get one each evening while a job is due or overdue, until you tick it off.");
            return "Sent a test reminder";
        }
        notify(c, slot, tb[0], tb[1]);
        Log.add(c, "Reminder sent: " + tb[0]);
        return "Sent";
    }

    private static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size(); i++) { if (i > 0) b.append(", "); b.append(l.get(i)); }
        return b.toString();
    }

    static void channel(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            Class<?> ch = Class.forName("android.app.NotificationChannel");
            Object channel = ch.getConstructor(String.class, CharSequence.class, int.class).newInstance(CHANNEL, "Paperwork reminders", 4 /* high */);
            ch.getMethod("setDescription", String.class).invoke(channel, "Daily reminders for jobs that are due, until they're done");
            NotificationManager.class.getMethod("createNotificationChannel", ch).invoke(nm, channel);
        } catch (Exception e) { /* older phone */ }
    }

    static boolean enabled(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            return (Boolean) NotificationManager.class.getMethod("areNotificationsEnabled").invoke(nm);
        } catch (Exception e) { return true; }
    }

    private static void notify(Context c, int slot, String title, String body) {
        channel(c);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Intent open = new Intent(c, MainActivity.class).putExtra("view", "dates").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap = PendingIntent.getActivity(c, 10 + slot, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(c);
        if (Build.VERSION.SDK_INT >= 26) {
            try { Notification.Builder.class.getMethod("setChannelId", String.class).invoke(b, CHANNEL); } catch (Exception e) { /* ignore */ }
        }
        int icon = c.getResources().getIdentifier("ic_stat", "drawable", c.getPackageName());
        String first = body.contains("\n") ? body.substring(0, body.indexOf('\n')) : body;
        b.setSmallIcon(icon != 0 ? icon : android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(first)
            .setStyle(new Notification.BigTextStyle().bigText(body))
            .setColor(0xFF0E6B75)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setPriority(Notification.PRIORITY_HIGH)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true);
        // on a locked phone set to hide private details, only "Safe Keeping: jobs to do" shows
        if (Build.VERSION.SDK_INT >= 21) {
            Notification.Builder pub = new Notification.Builder(c);
            if (Build.VERSION.SDK_INT >= 26) { try { Notification.Builder.class.getMethod("setChannelId", String.class).invoke(pub, CHANNEL); } catch (Exception e) { /* ignore */ } }
            pub.setSmallIcon(icon != 0 ? icon : android.R.drawable.ic_dialog_info).setContentTitle("Safe Keeping").setContentText("You have paperwork jobs to do").setColor(0xFF0E6B75);
            b.setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(pub.build());
        }
        nm.notify(100 + slot, b.build());
    }
}
