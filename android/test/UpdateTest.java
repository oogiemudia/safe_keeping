package app.safekeeping;

import org.json.JSONObject;

/** JVM checks for the update and reminder rules: java -cp out:android/test/lib/org-json.jar:$ANDROID_JAR app.safekeeping.UpdateTest */
public class UpdateTest {
    static int pass, fail;
    static void ok(boolean c, String what) { if (c) pass++; else { fail++; System.out.println("FAIL: " + what); } }

    public static void main(String[] a) throws Exception {
        String sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        String good = "{\"versionCode\":2,\"versionName\":\"1.0.1\",\"apk\":\"https://github.com/oogiemudia/safe_keeping/releases/download/v1.0.1/safe-keeping-1.0.1.apk\",\"sha256\":\"" + sha.toUpperCase() + "\",\"size\":900000,\"notes\":\"Fixes\"}";
        UpdateRules.Info i = UpdateRules.parse(good);
        ok(i != null, "a good manifest parses");
        ok(i != null && i.code == 2 && i.name.equals("1.0.1") && i.sha256.equals(sha) && i.minSdk == 24, "fields read, sha lower-cased, minSdk default 24");
        ok(UpdateRules.wanted(i, 1, 30), "newer version wanted");
        ok(!UpdateRules.wanted(i, 2, 30), "same version not wanted");
        ok(!UpdateRules.wanted(i, 3, 30), "older version not wanted");
        ok(!UpdateRules.wanted(i, 1, 23), "too-old phone not offered it");
        ok(!UpdateRules.wanted(null, 1, 30), "no manifest, nothing wanted");
        ok(UpdateRules.parse(good.replace("https://github.com", "http://github.com")) == null, "plain http refused");
        ok(UpdateRules.parse(good.replace("https://github.com", "https://evil.example.com")) == null, "other hosts refused");
        ok(UpdateRules.parse(good.replace("https://github.com", "https://github.com.evil.io")) == null, "look-alike host refused");
        ok(UpdateRules.parse(good.replace(sha.toUpperCase(), "abc")) == null, "short checksum refused");
        ok(UpdateRules.parse(good.replace("\"versionCode\":2", "\"versionCode\":0")) == null, "zero version refused");
        ok(UpdateRules.parse(good.replace("900000", "99999999999")) == null, "huge file refused");
        ok(UpdateRules.parse("not json") == null && UpdateRules.parse(null) == null && UpdateRules.parse("{}") == null, "junk refused");
        ok(UpdateRules.safeUrl("https://objects.githubusercontent.com/x") && UpdateRules.safeUrl("https://raw.githubusercontent.com/a/b/main/x.apk"), "GitHub download hosts allowed");
        long H = 3600000L, now = 100 * H;
        ok(UpdateRules.due(0, now, 3 * H), "never checked: due");
        ok(!UpdateRules.due(now - H, now, 3 * H), "checked an hour ago: not due");
        ok(UpdateRules.due(now - 4 * H, now, 3 * H), "checked 4 hours ago: due");
        ok(UpdateRules.due(now + H, now, 3 * H), "clock went back: due");
        ok(UpdateRules.hex(new byte[]{0, 15, (byte) 255}).equals("000fff"), "hex");
        ok(UpdateRules.status(-1, null).contains("tap Install"), "pending user action words");
        ok(UpdateRules.status(0, null).equals("Installed"), "success words");
        ok(UpdateRules.status(5, "x").contains("signing key"), "conflict words");

        // reminders that repeat until done
        JSONObject r = new JSONObject("{\"time\":\"19:00\",\"items\":["
            + "{\"title\":\"Pay into the LISA\",\"from\":\"2026-12-01\",\"k\":\"task\"},"
            + "{\"title\":\"Book a broker\",\"from\":\"2026-12-03\",\"k\":\"task\"},"
            + "{\"title\":\"Check credit file\",\"from\":\"2026-12-20\",\"k\":\"task\"},"
            + "{\"title\":\"Viewing: Oak St\",\"from\":\"2026-12-02\",\"until\":\"2026-12-04\",\"k\":\"date\"},"
            + "{\"title\":\"Old viewing\",\"from\":\"2026-11-01\",\"until\":\"2026-11-02\",\"k\":\"date\"}]}");
        String[] tb = Reminders.build(r, "2026-12-03");
        ok(tb != null && tb[0].equals("Safe Keeping: 2 jobs to do"), "title counts overdue and due jobs: " + (tb == null ? null : tb[0]));
        ok(tb != null && tb[1].contains("Overdue: Pay into the LISA (2 days late)"), "overdue line");
        ok(tb != null && tb[1].contains("Due today: Book a broker"), "due today line");
        ok(tb != null && tb[1].contains("Tomorrow: Viewing: Oak St"), "date coming up");
        ok(tb != null && !tb[1].contains("credit") && !tb[1].contains("Old viewing"), "future and past dates left out");
        ok(Reminders.build(new JSONObject("{\"items\":[]}"), "2026-12-03") == null, "nothing due: no reminder");
        String[] only = Reminders.build(new JSONObject("{\"items\":[{\"title\":\"Exchange day\",\"from\":\"2026-12-03\",\"until\":\"2026-12-03\",\"k\":\"date\"}]}"), "2026-12-03");
        ok(only != null && only[0].equals("Safe Keeping: Today: Exchange day"), "date-only title");
        int[] hm = Reminders.hm("7:30"); ok(hm[0] == 7 && hm[1] == 30, "time parsed");
        hm = Reminders.hm("99:99"); ok(hm[0] == 19 && hm[1] == 0, "bad time falls back to 19:00");

        System.out.println("UpdateTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
