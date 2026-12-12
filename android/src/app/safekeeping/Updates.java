package app.safekeeping;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * The app keeps itself up to date.
 *  - Most changes are to the app page on claude.ai: those reach the phone the next time the app opens, no install.
 *  - Changes to the app itself: twice a day (and when the app opens, at most every 3 hours) it reads updates/latest.json
 *    from the public GitHub repo. When there's a newer version it downloads the APK, checks its SHA-256 and that it's
 *    signed with the same key, then installs it with Android's PackageInstaller.
 *  - Android asks the owner to tap Install the first time. From then on this app is the one that installed itself, so on
 *    Android 12+ it asks for no tap (setRequireUserAction NOT_REQUIRED). Some phones (Xiaomi) may still ask.
 *  - It never installs while you're using the app (installing closes it): the page shows "Install now" instead,
 *    and the background check installs once the app is closed.
 */
public class Updates extends BroadcastReceiver {
    static final String MANIFEST = "https://raw.githubusercontent.com/oogiemudia/safe_keeping/main/updates/latest.json";
    static final String CHECK = "app.safekeeping.UPDATE_CHECK";
    static final String STATUS = "app.safekeeping.UPDATE_STATUS";
    static final String CHANNEL = "updates";
    static final int NOTE_READY = 300, NOTE_DONE = 301, NOTE_ALLOW = 302;
    private static volatile boolean busy;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("update", Context.MODE_PRIVATE); }

    static int myCode(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode; } catch (Exception e) { return 0; }
    }
    static String myName(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception e) { return ""; }
    }

    // ------------------------------------------------------------------ schedule
    static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = PendingIntent.getBroadcast(c, 1, new Intent(c, Updates.class).setAction(CHECK),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.setInexactRepeating(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 30 * 60 * 1000L, UpdateRules.CHECK_EVERY, pi);
    }

    @Override
    public void onReceive(final Context c, Intent intent) {
        String a = intent.getAction();
        if (CHECK.equals(a)) {
            final PendingResult done = goAsync();
            new Thread(new Runnable() {
                @Override public void run() {
                    try { check(c, false); } finally { done.finish(); }
                }
            }).start();
        } else if (STATUS.equals(a)) {
            installed(c, intent);
        }
    }

    // ------------------------------------------------------------------ checking and downloading
    /** Reads the manifest, downloads and checks a newer APK. Runs off the main thread. Returns what happened, in words. */
    static String check(Context c, boolean byHand) {
        if (busy) return "Already checking";
        busy = true;
        try {
            SharedPreferences p = prefs(c);
            String body = get(MANIFEST + "?t=" + (System.currentTimeMillis() / 60000));
            p.edit().putLong("checked", System.currentTimeMillis()).apply();
            UpdateRules.Info i = UpdateRules.parse(body);
            if (i == null) return state(c, body == null ? "Couldn't reach GitHub to check for updates" : "The update file on GitHub couldn't be read", byHand);
            p.edit().putInt("latestCode", i.code).putString("latestName", i.name).putString("notes", i.notes).apply();
            if (!UpdateRules.wanted(i, myCode(c), Build.VERSION.SDK_INT)) {
                clean(c, -1);
                return state(c, "Up to date (version " + myName(c) + ")", byHand);
            }
            File f = ready(c, i);
            if (f == null) return p.getString("status", "Download failed");
            if (MainActivity.visible) {
                MainActivity m = MainActivity.live;
                if (m != null) m.updateReady();
                return state(c, "Version " + i.name + " is ready. Tap Install now.", byHand);
            }
            // closed: install now (no tap needed on Android 12+ once this app has installed itself), else a notification
            return install(c, false);
        } finally {
            busy = false;
        }
    }

    /** The APK for this version, downloaded and checked; null if it couldn't be. */
    static File ready(Context c, UpdateRules.Info i) {
        SharedPreferences p = prefs(c);
        File dir = new File(c.getCacheDir(), "updates");
        if (!dir.isDirectory()) dir.mkdirs();
        File f = new File(dir, "safe-keeping-" + i.code + ".apk");
        if (f.exists() && p.getInt("fileCode", 0) == i.code && i.sha256.equals(p.getString("fileSha", ""))) return f;
        clean(c, i.code);
        File tmp = new File(dir, f.getName() + ".part");
        try {
            state(c, "Downloading version " + i.name + "…", false);
            HttpURLConnection h = open(i.apk);
            if (h.getResponseCode() != 200) { h.disconnect(); state(c, "Download failed (" + h.getResponseCode() + ")", false); return null; }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            InputStream in = h.getInputStream();
            OutputStream out = new FileOutputStream(tmp);
            byte[] buf = new byte[65536];
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > UpdateRules.MAX_SIZE) throw new Exception("too big");
                md.update(buf, 0, n);
                out.write(buf, 0, n);
            }
            out.close();
            in.close();
            h.disconnect();
            String sha = UpdateRules.hex(md.digest());
            if (!sha.equals(i.sha256)) { tmp.delete(); state(c, "The download didn't match its checksum, so it was thrown away", false); return null; }
            if (!sameKey(c, tmp)) { tmp.delete(); state(c, "The download isn't signed with this app's key, so it was thrown away", false); return null; }
            if (!tmp.renameTo(f)) { state(c, "Couldn't save the download", false); return null; }
            p.edit().putInt("fileCode", i.code).putString("fileSha", sha).putString("fileName", i.name).apply();
            Log.add(c, "Update: version " + i.name + " downloaded and checked (" + (total / 1024) + " KB)");
            return f;
        } catch (Exception e) {
            tmp.delete();
            state(c, "Download failed: " + e.getMessage(), false);
            return null;
        }
    }

    /** True when the downloaded APK carries the same signing certificate as this app (Android refuses anything else anyway). */
    static boolean sameKey(Context c, File apk) {
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo theirs = pm.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNATURES);
            PackageInfo mine = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNATURES);
            if (theirs == null) return false;
            if (!c.getPackageName().equals(theirs.packageName)) return false;
            if (theirs.signatures == null || theirs.signatures.length == 0) { Log.add(c, "Update: couldn't read the download's signature; the installer will check it"); return true; }
            for (Signature s : theirs.signatures) for (Signature m : mine.signatures) if (Arrays.equals(s.toByteArray(), m.toByteArray())) return true;
            return false;
        } catch (Exception e) { return false; }
    }

    private static void clean(Context c, int keep) {
        File dir = new File(c.getCacheDir(), "updates");
        File[] all = dir.listFiles();
        if (all == null) return;
        for (File f : all) if (keep < 0 || !f.getName().equals("safe-keeping-" + keep + ".apk")) f.delete();
        if (keep < 0) prefs(c).edit().remove("fileCode").remove("fileSha").remove("fileName").apply();
    }

    // ------------------------------------------------------------------ installing
    /** Hands the checked APK to Android's installer. byHand: the owner tapped Install now (the app may close). */
    static String install(Context c, boolean byHand) {
        SharedPreferences p = prefs(c);
        int code = p.getInt("fileCode", 0);
        String name = p.getString("fileName", "");
        File f = new File(new File(c.getCacheDir(), "updates"), "safe-keeping-" + code + ".apk");
        if (code <= myCode(c) || !f.exists()) return state(c, "No update waiting", byHand);
        PackageInstaller.Session s = null;
        try {
            PackageInstaller pi = c.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(c.getPackageName());
            params.setSize(f.length());
            if (Build.VERSION.SDK_INT >= 31) {
                // USER_ACTION_NOT_REQUIRED (2): no tap, when this app installed the current version itself
                try { PackageInstaller.SessionParams.class.getMethod("setRequireUserAction", int.class).invoke(params, 2); } catch (Exception e) { /* older Android */ }
            }
            int id = pi.createSession(params);
            s = pi.openSession(id);
            OutputStream out = s.openWrite("safe-keeping.apk", 0, f.length());
            InputStream in = new FileInputStream(f);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            s.fsync(out);
            out.close();
            Intent back = new Intent(c, Updates.class).setAction(STATUS).putExtra("name", name);
            // the installer adds its answer to this intent, so it must be mutable (FLAG_MUTABLE = 0x02000000, Android 12+)
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? 0x02000000 : 0);
            s.commit(PendingIntent.getBroadcast(c, 2, back, flags).getIntentSender());
            s.close();
            Log.add(c, "Update: installing version " + name + (byHand ? " (Install now)" : " (in the background)"));
            return state(c, "Installing version " + name + "…", byHand);
        } catch (Exception e) {
            if (s != null) try { s.abandon(); } catch (Exception x) { /* ignore */ }
            return state(c, "Couldn't start the install: " + e.getMessage(), byHand);
        }
    }

    /** The installer's answer. */
    static void installed(Context c, Intent intent) {
        int st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        String name = intent.getStringExtra("name");
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null && MainActivity.visible) {
                try { c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); state(c, "Tap Install to update to version " + name, false); return; } catch (Exception e) { /* fall back to the notification */ }
            }
            state(c, "Version " + name + " is ready: tap the notification to install it", false);
            notifyReady(c, name);
            return;
        }
        state(c, UpdateRules.status(st, msg), false);
        if (st != PackageInstaller.STATUS_SUCCESS && !allowed(c)) notifyAllow(c);
    }

    /** The app has just been updated (MY_PACKAGE_REPLACED). */
    static void replaced(Context c) {
        String name = myName(c);
        SharedPreferences p = prefs(c);
        String notes = p.getInt("latestCode", 0) == myCode(c) ? p.getString("notes", "") : "";
        clean(c, -1);
        state(c, "Updated to version " + name, false);
        cancel(c, NOTE_READY);
        notify(c, NOTE_DONE, "Safe Keeping updated to " + name, notes.isEmpty() ? "Open the app to see what's new." : notes, "settings");
    }

    // ------------------------------------------------------------------ "install unknown apps" for this app (Android 8+)
    static boolean allowed(Context c) {
        if (Build.VERSION.SDK_INT < 26) return true;
        try { return (Boolean) PackageManager.class.getMethod("canRequestPackageInstalls").invoke(c.getPackageManager()); } catch (Exception e) { return true; }
    }
    static Intent allowIntent(Context c) {
        return new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES", Uri.parse("package:" + c.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    // ------------------------------------------------------------------ state for the page
    static String state(Context c, String status, boolean byHand) {
        prefs(c).edit().putString("status", status).putLong("statusAt", System.currentTimeMillis()).apply();
        Log.add(c, "Update: " + status);
        MainActivity m = MainActivity.live;
        if (m != null) m.pushUpdateState();
        return status;
    }

    static JSONObject stateJson(Context c) {
        JSONObject o = new JSONObject();
        try {
            SharedPreferences p = prefs(c);
            o.put("version", myName(c));
            o.put("code", myCode(c));
            o.put("latest", p.getString("latestName", ""));
            o.put("latestCode", p.getInt("latestCode", 0));
            o.put("notes", p.getString("notes", ""));
            o.put("checked", p.getLong("checked", 0));
            o.put("status", p.getString("status", ""));
            o.put("statusAt", p.getLong("statusAt", 0));
            int fc = p.getInt("fileCode", 0);
            o.put("ready", fc > myCode(c) && new File(new File(c.getCacheDir(), "updates"), "safe-keeping-" + fc + ".apk").exists());
            o.put("readyName", p.getString("fileName", ""));
            o.put("allowed", allowed(c));
            o.put("quiet", Build.VERSION.SDK_INT >= 31);
        } catch (Exception e) { /* partial */ }
        return o;
    }

    // ------------------------------------------------------------------ network
    static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        h.setInstanceFollowRedirects(true);
        h.setRequestProperty("User-Agent", "SafeKeeping-Android");
        h.setRequestProperty("Cache-Control", "no-cache");
        return h;
    }

    static String get(String url) {
        try {
            HttpURLConnection h = open(url);
            if (h.getResponseCode() != 200) { h.disconnect(); return null; }
            InputStream in = h.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0 && out.size() < 65536) out.write(buf, 0, n);
            in.close();
            h.disconnect();
            return out.toString("UTF-8");
        } catch (Exception e) { return null; }
    }

    // ------------------------------------------------------------------ notifications
    static void channel(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            Class<?> ch = Class.forName("android.app.NotificationChannel");
            Object channel = ch.getConstructor(String.class, CharSequence.class, int.class).newInstance(CHANNEL, "App updates", 3 /* default */);
            ch.getMethod("setDescription", String.class).invoke(channel, "When a new version of Safe Keeping is ready or installed");
            NotificationManager.class.getMethod("createNotificationChannel", ch).invoke(nm, channel);
        } catch (Exception e) { /* older phone */ }
    }

    private static void notifyReady(Context c, String name) {
        notify(c, NOTE_READY, "Safe Keeping " + name + " is ready", "Tap to install the update. It takes a few seconds.", "update");
    }
    private static void notifyAllow(Context c) {
        notify(c, NOTE_ALLOW, "Let Safe Keeping update itself", "Tap, then turn on \"Allow from this source\". Updates then install with one tap, or none.", "allow");
    }

    static void cancel(Context c, int id) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(id);
    }

    static void notify(Context c, int id, String title, String text, String view) {
        channel(c);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Intent open = new Intent(c, MainActivity.class).putExtra("view", view).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap = PendingIntent.getActivity(c, 20 + id, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(c);
        if (Build.VERSION.SDK_INT >= 26) {
            try { Notification.Builder.class.getMethod("setChannelId", String.class).invoke(b, CHANNEL); } catch (Exception e) { /* ignore */ }
        }
        int icon = c.getResources().getIdentifier("ic_stat", "drawable", c.getPackageName());
        b.setSmallIcon(icon != 0 ? icon : android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(new Notification.BigTextStyle().bigText(text))
            .setColor(0xFF0E6B75)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true);
        nm.notify(id, b.build());
    }
}
