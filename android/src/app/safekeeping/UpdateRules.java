package app.safekeeping;

import org.json.JSONObject;

import java.util.Locale;

/**
 * What an update manifest means, with no Android in it so it runs in the JVM tests (android/test/UpdateTest.java).
 * The manifest is updates/latest.json in the public GitHub repo:
 *   {"versionCode":2, "versionName":"1.0.1", "apk":"https://raw.githubusercontent.com/oogiemudia/safe_keeping/main/updates/safe-keeping-1.0.1.apk",
 *    "sha256":"<64 hex>", "size":123456, "minSdk":24, "notes":"What changed"}
 */
final class UpdateRules {
    private UpdateRules() {}

    static final long CHECK_EVERY = 12L * 3600 * 1000;      // background checks: twice a day
    static final long OPEN_CHECK_EVERY = 3L * 3600 * 1000;  // when the app opens: at most every 3 hours
    static final long MAX_SIZE = 40L * 1024 * 1024;

    static final class Info {
        int code, minSdk;
        String name = "", apk = "", sha256 = "", notes = "";
        long size;
    }

    /** Reads a manifest; null if anything needed is missing or doesn't look right. */
    static Info parse(String json) {
        if (json == null) return null;
        try {
            JSONObject o = new JSONObject(json.trim());
            Info i = new Info();
            i.code = o.getInt("versionCode");
            i.name = o.optString("versionName", String.valueOf(i.code));
            i.apk = o.getString("apk");
            i.sha256 = o.getString("sha256").trim().toLowerCase(Locale.ROOT);
            i.size = o.optLong("size", 0);
            i.minSdk = o.optInt("minSdk", 24);
            i.notes = o.optString("notes", "");
            if (i.code <= 0 || !safeUrl(i.apk) || !i.sha256.matches("[0-9a-f]{64}")) return null;
            if (i.size < 0 || i.size > MAX_SIZE) return null;
            return i;
        } catch (Exception e) {
            return null;
        }
    }

    /** Only https downloads from GitHub's own addresses. */
    static boolean safeUrl(String u) {
        if (u == null) return false;
        String s = u.trim().toLowerCase(Locale.ROOT);
        if (!s.startsWith("https://")) return false;
        String rest = s.substring(8);
        int slash = rest.indexOf('/');
        String host = slash < 0 ? rest : rest.substring(0, slash);
        return host.equals("github.com") || host.equals("raw.githubusercontent.com")
            || host.equals("objects.githubusercontent.com") || host.endsWith(".githubusercontent.com");
    }

    /** Worth installing on this phone: newer than what's running, and the phone is new enough. */
    static boolean wanted(Info i, int myCode, int sdk) {
        return i != null && i.code > myCode && sdk >= i.minSdk;
    }

    static boolean due(long last, long now, long every) {
        return last <= 0 || now < last || now - last >= every;
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) s.append(String.format(Locale.ROOT, "%02x", x & 0xff));
        return s.toString();
    }

    /** The PackageInstaller status codes, in words for the Background log and the page. */
    static String status(int code, String message) {
        String m = message == null || message.isEmpty() ? "" : " (" + message + ")";
        switch (code) {
            case -1: return "Waiting for you to tap Install";
            case 0: return "Installed";
            case 2: return "Blocked by the phone" + m;
            case 3: return "Cancelled";
            case 4: return "Install failed: the file was damaged or the phone refused it" + m;
            case 5: return "Install failed: it clashes with the installed app (different signing key?)" + m;
            case 6: return "Install failed: the phone is too old for this version" + m;
            case 7: return "Install failed: not enough storage" + m;
            default: return "Install failed" + m;
        }
    }
}
