package app.safekeeping;

/** JVM checks for PageRules: the bridge answers the app's own page and nothing else. */
public class PageRulesTest {
    static int pass, fail;
    static void ok(boolean c, String what) { if (c) pass++; else { fail++; System.out.println("FAIL: " + what); } }
    public static void main(String[] a) {
        String H = "appassets.androidplatform.net", id = MainActivity.ARTIFACT_ID, slug = MainActivity.ARTIFACT_SLUG;
        ok(PageRules.ours(MainActivity.CLOUD, true, H, id, slug), "the app's own artifact");
        ok(PageRules.ours(MainActivity.CLOUD + "?utm=x#y", true, H, id, slug), "with a query or fragment");
        ok(PageRules.ours("https://claude.ai/artifacts/" + slug, true, H, id, slug), "by its slug");
        ok(!PageRules.ours("https://claude.ai/artifact/SomeoneElsesPage123", true, H, id, slug), "another artifact");
        ok(!PageRules.ours("https://claude.ai/chat/0123", true, H, id, slug), "a chat");
        ok(!PageRules.ours("https://claude.ai/new", true, H, id, slug), "Claude's home");
        ok(!PageRules.ours("http://claude.ai/artifact/" + id, true, H, id, slug), "plain http");
        ok(!PageRules.ours("https://evil.example/artifact/" + id, true, H, id, slug), "another website using the id");
        ok(!PageRules.ours("https://claude.ai.evil.example/artifact/" + id, true, H, id, slug), "a look-alike host");
        ok(!PageRules.ours("https://" + H + "/index.html", true, H, id, slug), "the offline host while connected");
        ok(PageRules.ours("https://" + H + "/index.html", false, H, id, slug), "the offline copy");
        ok(!PageRules.ours(MainActivity.CLOUD, false, H, id, slug), "claude.ai while on the offline copy");
        ok(!PageRules.ours("", true, H, id, slug) && !PageRules.ours(null, false, H, id, slug) && !PageRules.ours("not a url", true, H, id, slug), "nothing or junk");
        System.out.println("PageRulesTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
