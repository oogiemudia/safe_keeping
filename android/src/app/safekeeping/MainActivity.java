package app.safekeeping;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Safe Keeping, in the family's app house style (the car-care app, Forever Home). Two ways to run, same screens:
 *  - Connected: the live Safe Keeping page on claude.ai, signed in to your Claude account, so Claude can read new
 *    documents on your plan (no API key) and page updates arrive the next time the app opens.
 *  - Offline: a copy of the same page kept on the phone; everything works except Claude reading documents.
 * Either way the documents never leave the phone except when you share them, back them up, or have Claude read one:
 * they're kept encrypted by Vault, and the page reaches them through window.SafeApp, which answers only Safe Keeping's
 * own page, and only while the app is unlocked. The app locks with the phone's own screen lock (fingerprint, face or
 * PIN), blocks screenshots, and shows blank in recent apps.
 */
public class MainActivity extends Activity {
    static final String HOST = "appassets.androidplatform.net";
    static final String LOCAL = "https://" + HOST + "/index.html";
    static final String CLOUD = "https://claude.ai/artifact/8DbHPHG3zSKvLzf4R9FEvT";
    /** The page's id in its claude.ai address, and its slug: the bridge only answers a page whose address has one. */
    static final String ARTIFACT_ID = CLOUD.substring(CLOUD.lastIndexOf('/') + 1), ARTIFACT_SLUG = "3a7205ef-eb2a-4a07-b0bc-d6888ccc7160";
    static final Pattern CLAUDE_HOSTS = Pattern.compile("(?i)(^|\\.)(claude\\.ai|claude\\.com|anthropic\\.com|claudeusercontent\\.com|claudemcpcontent\\.com)$");
    static final int REQ_NOTIFY = 8, REQ_UNLOCK = 51, REQ_PICK = 52, REQ_CAMERA = 53, REQ_BACKUP = 54, REQ_RESTORE = 55;
    static final long SHARE_KEEP = 60L * 60 * 1000;   // shared plain copies are cleared after an hour

    static volatile boolean visible;
    static volatile MainActivity live;

    private WebView web;
    private Button offlineBtn;
    private LinearLayout cover;
    private SharedPreferences prefs;
    private final ConcurrentLinkedQueue<String> events = new ConcurrentLinkedQueue<String>();
    private final List<JSONObject> held = new ArrayList<JSONObject>();      // documents that arrived while locked
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    // a document's bytes held for the page to read its text, by handle; at most two, dropped on lock
    private final java.util.LinkedHashMap<String, byte[]> heldData = new java.util.LinkedHashMap<String, byte[]>();
    private int heldN;
    static final int MAX_DATA = 48 << 20;
    // a file arriving from the PC drop box, decrypted by the page and handed over in pieces; one at a time, dropped on lock
    private String inH;
    private java.io.ByteArrayOutputStream inBuf;
    private volatile long lastPoll;
    private volatile boolean cloudPage;
    private long bounceStart, navAt;
    private int bounces;
    private boolean wasAlive;
    private String btnAction = "offline";
    private volatile String currentUrl = "";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean renderGone;

    // the lock
    private volatile boolean locked = true;
    private boolean asking, declined, away;
    private long leftAt;
    private volatile String backupPassword;
    private volatile Uri restoreUri;

    boolean ours() { return PageRules.ours(currentUrl, cloudPage, HOST, ARTIFACT_ID, ARTIFACT_SLUG); }
    private volatile long refusedAt;
    boolean refuse(String what) {
        long now = System.currentTimeMillis();
        if (now - refusedAt > 60000) { refusedAt = now; Log.add(this, "Bridge: refused " + what + " for " + pathOf(currentUrl)); }
        return true;
    }
    /** Vault calls need the page to be ours and the app unlocked. */
    boolean open(String what) { if (!ours()) return !refuse(what); return !locked; }

    private boolean alive() { return System.currentTimeMillis() - lastPoll < 2500; }

    static String pathOf(String url) { try { Uri u = Uri.parse(url); return u.getPath() == null ? "/" : u.getPath(); } catch (Exception e) { return "/"; } }
    static boolean isClaude(String url) { try { String h = Uri.parse(url).getHost(); return h != null && CLAUDE_HOSTS.matcher(h).find(); } catch (Exception e) { return false; } }
    static boolean isArtifactPath(String p) { return p.startsWith("/artifact") || p.contains("/artifact/"); }
    static boolean isAuthPath(String p) { return p.matches("^/(login|logout|magic-link|verify|signup|sign-up|onboarding|auth|oauth|sso|invite|accept|select|create|legal|age|phone).*"); }
    static boolean isChatPath(String p) { return p.equals("/") || p.equals("") || p.matches("^/(new|chat|chats|project|projects|recents|code|home|cowork|starred).*"); }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        live = this;
        // no screenshots, screen recording or picture in recent apps
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        prefs = getSharedPreferences("app", Context.MODE_PRIVATE);
        Reminders.channel(this);
        Reminders.schedule(this);
        Updates.channel(this);
        Updates.schedule(this);
        Vault.clean(new File(getCacheDir(), "out"), SHARE_KEEP);
        Vault.clean(Vault.tmpDir(this), 0);

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        s.setSupportMultipleWindows(false);
        s.setUserAgentString(s.getUserAgentString().replace("; wv)", ")").replaceAll("Version/\\d+\\.\\d+ ", ""));
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new WebChromeClient());
        web.addJavascriptInterface(new Bridge(), "SafeApp");

        FrameLayout root = new FrameLayout(this);
        root.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        float dp = getResources().getDisplayMetrics().density;
        offlineBtn = pill("Use the offline version", dp);
        offlineBtn.setVisibility(View.GONE);
        offlineBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if ("home".equals(btnAction)) { bounces = 0; openCloud(); }
                else { prefs.edit().putString("mode", "local").apply(); openLocal(); }
            }
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.topMargin = (int) (64 * dp);
        root.addView(offlineBtn, lp);
        cover = makeCover(dp);
        root.addView(cover, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);

        locked = true;
        handleIntent(getIntent());
        if (state != null) web.restoreState(state);
        if (web.getUrl() == null) start();
        else { currentUrl = web.getUrl(); cloudPage = isClaude(currentUrl); }
        ui.postDelayed(watcher, 1000);
    }

    private Button pill(String text, float dp) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0E6B75"));
        bg.setCornerRadius(40f);
        b.setBackground(bg);
        b.setTextSize(15);
        b.setPadding((int) (22 * dp), (int) (8 * dp), (int) (22 * dp), (int) (8 * dp));
        return b;
    }

    /** What shows while locked: nothing of the documents, just the way back in. */
    private LinearLayout makeCover(float dp) {
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        l.setBackgroundColor(night ? Color.parseColor("#080C17") : Color.parseColor("#E9EDF4"));
        l.setClickable(true);
        TextView t = new TextView(this);
        t.setText("Safe Keeping is locked");
        t.setTextSize(20);
        t.setTextColor(night ? Color.parseColor("#E9EDF7") : Color.parseColor("#111A2E"));
        t.setGravity(Gravity.CENTER);
        l.addView(t);
        TextView s = new TextView(this);
        s.setText("Unlock with your fingerprint, face or PIN");
        s.setTextSize(14);
        s.setTextColor(night ? Color.parseColor("#9AA5BF") : Color.parseColor("#5A6580"));
        s.setGravity(Gravity.CENTER);
        s.setPadding(0, (int) (8 * dp), 0, (int) (20 * dp));
        l.addView(s);
        Button b = pill("Unlock", dp);
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { declined = false; askUnlock(); } });
        l.addView(b);
        return l;
    }

    // ------------------------------------------------------------------ the lock
    private boolean secure() {
        try { return ((KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE)).isKeyguardSecure(); } catch (Exception e) { return false; }
    }
    @SuppressWarnings("deprecation")
    private void askUnlock() {
        if (asking || !locked) return;
        KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        Intent i = km != null && km.isKeyguardSecure() ? km.createConfirmDeviceCredentialIntent("Unlock Safe Keeping", "Your documents are protected by your phone's screen lock") : null;
        if (i == null) { unlocked(); return; }          // no screen lock on this phone: the page warns about it
        asking = true;
        try { startActivityForResult(i, REQ_UNLOCK); } catch (Exception e) { asking = false; unlocked(); }
    }
    private void unlocked() {
        locked = false;
        declined = false;
        cover.setVisibility(View.GONE);
        push("unlocked");
        synchronized (held) { for (JSONObject o : held) pushObj(o); held.clear(); }
    }
    void lock() {
        if (locked) return;
        locked = true;
        synchronized (heldData) { heldData.clear(); inH = null; inBuf = null; }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        cover.setVisibility(View.VISIBLE);
        push("locked");
    }
    private int lockAfter() { return prefs.getInt("lockAfter", 60); }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        live = this;
        lastPoll = System.currentTimeMillis();
        if (!locked && away && leftAt > 0 && System.currentTimeMillis() - leftAt >= lockAfter() * 1000L) lock();
        away = false;
        leftAt = 0;
        if (locked && !asking && !declined) askUnlock();
        push("resume");
        if (!cloudPage) theme();
        if (online() && UpdateRules.due(Updates.prefs(this).getLong("checked", 0), System.currentTimeMillis(), UpdateRules.OPEN_CHECK_EVERY)) {
            new Thread(new Runnable() { @Override public void run() { Updates.check(MainActivity.this, false); } }).start();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        try { CookieManager.getInstance().flush(); } catch (Exception e) { /* ignore */ }
    }

    @Override
    protected void onStop() {
        super.onStop();
        // left the app (not for the unlock screen itself, nor a picker, camera or share this app opened)
        if (!asking && !own) { away = true; leftAt = System.currentTimeMillis(); if (lockAfter() == 0) lock(); }
    }
    private boolean own;
    /** Opening the camera, a file picker or a share sheet from the app isn't leaving it. */
    private void startOwn(Intent i, int req) throws ActivityNotFoundException {
        own = true;
        try { if (req > 0) startActivityForResult(i, req); else startActivity(i); }
        catch (RuntimeException e) { own = false; throw e; }
    }
    @Override
    protected void onStart() {
        super.onStart();
        if (own) { own = false; away = false; leftAt = 0; }
    }

    // ------------------------------------------------------------------ pages
    private void start() {
        boolean cloud = "cloud".equals(prefs.getString("mode", "cloud"));
        if (cloud && online()) openCloud(); else openLocal();
    }
    void openCloud() { runOnUiThread(new Runnable() { @Override public void run() { if (web == null) return; cloudPage = true; currentUrl = CLOUD; navAt = System.currentTimeMillis(); offlineBtn.setVisibility(View.GONE); web.loadUrl(CLOUD); } }); }
    void openLocal() { runOnUiThread(new Runnable() { @Override public void run() { if (web == null) return; cloudPage = false; currentUrl = LOCAL; offlineBtn.setVisibility(View.GONE); web.loadUrl(LOCAL); } }); }

    private void showButton(String action) {
        btnAction = action;
        offlineBtn.setText("home".equals(action) ? "Back to Safe Keeping" : "Use the offline version");
        offlineBtn.setVisibility(View.VISIBLE);
    }
    private void route(String url) {
        if (url == null) return;
        if (!url.equals(currentUrl)) navAt = System.currentTimeMillis();
        currentUrl = url;
        watch();
    }
    private void watch() {
        String url = currentUrl;
        if (!cloudPage || url == null || !isClaude(url)) { offlineBtn.setVisibility(View.GONE); return; }
        if (alive()) {
            wasAlive = true; offlineBtn.setVisibility(View.GONE);
            if (isArtifactPath(pathOf(url)) && !prefs.getBoolean("claudeBar", false)) { String b = barScript(); if (b != null) js(b); }
            return;
        }
        String p = pathOf(url);
        if (isAuthPath(p)) { wasAlive = false; showButton("offline"); return; }
        if (wasAlive) { wasAlive = false; bounces = 0; openCloud(); return; }
        long now = System.currentTimeMillis(), waited = now - navAt;
        if (waited < 3000) { offlineBtn.setVisibility(View.GONE); return; }
        showButton("home");
        if (isChatPath(p) && waited > 8000) {
            if (now - bounceStart > 120000) { bounceStart = now; bounces = 0; }
            if (bounces < 2) { bounces++; openCloud(); }
        }
    }
    private String barJs;
    String barScript() {
        if (barJs == null) { try { barJs = readStream(getAssets().open("claude-bar.js")); } catch (Exception e) { barJs = ""; } }
        return barJs.isEmpty() ? null : barJs;
    }
    private final Runnable watcher = new Runnable() { @Override public void run() { if (web != null) { watch(); ui.postDelayed(this, 1000); } } };

    boolean online() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo n = cm.getActiveNetworkInfo();
            return n != null && n.isConnected();
        } catch (Exception e) { return true; }
    }

    // ------------------------------------------------------------------ messages to the page
    private void pushObj(JSONObject o) {
        events.add(o.toString());
        while (events.size() > 200) events.poll();
    }
    private void push(String type) { try { JSONObject o = new JSONObject(); o.put("t", type); pushObj(o); } catch (Exception e) { /* ignore */ } }
    void pushUpdateState() { try { JSONObject o = new JSONObject(); o.put("t", "update"); o.put("s", Updates.stateJson(this)); pushObj(o); } catch (Exception e) { /* ignore */ } }
    void updateReady() { pushUpdateState(); }
    /** New documents for the page; held back while locked so the page gets them once it's open. */
    private void deliver(JSONObject o) {
        synchronized (held) { if (locked) { held.add(o); return; } }
        pushObj(o);
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        try {
            String v = i.getStringExtra("view");
            Uri d = i.getData();
            if (v == null && d != null && "safekeeping".equals(d.getScheme())) v = d.getHost();
            if ("update".equals(v)) {
                new Thread(new Runnable() { @Override public void run() { toast(Updates.install(MainActivity.this, true)); } }).start();
                v = "settings";
            } else if ("allow".equals(v)) {
                launch(Updates.allowIntent(this));
                v = "settings";
            }
            if (v != null && v.matches("[a-z]+")) { JSONObject o = new JSONObject(); o.put("t", "nav"); o.put("view", v); pushObj(o); }
            String a = i.getAction();
            if (Intent.ACTION_SEND.equals(a) || Intent.ACTION_SEND_MULTIPLE.equals(a)) takeShare(i);
        } catch (Exception e) { /* ignore */ }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void theme() {
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        js("document.documentElement.setAttribute('data-theme','" + (night ? "dark" : "light") + "')");
    }
    @Override public void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c); if (!cloudPage) theme(); }
    void js(final String code) { runOnUiThread(new Runnable() { @Override public void run() { if (web != null) web.evaluateJavascript(code, null); } }); }

    // ------------------------------------------------------------------ documents coming in
    /** PDFs or pictures shared from another app (a banking app's statement, a payroll app's payslip). */
    private void takeShare(final Intent i) {
        final ArrayList<Uri> uris = new ArrayList<Uri>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) {
            ArrayList<Uri> got = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (got != null) uris.addAll(got);
        } else {
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        }
        if (uris.isEmpty()) { toast("Share a PDF or a picture to Safe Keeping"); return; }
        importAll(uris, "share", i.getType());
    }

    /** Seals each file into the vault (off the main thread), then tells the page. */
    private void importAll(final List<Uri> uris, final String from, final String hint) {
        work.execute(new Runnable() {
            @Override public void run() {
                JSONArray items = new JSONArray();
                List<String> problems = new ArrayList<String>();
                for (int k = 0; k < uris.size() && k < 30; k++) {
                    Uri u = uris.get(k);
                    try {
                        if ("file".equals(u.getScheme()) && !outside(u)) throw new IOException("That file can't be read");
                        String name = nameOf(u);
                        InputStream in = getContentResolver().openInputStream(u);
                        if (in == null) throw new IOException("Nothing to read");
                        byte[] data;
                        try { data = Crypt.readAll(in, Vault.MAX_FILE); } catch (IOException e) { throw "too big".equals(e.getMessage()) ? new IOException((name == null ? "A file" : name) + " is bigger than 30 MB") : e; } finally { in.close(); }
                        items.put(Vault.keep(MainActivity.this, data, typeOf(u, hint), name));
                    } catch (OutOfMemoryError e) {
                        problems.add("A file was too big for the phone to take in.");
                    } catch (Exception e) {
                        problems.add(e.getMessage() == null ? "A file couldn't be taken in." : e.getMessage());
                    }
                }
                if (uris.size() > 30) problems.add("Only the first 30 files were taken in.");
                try {
                    JSONObject o = new JSONObject();
                    o.put("t", "incoming");
                    o.put("from", from);
                    o.put("items", items);
                    if (!problems.isEmpty()) { if (items.length() == 0) o.put("error", join(problems)); else o.put("skipped", join(problems)); }
                    Log.add(MainActivity.this, "Took in " + items.length() + " file" + (items.length() == 1 ? "" : "s") + " (" + from + ")" + (problems.isEmpty() ? "" : ", " + problems.size() + " not"));
                    deliver(o);
                } catch (Exception e) { /* ignore */ }
            }
        });
    }
    private static String join(List<String> l) { StringBuilder b = new StringBuilder(); for (String s : l) { if (b.length() > 0) b.append(' '); b.append(s); } return b.toString(); }

    private String nameOf(Uri u) {
        if ("file".equals(u.getScheme())) return u.getLastPathSegment();
        Cursor c = null;
        try {
            c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) { String n = c.getString(0); if (n != null) return n.length() > 120 ? n.substring(0, 120) : n; }
        } catch (Exception e) { /* no name */ } finally { if (c != null) c.close(); }
        return null;
    }
    private String typeOf(Uri u, String hint) { try { String t = getContentResolver().getType(u); return t != null ? t : hint; } catch (Exception e) { return hint; } }

    /** Another app could share a file:// address pointing at this app's own files; only files outside /data are read. */
    static boolean outside(Uri uri) {
        if (!"file".equals(uri.getScheme())) return true;
        try { String p = new File(uri.getPath()).getCanonicalPath(); return !p.startsWith("/data"); } catch (Exception e) { return false; }
    }

    private File cameraFile() { return new File(new File(getCacheDir(), "camera"), "shot.jpg"); }

    private boolean openCamera() {
        try {
            File f = cameraFile();
            File d = f.getParentFile();
            if (d != null && !d.isDirectory()) d.mkdirs();
            f.delete();
            Uri out = Uri.parse("content://" + FilesProvider.AUTHORITY + "/camera/shot.jpg");
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, out);
            i.setClipData(ClipData.newRawUri("", out));
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startOwn(i, REQ_CAMERA);
            return true;
        } catch (Exception e) { toast("No camera app was found"); return false; }
    }

    private boolean openPicker() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf", "image/*"});
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startOwn(i, REQ_PICK);
            return true;
        } catch (Exception e) { toast("Couldn't open your files"); return false; }
    }

    // ------------------------------------------------------------------ results
    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (web != null && !renderGone) web.saveState(out);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == REQ_UNLOCK) {
            asking = false;
            if (result == RESULT_OK) unlocked(); else declined = true;
            return;
        }
        if (request == REQ_CAMERA) {
            final File f = cameraFile();
            if (result == RESULT_OK && f.exists() && f.length() > 0) {
                work.execute(new Runnable() {
                    @Override public void run() {
                        try {
                            byte[] b = Vault.read(f);
                            f.delete();
                            JSONArray items = new JSONArray();
                            items.put(Vault.keep(MainActivity.this, b, "image/jpeg", "Photo " + new SimpleDateFormat("d MMM HH:mm", Locale.UK).format(new Date())));
                            JSONObject o = new JSONObject();
                            o.put("t", "incoming"); o.put("from", "camera"); o.put("items", items);
                            deliver(o);
                        } catch (Exception e) {
                            f.delete();
                            try { JSONObject o = new JSONObject(); o.put("t", "incoming"); o.put("error", "The photo couldn't be kept: " + e.getMessage()); deliver(o); } catch (Exception x) { /* ignore */ }
                        }
                    }
                });
            } else f.delete();
            return;
        }
        if (request == REQ_PICK) {
            if (result != RESULT_OK || data == null) return;
            List<Uri> got = new ArrayList<Uri>();
            ClipData clip = data.getClipData();
            if (clip != null) for (int k = 0; k < clip.getItemCount(); k++) got.add(clip.getItemAt(k).getUri());
            else if (data.getData() != null) got.add(data.getData());
            if (!got.isEmpty()) importAll(got, "pick", null);
            return;
        }
        if (request == REQ_BACKUP) {
            final String pw = backupPassword;
            backupPassword = null;
            if (result != RESULT_OK || data == null || data.getData() == null || pw == null) { event("backup", false, "Backup cancelled", null); return; }
            final Uri where = data.getData();
            toast("Backing up… keep the app open");
            work.execute(new Runnable() {
                @Override public void run() {
                    OutputStream os = null;
                    try {
                        os = getContentResolver().openOutputStream(where, "wt");
                        if (os == null) throw new IOException("That place can't be written to");
                        String index = Vault.loadIndex(MainActivity.this);
                        int n = Crypt.writeBackup(os, pw, index, Vault.source(MainActivity.this), Crypt.ROUNDS);
                        os.close(); os = null;
                        Log.add(MainActivity.this, "Backup made: " + n + " files");
                        event("backup", true, "Backed up " + n + " file" + (n == 1 ? "" : "s") + ". Keep the password safe.", null);
                    } catch (Exception e) {
                        Log.add(MainActivity.this, "Backup failed: " + e.getMessage());
                        event("backup", false, "The backup didn't work: " + e.getMessage(), null);
                    } finally { if (os != null) try { os.close(); } catch (Exception e) { /* ignore */ } }
                }
            });
            return;
        }
        if (request == REQ_RESTORE) {
            if (result != RESULT_OK || data == null || data.getData() == null) return;
            restoreUri = data.getData();
            try { JSONObject o = new JSONObject(); o.put("t", "restorePicked"); o.put("ok", true); o.put("name", nameOf(restoreUri)); pushObj(o); } catch (Exception e) { /* ignore */ }
            return;
        }
        super.onActivityResult(request, result, data);
    }

    private void event(String t, boolean ok, String message, String index) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", t); o.put("ok", ok); o.put("message", message);
            if (index != null) o.put("index", index);
            pushObj(o);
        } catch (Exception e) { /* ignore */ }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] perms, int[] results) { if (request == REQ_NOTIFY) push("notify"); }

    @Override
    public void onBackPressed() {
        if (web == null || locked) { super.onBackPressed(); return; }
        if (System.currentTimeMillis() - lastPoll < 2500) { push("back"); return; }
        String url = web.getUrl();
        if (cloudPage && url != null && isClaude(url) && !isAuthPath(pathOf(url))) { bounces = 0; openCloud(); return; }
        if (web.canGoBack()) web.goBack(); else finish();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(watcher);
        if (live == this) live = null;
        if (web != null) { web.destroy(); web = null; }
        work.shutdown();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ the offline page
    private WebResourceResponse asset(String path) {
        if (path == null || path.equals("/") || path.isEmpty()) path = "/index.html";
        try {
            InputStream in;
            File copy = new File(getFilesDir(), "offline.html");
            if (path.equals("/index.html") && copy.exists() && prefs.getInt("copyBuild", 0) == Updates.myCode(this)) in = new FileInputStream(copy);
            else if (path.equals("/index.html")) in = getAssets().open("www/index.html");
            else throw new IOException("only the page");
            WebResourceResponse r = new WebResourceResponse("text/html", "UTF-8", in);
            Map<String, String> h = new HashMap<String, String>();
            h.put("Cache-Control", "no-cache");
            r.setResponseHeaders(h);
            return r;
        } catch (IOException e) {
            return new WebResourceResponse("text/plain", "UTF-8", 404, "Not found", new HashMap<String, String>(), new ByteArrayInputStream(new byte[0]));
        }
    }

    private class Client extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
            Uri u = req.getUrl();
            if (HOST.equals(u.getHost())) return asset(u.getPath());
            return null;
        }
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            Uri u = Uri.parse(url);
            String h = u.getHost() == null ? "" : u.getHost();
            if (HOST.equals(h)) return false;
            if (("https".equals(u.getScheme()) || "http".equals(u.getScheme())) && CLAUDE_HOSTS.matcher(h).find() && cloudPage) return false;
            try { startActivity(new Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (ActivityNotFoundException e) { toast("No app can open that link"); }
            return true;
        }
        @Override public void onPageFinished(WebView view, String url) { route(url); if (!isClaude(url)) theme(); }
        @Override public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) { route(url); }
        public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
            Log.add(MainActivity.this, "The page stopped (" + (detail != null && detail.didCrash() ? "crashed" : "closed by Android for memory") + "): reopening");
            renderGone = true;
            ui.removeCallbacks(watcher);
            if (view.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) view.getParent()).removeView(view);
            view.destroy();
            if (view == web) web = null;
            recreate();
            return true;
        }
        @Override
        public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
            if (req.isForMainFrame() && cloudPage) { toast("No connection to Claude. Opening the offline version."); openLocal(); }
        }
    }

    private void toast(final String msg) { runOnUiThread(new Runnable() { @Override public void run() { Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show(); } }); }
    private boolean launch(Intent i) { try { startActivity(i); return true; } catch (Exception e) { return false; } }

    static String readStream(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toString("UTF-8");
    }
    private synchronized boolean writeFile(String name, String data) {
        try {
            File tmp = new File(getFilesDir(), name + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(data.getBytes("UTF-8"));
            out.close();
            return tmp.renameTo(new File(getFilesDir(), name));
        } catch (IOException e) { return false; }
    }

    /** Plain copies of chosen documents in the private cache, handed to the app you pick for one-off reading. */
    private boolean shareFiles(String json, final String title, final String text) {
        try {
            JSONArray a = new JSONArray(json);
            if (a.length() == 0 || a.length() > 200) return false;
            Vault.clean(new File(getCacheDir(), "out"), SHARE_KEEP);
            String token = Crypt.newFid();
            File dir = new File(new File(getCacheDir(), "out"), token);
            if (!dir.mkdirs()) return false;
            final ArrayList<Uri> uris = new ArrayList<Uri>();
            Set<String> names = new HashSet<String>();
            String type = null;
            for (int i = 0; i < a.length(); i++) {
                JSONObject f = a.getJSONObject(i);
                String fid = f.optString("fid");
                if (!Crypt.fidOk(fid) || !Vault.has(this, fid)) continue;
                String name = f.optString("name", "Document").replaceAll("[^A-Za-z0-9 ._-]", " ").replaceAll("\\s+", " ").trim();
                if (name.isEmpty() || name.startsWith(".")) name = "Document" + name;
                String base = name;
                for (int k = 2; names.contains(name.toLowerCase(Locale.ROOT)); k++) name = base.replaceFirst("(\\.[a-z]+)?$", " (" + k + ")$1");
                names.add(name.toLowerCase(Locale.ROOT));
                FileOutputStream out = new FileOutputStream(new File(dir, name));
                try { out.write(Vault.get(this, fid)); } finally { out.close(); }
                uris.add(Uri.parse("content://" + FilesProvider.AUTHORITY + "/out/" + token + "/" + Uri.encode(name)));
                String t = FilesProvider.mime(name);
                type = type == null ? t : type.equals(t) ? type : "*/*";
            }
            if (uris.isEmpty()) return false;
            final String mime = type;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    Intent i = new Intent(uris.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
                    i.setType(mime);
                    if (uris.size() == 1) i.putExtra(Intent.EXTRA_STREAM, uris.get(0)); else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                    ClipData clip = ClipData.newRawUri("", uris.get(0));
                    for (int k = 1; k < uris.size(); k++) clip.addItem(new ClipData.Item(uris.get(k)));
                    i.setClipData(clip);
                    if (title != null && !title.isEmpty()) i.putExtra(Intent.EXTRA_SUBJECT, title);
                    if (text != null && !text.isEmpty()) i.putExtra(Intent.EXTRA_TEXT, text);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    Intent chooser = Intent.createChooser(i, title == null || title.isEmpty() ? "Send" : title);
                    chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try { startOwn(chooser, 0); } catch (Exception e) { toast("No app can take those files"); }
                }
            });
            Log.add(this, "Shared " + uris.size() + " file" + (uris.size() == 1 ? "" : "s"));
            return true;
        } catch (Exception e) { Log.add(this, "Share failed: " + e.getMessage()); return false; }
    }

    /** A plain copy of one file in the private cache, for one-off sharing or opening; null if it can't be made. */
    private Uri plainCopy(String fid, String rawName, File dir, Set<String> names) throws Exception {
        if (!Crypt.fidOk(fid) || !Vault.has(this, fid)) return null;
        String name = safeName(rawName);
        String base = name;
        for (int k = 2; names.contains(name.toLowerCase(Locale.ROOT)); k++) name = base.replaceFirst("(\\.[a-z]+)?$", " (" + k + ")$1");
        names.add(name.toLowerCase(Locale.ROOT));
        FileOutputStream out = new FileOutputStream(new File(dir, name));
        try { out.write(Vault.get(this, fid)); } finally { out.close(); }
        return Uri.parse("content://" + FilesProvider.AUTHORITY + "/out/" + dir.getName() + "/" + Uri.encode(name));
    }
    static String safeName(String raw) {
        String name = (raw == null ? "Document" : raw).replaceAll("[^A-Za-z0-9 ._-]", " ").replaceAll("\\s+", " ").trim();
        if (name.isEmpty() || name.startsWith(".")) name = "Document" + name;
        return name.length() > 100 ? name.substring(0, 100) : name;
    }

    /** Opens one document in the app you choose (a PDF viewer, or to print). */
    private boolean openFile(String fid, String name) {
        try {
            Vault.clean(new File(getCacheDir(), "out"), SHARE_KEEP);
            File dir = new File(new File(getCacheDir(), "out"), Crypt.newFid());
            if (!dir.mkdirs()) return false;
            final Uri u = plainCopy(fid, name, dir, new HashSet<String>());
            if (u == null) return false;
            final String mime = FilesProvider.mime(u.getLastPathSegment());
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    Intent v = new Intent(Intent.ACTION_VIEW);
                    v.setDataAndType(u, mime);
                    v.setClipData(ClipData.newRawUri("", u));
                    v.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    Intent chooser = Intent.createChooser(v, "Open with");
                    chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try { startOwn(chooser, 0); } catch (Exception e) { toast("No app on this phone can open that"); }
                }
            });
            return true;
        } catch (Exception e) { Log.add(this, "Open failed: " + e.getMessage()); return false; }
    }

    /**
     * Plain copies in Downloads › Safe Keeping, so a website's file picker (the UKVI forms, a broker's upload) can reach
     * them. They aren't encrypted there: the page keeps a reminder until they're deleted with deleteSaved.
     */
    private JSONObject saveCopies(String json) { return saveCopies(json, null); }
    /** folder: a sub-folder of Downloads › Safe Keeping for one application's bundle. Items with "text" are saved as text files. */
    private JSONObject saveCopies(String json, String folder) {
        JSONObject r = new JSONObject();
        JSONArray uris = new JSONArray();
        int n = 0;
        try {
            JSONArray a = new JSONArray(json);
            Set<String> names = new HashSet<String>();
            File legacy = null;
            String sub = folder == null ? "" : safeName(folder).replace(".", " ").trim();
            String rel = android.os.Environment.DIRECTORY_DOWNLOADS + "/Safe Keeping" + (sub.isEmpty() ? "" : "/" + sub);
            for (int i = 0; i < a.length() && i < 200; i++) {
                JSONObject f = a.getJSONObject(i);
                String fid = f.optString("fid");
                boolean isText = f.has("text") && !f.has("fid");
                if (!isText && (!Crypt.fidOk(fid) || !Vault.has(this, fid))) continue;
                String name = safeName(f.optString("name", "Document"));
                String base = name;
                for (int k = 2; names.contains(name.toLowerCase(Locale.ROOT)); k++) name = base.replaceFirst("(\\.[a-z]+)?$", " (" + k + ")$1");
                names.add(name.toLowerCase(Locale.ROOT));
                byte[] data = isText ? f.optString("text", "").getBytes("UTF-8") : Vault.get(this, fid);
                if (isText && !name.toLowerCase(Locale.ROOT).endsWith(".txt")) name = name + ".txt";
                if (Build.VERSION.SDK_INT >= 29) {
                    android.content.ContentValues cv = new android.content.ContentValues();
                    cv.put("_display_name", name);
                    cv.put("mime_type", isText ? "text/plain" : FilesProvider.mime(name));
                    cv.put("relative_path", rel);
                    Uri item = getContentResolver().insert(Uri.parse("content://media/external/downloads"), cv);
                    if (item == null) throw new IOException("Downloads isn't available");
                    OutputStream os = getContentResolver().openOutputStream(item);
                    if (os == null) throw new IOException("Downloads isn't available");
                    try { os.write(data); } finally { os.close(); }
                    uris.put(item.toString());
                } else {
                    if (legacy == null) { legacy = new File(getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), "Safe Keeping" + (sub.isEmpty() ? "" : "/" + sub)); legacy.mkdirs(); }
                    File out = new File(legacy, name);
                    FileOutputStream os = new FileOutputStream(out);
                    try { os.write(data); } finally { os.close(); }
                    uris.put(Uri.fromFile(out).toString());
                }
                n++;
            }
            r.put("ok", n > 0);
            r.put("n", n);
            r.put("uris", uris);
            r.put("message", n == 0 ? "Nothing was saved" : "Saved " + n + " file" + (n == 1 ? "" : "s") + " to Downloads › Safe Keeping" + (sub.isEmpty() ? "" : " › " + sub) + ". Delete them once you've uploaded them.");
            Log.add(this, "Saved " + n + " plain cop" + (n == 1 ? "y" : "ies") + " to Downloads");
        } catch (Exception e) {
            try { r.put("ok", n > 0); r.put("n", n); r.put("uris", uris); r.put("message", (n > 0 ? "Saved " + n + ", then it stopped: " : "Couldn't save the copies: ") + e.getMessage()); } catch (Exception x) { /* ignore */ }
        }
        return r;
    }

    /** Deletes copies this app put in Downloads (only its own: other apps' files can't be touched). */
    private int deleteSaved(String json) {
        int n = 0;
        try {
            JSONArray a = new JSONArray(json);
            File legacy = new File(getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), "Safe Keeping");
            String legacyPath = legacy.getCanonicalPath() + File.separator;
            for (int i = 0; i < a.length(); i++) {
                String u = a.optString(i);
                try {
                    if (u.startsWith("content://media/external/downloads/")) n += getContentResolver().delete(Uri.parse(u), null, null);
                    else if (u.startsWith("file:")) { File f = new File(Uri.parse(u).getPath()); if (f.getCanonicalPath().startsWith(legacyPath) && f.delete()) n++; }
                } catch (Exception e) { /* already gone, or moved by you */ }
            }
            Log.add(this, "Deleted " + n + " cop" + (n == 1 ? "y" : "ies") + " from Downloads");
        } catch (Exception e) { /* nothing */ }
        return n;
    }

    /** What the page can ask the phone to do. Runs on WebView's bridge thread. */
    private class Bridge {
        @JavascriptInterface public String platform() { return "android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"; }
        @JavascriptInterface public String version() { return Updates.myName(MainActivity.this); }
        @JavascriptInterface public int versionCode() { return Updates.myCode(MainActivity.this); }

        // ---------------- messages, connection, navigation
        @JavascriptInterface public String poll() { if (!ours() && refuse("poll")) return null;
            lastPoll = System.currentTimeMillis();
            JSONArray a = new JSONArray();
            String s;
            int n = 0;
            while (n < 20 && (s = events.poll()) != null) { try { a.put(new JSONObject(s)); } catch (Exception e) { /* skip */ } n++; }
            return a.toString();
        }
        @JavascriptInterface public String mode() { if (!ours() && refuse("mode")) return null; return cloudPage ? "cloud" : "local"; }
        @JavascriptInterface public boolean online() { if (!ours() && refuse("online")) return false; return MainActivity.this.online(); }
        @JavascriptInterface public void barReport(String s) { if (!ours() && refuse("barReport")) return; if (s != null && s.length() < 300) Log.add(MainActivity.this, "Claude's top bar: " + s); }
        @JavascriptInterface public boolean claudeBarShown() { if (!ours() && refuse("claudeBarShown")) return false; return prefs.getBoolean("claudeBar", false); }
        @JavascriptInterface public void showClaudeBar(boolean show) { if (!ours() && refuse("showClaudeBar")) return;
            prefs.edit().putBoolean("claudeBar", show).apply();
            js(show ? "window.__skbar&&window.__skbar.off()" : (barScript() == null ? "0" : barScript()));
        }
        @JavascriptInterface public void goCloud() { if (!ours() && refuse("goCloud")) return; prefs.edit().putString("mode", "cloud").apply(); openCloud(); }
        @JavascriptInterface public void goLocal() { if (!ours() && refuse("goLocal")) return; prefs.edit().putString("mode", "local").apply(); openLocal(); }
        @JavascriptInterface public void finish() { if (!ours() && refuse("finish")) return; runOnUiThread(new Runnable() { @Override public void run() { MainActivity.this.finish(); } }); }
        @JavascriptInterface public String log() { if (!ours() && refuse("log")) return null; return Log.get(MainActivity.this); }
        @JavascriptInterface public String prefGet(String k) { if (!ours() && refuse("prefGet")) return null; return prefs.getString("p:" + k, null); }
        @JavascriptInterface public void prefSet(String k, String v) { if (!ours() && refuse("prefSet")) return;
            if (v == null) prefs.edit().remove("p:" + k).apply(); else prefs.edit().putString("p:" + k, v).apply();
        }

        // ---------------- the lock
        @JavascriptInterface public String lockState() { if (!ours() && refuse("lockState")) return null;
            try { JSONObject o = new JSONObject(); o.put("locked", locked); o.put("secure", secure()); o.put("after", lockAfter()); return o.toString(); } catch (Exception e) { return null; }
        }
        @JavascriptInterface public void lockNow() { if (!ours() && refuse("lockNow")) return; runOnUiThread(new Runnable() { @Override public void run() { lock(); declined = true; } }); }
        @JavascriptInterface public void unlock() { if (!ours() && refuse("unlock")) return; runOnUiThread(new Runnable() { @Override public void run() { declined = false; askUnlock(); } }); }
        @JavascriptInterface public void setLockAfter(int seconds) { if (!ours() && refuse("setLockAfter")) return; prefs.edit().putInt("lockAfter", Math.max(0, Math.min(3600, seconds))).apply(); }

        // ---------------- the vault (only while unlocked)
        @JavascriptInterface public String vaultState() { if (!open("vaultState")) return null; return Vault.state(MainActivity.this); }
        /** The index; "!" and a reason if it couldn't be opened (the page then offers the files for filing again). */
        @JavascriptInterface public String loadIndex() { if (!open("loadIndex")) return null; try { return Vault.loadIndex(MainActivity.this); } catch (Exception e) { return "!" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()); } }
        @JavascriptInterface public boolean saveIndex(String json) { if (!open("saveIndex")) return false; return Vault.saveIndex(MainActivity.this, json); }
        @JavascriptInterface public String listFiles() { if (!open("listFiles")) return null; return Vault.list(MainActivity.this); }
        @JavascriptInterface public int deleteFiles(String json) { if (!open("deleteFiles")) return 0; try { return Vault.delete(MainActivity.this, new JSONArray(json)); } catch (Exception e) { return 0; } }
        @JavascriptInterface public boolean pages(final String req, final String fidsJson, final int maxPx, final int maxPages) { if (!open("pages")) return false;
            if (req == null || !req.matches("[A-Za-z0-9_-]{1,40}")) return false;
            work.execute(new Runnable() {
                @Override public void run() {
                    JSONObject o;
                    try { o = locked ? new JSONObject().put("error", "Locked") : Vault.pages(MainActivity.this, new JSONArray(fidsJson), maxPx, maxPages); }
                    catch (Exception e) { o = new JSONObject(); try { o.put("error", "Couldn't open that document"); } catch (Exception x) { /* ignore */ } }
                    try { o.put("t", "pages"); o.put("req", req); } catch (Exception e) { /* ignore */ }
                    if (!locked) pushObj(o);
                }
            });
            return true;
        }
        /** Pictures of up to maxPages pages starting at page "from" (0-based), for paging through or reading a long document. */
        @JavascriptInterface public boolean pagesFrom(final String req, final String fidsJson, final int maxPx, final int maxPages, final int from) { if (!open("pagesFrom")) return false;
            if (req == null || !req.matches("[A-Za-z0-9_-]{1,40}")) return false;
            work.execute(new Runnable() {
                @Override public void run() {
                    JSONObject o;
                    try { o = locked ? new JSONObject().put("error", "Locked") : Vault.pages(MainActivity.this, new JSONArray(fidsJson), maxPx, maxPages, from); }
                    catch (Exception e) { o = new JSONObject(); try { o.put("error", "Couldn't open that document"); } catch (Exception x) { /* ignore */ } }
                    try { o.put("t", "pages"); o.put("req", req); } catch (Exception e) { /* ignore */ }
                    if (!locked) pushObj(o);
                }
            });
            return true;
        }
        /**
         * Opens a document's bytes for the page, which reads a PDF's own text from them (cheaper and sharper for Claude
         * than pictures). Answers with an event {t:"data", req, h, size, mime} or {error}; then dataRead(h, off, len)
         * gives base64 pieces and dataClose(h) lets them go. Held only in memory, only while unlocked.
         */
        @JavascriptInterface public boolean dataOpen(final String req, final String fid) { if (!open("dataOpen")) return false;
            if (req == null || !req.matches("[A-Za-z0-9_-]{1,40}") || !Crypt.fidOk(fid)) return false;
            work.execute(new Runnable() {
                @Override public void run() {
                    JSONObject o = new JSONObject();
                    try {
                        o.put("t", "data"); o.put("req", req);
                        if (locked) o.put("error", "Locked");
                        else {
                            JSONObject m = Vault.meta(MainActivity.this, fid);
                            byte[] data = Vault.get(MainActivity.this, fid);
                            if (data.length > MAX_DATA) o.put("error", "too big");
                            else {
                                String h;
                                synchronized (heldData) {
                                    h = "h" + (++heldN);
                                    heldData.put(h, data);
                                    while (heldData.size() > 2) heldData.remove(heldData.keySet().iterator().next());
                                }
                                o.put("h", h); o.put("size", data.length); o.put("mime", m.optString("mime", ""));
                            }
                        }
                    } catch (OutOfMemoryError e) { try { o.put("error", "too big"); } catch (Exception x) { /* ignore */ } }
                    catch (Exception e) { try { o.put("error", "Couldn't open that document"); } catch (Exception x) { /* ignore */ } }
                    if (!locked) pushObj(o);
                }
            });
            return true;
        }
        @JavascriptInterface public String dataRead(String h, int off, int len) { if (!open("dataRead")) return null;
            byte[] d;
            synchronized (heldData) { d = h == null ? null : heldData.get(h); }
            if (d == null) return null;
            off = Math.max(0, off); len = Math.max(0, Math.min(len, 4 << 20));
            if (off >= d.length) return "";
            return android.util.Base64.encodeToString(d, off, Math.min(len, d.length - off), android.util.Base64.NO_WRAP);
        }
        /**
         * A file from the PC drop box: the page decrypts it with the phone's key (kept in the vault) and hands it over in
         * base64 pieces; inEnd keeps it in the vault like a picked file and announces it as {t:"incoming", from:"pc"}.
         */
        @JavascriptInterface public String inBegin() { if (!open("inBegin")) return null;
            synchronized (heldData) { inH = "i" + (++heldN); inBuf = new java.io.ByteArrayOutputStream(); return inH; }
        }
        @JavascriptInterface public boolean inPart(String h, String b64) { if (!open("inPart")) return false;
            synchronized (heldData) {
                if (h == null || !h.equals(inH) || inBuf == null || b64 == null) return false;
                byte[] b;
                try { b = android.util.Base64.decode(b64, android.util.Base64.NO_WRAP); } catch (Exception e) { return false; }
                if (inBuf.size() + b.length > Vault.MAX_FILE) { inH = null; inBuf = null; return false; }
                inBuf.write(b, 0, b.length);
                return true;
            }
        }
        @JavascriptInterface public boolean inEnd(String h, String name, String mime) { return inEndFrom(h, name, mime, "pc", ""); }
        /**
         * The same for a document another family app sealed for Safe Keeping (Forever Home or Golden Nest): announced as
         * {t:"incoming", from:<that app>, tag:<its drop id>} so the page can attach that app's own check to it.
         */
        @JavascriptInterface public boolean inEndFrom(String h, final String name, final String mime, String fromApp, String tagIn) { if (!open("inEnd")) return false;
            final String from = "foreverhome".equals(fromApp) || "goldennest".equals(fromApp) ? fromApp : "pc";
            final String tag = tagIn != null && tagIn.matches("[0-9a-f]{24}") ? tagIn : "";
            final byte[] data;
            synchronized (heldData) {
                if (h == null || !h.equals(inH) || inBuf == null || inBuf.size() == 0) return false;
                data = inBuf.toByteArray(); inH = null; inBuf = null;
            }
            work.execute(new Runnable() {
                @Override public void run() {
                    JSONObject o = new JSONObject();
                    try {
                        o.put("t", "incoming"); o.put("from", from); if (!tag.isEmpty()) o.put("tag", tag);
                        if (locked) { o.put("error", "Locked"); }
                        else {
                            JSONArray items = new JSONArray();
                            String dflt = "pc".equals(from) ? "From your PC" : "foreverhome".equals(from) ? "From Forever Home" : "From Golden Nest";
                            String nm = name == null ? dflt : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").trim();
                            items.put(Vault.keep(MainActivity.this, data, mime == null ? "" : mime, nm.isEmpty() ? dflt : nm));
                            o.put("items", items);
                            Log.add(MainActivity.this, "pc".equals(from) ? "Took in a file from the PC drop box" : "Took in a document sealed by " + from);
                        }
                    } catch (Exception e) { try { o.put("error", "A file from your PC couldn't be kept"); } catch (Exception x) { /* ignore */ } }
                    if (!locked) deliver(o);
                }
            });
            return true;
        }
        /**
         * Another family app's short summary (what it has and needs), read through its link provider after checking it's
         * signed with its pinned key. {ok, data} or {ok:false, why: unknown|missing|untrusted|old|refused|empty|error}.
         */
        @JavascriptInterface public String linkGet(String pkg) { if (!open("linkGet")) return null;
            JSONObject o = new JSONObject();
            try {
                String cert = null, auth = null;
                for (String[] p : LinkProvider.PEERS) if (p[0].equals(pkg)) cert = p[1];
                for (String[] a : LinkProvider.AUTH) if (a[0].equals(pkg)) auth = a[1];
                if (cert == null || auth == null) return o.put("ok", false).put("why", "unknown").toString();
                try { getPackageManager().getPackageInfo(pkg, 0); } catch (Exception e) { return o.put("ok", false).put("why", "missing").toString(); }
                if (!LinkProvider.signedBy(MainActivity.this, pkg, cert)) return o.put("ok", false).put("why", "untrusted").toString();
                android.os.Bundle b;
                try { b = getContentResolver().call(Uri.parse("content://" + auth), "get", null, null); }
                catch (SecurityException e) { return o.put("ok", false).put("why", "refused").toString(); }
                catch (IllegalArgumentException e) { return o.put("ok", false).put("why", "old").toString(); }
                String json = b == null ? null : b.getString("json");
                if (json == null || json.trim().isEmpty() || json.length() > 200000) return o.put("ok", false).put("why", "empty").toString();
                return o.put("ok", true).put("data", new JSONObject(json)).toString();
            } catch (Exception e) {
                try { return new JSONObject().put("ok", false).put("why", "error").toString(); } catch (Exception x) { return null; }
            }
        }
        /**
         * Documents Forever Home or Golden Nest sealed with this phone's Safe Keeping key (only this page can open them):
         * "drops" lists them, "dropPart" hands over one piece (base64), "dropDone" tells that app to delete its copy.
         * The other app answers only Safe Keeping signed with Safe Keeping's key; this side checks the other app's key.
         */
        @JavascriptInterface public String linkDrop(String pkg, String method, String arg) { if (!open("linkDrop")) return null;
            if (!"drops".equals(method) && !"dropPart".equals(method) && !"dropDone".equals(method)) return null;
            if (!"app.foreverhome".equals(pkg) && !"app.goldennest".equals(pkg)) return null;
            if (arg != null && !arg.matches("[0-9a-f]{24}(:[0-9]{1,4})?")) return null;
            try {
                String cert = null, auth = null;
                for (String[] p : LinkProvider.PEERS) if (p[0].equals(pkg)) cert = p[1];
                for (String[] a : LinkProvider.AUTH) if (a[0].equals(pkg)) auth = a[1];
                if (cert == null || auth == null || !LinkProvider.signedBy(MainActivity.this, pkg, cert)) return null;
                android.os.Bundle b = getContentResolver().call(Uri.parse("content://" + auth), method, arg, null);
                if (b == null) return null;
                if ("dropPart".equals(method)) {
                    byte[] d = b.getByteArray("d");
                    return d == null || d.length > 256 * 1024 ? null : android.util.Base64.encodeToString(d, android.util.Base64.NO_WRAP);
                }
                String v = b.getString("drops".equals(method) ? "json" : "ok");
                return v == null || v.length() > 200000 ? null : v;
            } catch (Exception e) { return null; }
        }
        /** Keeps the screen on while Claude reads a long document, so the phone doesn't lock part-way. */
        @JavascriptInterface public boolean keepAwake(final boolean on) { if (!open("keepAwake")) return false;
            runOnUiThread(new Runnable() { @Override public void run() {
                if (on && !locked) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } });
            return true;
        }
        @JavascriptInterface public boolean dataClose(String h) { if (!open("dataClose")) return false; synchronized (heldData) { if (h != null) heldData.remove(h); } return true; }
        @JavascriptInterface public boolean addCamera() { if (!open("addCamera")) return false; runOnUiThread(new Runnable() { @Override public void run() { openCamera(); } }); return true; }
        @JavascriptInterface public boolean addPick() { if (!open("addPick")) return false; runOnUiThread(new Runnable() { @Override public void run() { openPicker(); } }); return true; }
        @JavascriptInterface public boolean shareFiles(final String json, final String title, final String text) { if (!open("shareFiles")) return false;
            // copying a big pack takes a moment: done off the page's thread so the screen doesn't freeze
            work.execute(new Runnable() { @Override public void run() { if (!locked && !MainActivity.this.shareFiles(json, title, text)) toast("Couldn't share those files"); } });
            return true;
        }
        @JavascriptInterface public boolean backupMake(String password) { if (!open("backupMake")) return false;
            if (password == null || password.length() < 10) return false;
            backupPassword = password;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("application/octet-stream");
                        i.putExtra(Intent.EXTRA_TITLE, "Safe Keeping backup " + new SimpleDateFormat("yyyy-MM-dd", Locale.UK).format(new Date()) + ".skbak");
                        startOwn(i, REQ_BACKUP);
                    } catch (Exception e) { backupPassword = null; event("backup", false, "Couldn't open a place to save it", null); }
                }
            });
            return true;
        }
        @JavascriptInterface public boolean restorePick() { if (!open("restorePick")) return false;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("*/*");
                        startOwn(i, REQ_RESTORE);
                    } catch (Exception e) { toast("Couldn't open your files"); }
                }
            });
            return true;
        }
        @JavascriptInterface public boolean restoreRun(final String password) { if (!open("restoreRun")) return false;
            final Uri u = restoreUri;
            if (u == null || password == null || password.isEmpty()) return false;
            work.execute(new Runnable() {
                @Override public void run() {
                    InputStream in = null;
                    try {
                        in = getContentResolver().openInputStream(u);
                        if (in == null) throw new IOException("The file couldn't be opened");
                        Crypt.Result r = Crypt.readBackup(in, password, Vault.sink(MainActivity.this));
                        restoreUri = null;
                        Log.add(MainActivity.this, "Backup restored: " + r.files + " files added, " + r.skipped + " already here");
                        event("restore", true, r.files + " files restored", r.index);
                    } catch (Crypt.BadPassword e) {
                        event("restore", false, e.getMessage(), null);
                    } catch (Crypt.NotBackup e) {
                        restoreUri = null;
                        event("restore", false, e.getMessage(), null);
                    } catch (Exception e) {
                        Log.add(MainActivity.this, "Restore failed: " + e.getMessage());
                        event("restore", false, "The restore didn't work: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), null);
                    } finally { if (in != null) try { in.close(); } catch (Exception e) { /* ignore */ } }
                }
            });
            return true;
        }
        @JavascriptInterface public boolean saveFiles(final String json) { if (!open("saveFiles")) return false;
            work.execute(new Runnable() { @Override public void run() { if (locked) return; JSONObject r = saveCopies(json); try { r.put("t", "saved"); } catch (Exception e) { /* ignore */ } pushObj(r); } });
            return true;
        }
        @JavascriptInterface public boolean saveBundle(final String json, final String folder) { if (!open("saveBundle")) return false;
            work.execute(new Runnable() { @Override public void run() { if (locked) return; JSONObject r = saveCopies(json, folder); try { r.put("t", "saved"); } catch (Exception e) { /* ignore */ } pushObj(r); } });
            return true;
        }
        @JavascriptInterface public int deleteSaved(String json) { if (!open("deleteSaved")) return 0; return MainActivity.this.deleteSaved(json); }
        @JavascriptInterface public boolean openFile(final String fid, final String name) { if (!open("openFile")) return false;
            work.execute(new Runnable() { @Override public void run() { if (!locked && !MainActivity.this.openFile(fid, name)) toast("Couldn't open that document"); } });
            return true;
        }
        @JavascriptInterface public boolean wipe() { if (!open("wipe")) return false; Vault.wipe(MainActivity.this); return true; }

        // ---------------- the offline copy
        @JavascriptInterface public String offlineVersion() { if (!ours() && refuse("offlineVersion")) return null; return prefs.getInt("copyBuild", 0) == Updates.myCode(MainActivity.this) ? prefs.getString("copyVersion", "") : ""; }
        @JavascriptInterface public boolean saveOfflineCopy(String src, String ver) { if (!ours() && refuse("saveOfflineCopy")) return false;
            if (src == null || src.length() < 20000 || !src.contains("SafeApp") || !src.trim().toLowerCase().startsWith("<!doctype")) return false;
            if (!writeFile("offline.html", src)) return false;
            prefs.edit().putString("copyVersion", ver).putInt("copyBuild", Updates.myCode(MainActivity.this)).apply();
            Log.add(MainActivity.this, "Offline copy saved: page " + ver);
            return true;
        }

        // ---------------- reminders
        @JavascriptInterface public void setReminders(String json) { if (!open("setReminders")) return; Reminders.save(MainActivity.this, json); }
        @JavascriptInterface public String testReminder() { if (!ours() && refuse("testReminder")) return null; return Reminders.post(MainActivity.this, Reminders.TEST); }
        @JavascriptInterface public boolean notificationsAllowed() { if (!ours() && refuse("notificationsAllowed")) return false; return Reminders.enabled(MainActivity.this); }
        @JavascriptInterface public void requestNotifications() { if (!ours() && refuse("requestNotifications")) return;
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIFY);
            else launch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }

        // ---------------- updates of the app itself
        @JavascriptInterface public String updateState() { if (!ours() && refuse("updateState")) return null; return Updates.stateJson(MainActivity.this).toString(); }
        @JavascriptInterface public void updateCheck() { if (!ours() && refuse("updateCheck")) return;
            new Thread(new Runnable() { @Override public void run() { Updates.check(MainActivity.this, true); pushUpdateState(); } }).start();
        }
        @JavascriptInterface public void updateInstall() { if (!ours() && refuse("updateInstall")) return;
            new Thread(new Runnable() { @Override public void run() { Updates.install(MainActivity.this, true); pushUpdateState(); } }).start();
        }
        @JavascriptInterface public boolean installAllowed() { if (!ours() && refuse("installAllowed")) return false; return Updates.allowed(MainActivity.this); }
        @JavascriptInterface public void openInstallSettings() { if (!ours() && refuse("openInstallSettings")) return; launch(Updates.allowIntent(MainActivity.this)); }

        // ---------------- the family's other apps (Forever Home, Golden Nest): a short summary they can read
        @JavascriptInterface public boolean linkPut(String json) { if (!open("linkPut")) return false; return LinkProvider.put(MainActivity.this, json, Updates.myName(MainActivity.this)); }

        // ---------------- other apps and links
        @JavascriptInterface public boolean openUrl(String url) { if (!ours() && refuse("openUrl")) return false;
            if (url == null || !url.startsWith("https://")) return false;
            return launch(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        @JavascriptInterface public boolean copy(String text) { if (!open("copy")) return false;
            try { ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Safe Keeping", text)); return true; } catch (Exception e) { return false; }
        }
    }
}
