package app.safekeeping;

import java.net.URI;
import java.util.regex.Pattern;

/** Which page the bridge answers, kept apart from Android so a computer can test it (android/test/PageRulesTest.java). */
final class PageRules {
    static final Pattern CLAUDE = Pattern.compile("(?i)(^|\\.)(claude\\.ai|claude\\.com|anthropic\\.com|claudeusercontent\\.com|claudemcpcontent\\.com)$");

    /**
     * True for the app's own page only: on claude.ai, an https address whose path holds this artifact's id or slug; in
     * the offline copy, the app's own asset host.
     */
    static boolean ours(String url, boolean cloud, String localHost, String id, String slug) {
        if (url == null || url.isEmpty()) return false;
        try {
            URI u = new URI(url);
            String h = u.getHost() == null ? "" : u.getHost(), p = u.getPath() == null ? "" : u.getPath();
            if (!cloud) return "https".equals(u.getScheme()) && localHost.equalsIgnoreCase(h);
            return "https".equals(u.getScheme()) && CLAUDE.matcher(h).find() && (p.contains(id) || p.contains(slug));
        } catch (Exception e) { return false; }
    }
}
