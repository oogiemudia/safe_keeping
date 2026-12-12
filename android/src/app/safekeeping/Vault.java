package app.safekeeping;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * The documents, kept on this phone only, encrypted.
 *  - A random 256-bit data key seals every file and the index (Crypt.seal, AES-GCM).
 *  - That data key is itself sealed by a key in Android's key store, which never leaves the phone's secure hardware
 *    where it has some, and can't be copied off it. So the files are useless anywhere else; a backup (Crypt) is the
 *    only way to move them, and it's locked with the owner's own password.
 *  - files/vault/f/<fid>.bin is a document file; <fid>.meta its details (type, name, pages); index.bin is the page's
 *    list of documents and jobs; key.bin the sealed data key.
 * Plain copies only ever exist for a moment in the app's private cache (to render a PDF, or to share a file) and are
 * removed straight after, or within the hour for shared ones.
 */
final class Vault {
    private Vault() {}
    static final String ALIAS = "safekeeping-vault";
    static final long MAX_FILE = 30L * 1024 * 1024;
    private static byte[] dek;

    static final class Lost extends Exception { Lost(String m) { super(m); } }

    static File dir(Context c) { File d = new File(c.getFilesDir(), "vault"); if (!d.isDirectory()) d.mkdirs(); return d; }
    static File fdir(Context c) { File d = new File(dir(c), "f"); if (!d.isDirectory()) d.mkdirs(); return d; }
    static File tmpDir(Context c) { File d = new File(c.getCacheDir(), "tmp"); if (!d.isDirectory()) d.mkdirs(); return d; }

    // ------------------------------------------------------------------ the key
    static synchronized byte[] key(Context c) throws Exception {
        if (dek != null) return dek;
        File kf = new File(dir(c), "key.bin");
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!kf.exists()) {
            if (fdir(c).list() != null && fdir(c).list().length > 0) throw new Lost("The key to the documents on this phone is missing. Restore a backup.");
            if (!ks.containsAlias(ALIAS)) {
                KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
                kg.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build());
                kg.generateKey();
            }
            byte[] k = Crypt.random(32);
            Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
            ci.init(Cipher.ENCRYPT_MODE, (SecretKey) ks.getKey(ALIAS, null));
            byte[] iv = ci.getIV(), ct = ci.doFinal(k);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            b.write(iv.length);
            b.write(iv);
            b.write(ct);
            write(new File(dir(c), "key.bin"), b.toByteArray());
            dek = k;
            Log.add(c, "Vault: a new encryption key was made");
            return dek;
        }
        if (!ks.containsAlias(ALIAS)) throw new Lost("The phone's key store no longer has Safe Keeping's key, so these documents can't be opened. Restore a backup.");
        byte[] all = read(kf);
        int n = all[0] & 0xff;
        if (n < 12 || n > 32 || all.length < 1 + n + 16) throw new Lost("The key file is damaged. Restore a backup.");
        byte[] iv = new byte[n], ct = new byte[all.length - 1 - n];
        System.arraycopy(all, 1, iv, 0, n);
        System.arraycopy(all, 1 + n, ct, 0, ct.length);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.DECRYPT_MODE, (SecretKey) ks.getKey(ALIAS, null), new GCMParameterSpec(128, iv));
        dek = ci.doFinal(ct);
        return dek;
    }

    static String state(Context c) {
        JSONObject o = new JSONObject();
        try {
            key(c);
            o.put("ok", true);
            String[] f = fdir(c).list();
            o.put("files", f == null ? 0 : f.length / 2);
        } catch (Lost e) {
            try { o.put("ok", false); o.put("why", e.getMessage()); } catch (Exception x) { /* ignore */ }
        } catch (Exception e) {
            try { o.put("ok", false); o.put("why", "The phone couldn't open its key store (" + e.getClass().getSimpleName() + "). Restart the phone and try again."); } catch (Exception x) { /* ignore */ }
        }
        return o.toString();
    }

    // ------------------------------------------------------------------ plain file helpers
    static byte[] read(File f) throws IOException {
        FileInputStream in = new FileInputStream(f);
        try { return Crypt.readAll(in, MAX_FILE + 1024 * 1024); } finally { in.close(); }
    }
    static synchronized void write(File f, byte[] data) throws IOException {
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try { out.write(data); out.getFD().sync(); } finally { out.close(); }
        if (!tmp.renameTo(f)) { tmp.delete(); throw new IOException("Couldn't save"); }
    }

    // ------------------------------------------------------------------ the index
    /**
     * The index, or null when there isn't one yet. If neither it nor the copy before it can be opened, the damaged one is
     * kept aside (index.broken-<time>) so the next save can't overwrite it, and the error goes to the page, which then
     * offers every file on the phone for filing again.
     */
    static synchronized String loadIndex(Context c) throws Exception {
        File f = new File(dir(c), "index.bin"), bak = new File(dir(c), "index.bak");
        if (!f.exists() && !bak.exists()) return null;
        Exception first = null;
        for (File x : new File[]{f, bak}) {
            if (!x.exists()) continue;
            try {
                String s = new String(Crypt.open(key(c), read(x), "index"), Crypt.UTF8);
                if (x == bak) Log.add(c, "Vault: the index couldn't be read, so the copy before it was used");
                return s;
            } catch (Vault.Lost e) { throw e; } catch (Exception e) { if (first == null) first = e; }
        }
        if (f.exists()) f.renameTo(new File(dir(c), "index.broken-" + System.currentTimeMillis()));
        Log.add(c, "Vault: the index couldn't be opened and was set aside");
        throw first != null ? first : new IOException("unreadable");
    }
    static synchronized boolean saveIndex(Context c, String json) {
        if (json == null || json.length() > 20 * 1024 * 1024) return false;
        try {
            File f = new File(dir(c), "index.bin"), bak = new File(dir(c), "index.bak");
            byte[] sealed = Crypt.seal(key(c), json.getBytes(Crypt.UTF8), "index");
            if (f.exists()) { bak.delete(); f.renameTo(bak); }
            write(f, sealed);
            return true;
        } catch (Exception e) { Log.add(c, "Vault: couldn't save the index: " + e.getMessage()); return false; }
    }

    // ------------------------------------------------------------------ files
    static String put(Context c, byte[] plain, JSONObject meta) throws Exception { String fid = Crypt.newFid(); putAs(c, fid, plain, meta.toString()); return fid; }
    static synchronized void putAs(Context c, String fid, byte[] plain, String meta) throws Exception {
        if (!Crypt.fidOk(fid)) throw new IOException("bad id");
        byte[] k = key(c);
        write(new File(fdir(c), fid + ".meta"), Crypt.seal(k, (meta == null ? "{}" : meta).getBytes(Crypt.UTF8), fid + ":meta"));
        write(new File(fdir(c), fid + ".bin"), Crypt.seal(k, plain, fid));
    }
    static boolean has(Context c, String fid) { return Crypt.fidOk(fid) && new File(fdir(c), fid + ".bin").exists(); }
    static byte[] get(Context c, String fid) throws Exception {
        if (!Crypt.fidOk(fid)) throw new IOException("bad id");
        return Crypt.open(key(c), read(new File(fdir(c), fid + ".bin")), fid);
    }
    static JSONObject meta(Context c, String fid) {
        try { return new JSONObject(new String(Crypt.open(key(c), read(new File(fdir(c), fid + ".meta")), fid + ":meta"), Crypt.UTF8)); }
        catch (Exception e) { return new JSONObject(); }
    }
    static List<String> fids(Context c) {
        List<String> out = new ArrayList<String>();
        String[] all = fdir(c).list();
        if (all != null) for (String n : all) if (n.endsWith(".bin") && Crypt.fidOk(n.substring(0, n.length() - 4))) out.add(n.substring(0, n.length() - 4));
        return out;
    }
    static String list(Context c) {
        JSONArray a = new JSONArray();
        for (String fid : fids(c)) {
            try { JSONObject m = meta(c, fid); m.put("fid", fid); a.put(m); } catch (Exception e) { /* skip */ }
        }
        return a.toString();
    }
    static synchronized int delete(Context c, JSONArray ids) {
        int n = 0;
        for (int i = 0; i < ids.length(); i++) {
            String fid = ids.optString(i);
            if (!Crypt.fidOk(fid)) continue;
            if (new File(fdir(c), fid + ".bin").delete()) n++;
            new File(fdir(c), fid + ".meta").delete();
        }
        return n;
    }
    static synchronized void wipe(Context c) {
        File[] all = fdir(c).listFiles();
        if (all != null) for (File f : all) f.delete();
        new File(dir(c), "index.bin").delete();
        new File(dir(c), "index.bak").delete();
        clean(new File(c.getCacheDir(), "out"), 0);
        clean(tmpDir(c), 0);
        Log.add(c, "Vault: everything was deleted");
    }
    /** Removes files older than maxAge (0: all) under a folder. */
    static void clean(File d, long maxAge) {
        File[] all = d.listFiles();
        if (all == null) return;
        long now = System.currentTimeMillis();
        for (File f : all) {
            if (f.isDirectory()) { clean(f, maxAge); if (maxAge == 0 || now - f.lastModified() > maxAge) f.delete(); }
            else if (maxAge == 0 || now - f.lastModified() > maxAge) f.delete();
        }
    }

    // ------------------------------------------------------------------ bringing a document in
    /** What a file is, from its first bytes. */
    static String sniff(byte[] b, String hint) {
        if (b.length >= 4 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F') return "application/pdf";
        if (b.length >= 3 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8 && (b[2] & 0xff) == 0xFF) return "image/jpeg";
        if (b.length >= 4 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "image/png";
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[8] == 'W' && b[9] == 'E') return "image/webp";
        if (b.length >= 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') return "image/heic";
        if (hint != null && hint.startsWith("image/")) return hint;
        return "";
    }

    /**
     * Keeps a document: a PDF as it is (its pages counted), a picture turned the right way up and made no bigger
     * than 2400 px. Returns {fid, mime, name, pages, size, locked}. Throws with a plain message if it can't be kept.
     */
    static JSONObject keep(Context c, byte[] data, String hintMime, String name) throws Exception {
        String mime = sniff(data, hintMime);
        JSONObject m = new JSONObject();
        if ("application/pdf".equals(mime)) {
            int pages = 1;
            boolean locked = false;
            try { pages = Math.max(1, countPages(c, data)); } catch (SecurityException e) { locked = true; } catch (Exception e) { throw new IOException((name == null ? "That PDF" : name) + " couldn't be opened. It may be damaged."); }
            m.put("mime", mime).put("pages", pages).put("locked", locked);
        } else if (mime.startsWith("image/")) {
            data = normalise(data, 2400, 88);
            if (data == null) throw new IOException("That picture couldn't be read. Send it as a PDF or a JPEG.");
            mime = "image/jpeg";
            m.put("mime", mime).put("pages", 1);
        } else {
            throw new IOException((name == null ? "That file" : name) + " isn't a PDF or a picture, so it can't be kept here.");
        }
        m.put("name", name == null ? "" : name.replaceAll("[\\r\\n\\t]", " ").trim()).put("size", data.length).put("added", System.currentTimeMillis());
        String fid = put(c, data, m);
        m.put("fid", fid);
        return m;
    }

    /** A picture as JPEG, turned the right way up, at most px on its longest side. null if it isn't a picture. */
    static byte[] normalise(byte[] data, int px, int quality) {
        int deg = 0;
        try {
            // ExifInterface(InputStream) is Android 7+ (this app's minimum) but newer than the build's library: reached by reflection
            android.media.ExifInterface ex = (android.media.ExifInterface) android.media.ExifInterface.class.getConstructor(java.io.InputStream.class).newInstance(new ByteArrayInputStream(data));
            int o = ex.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL);
            deg = o == android.media.ExifInterface.ORIENTATION_ROTATE_90 ? 90 : o == android.media.ExifInterface.ORIENTATION_ROTATE_180 ? 180 : o == android.media.ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
        } catch (Exception e) { /* no rotation recorded */ }
        Bitmap bmp = decode(data, px);
        if (bmp == null) return null;
        float k = Math.min(1f, (float) px / Math.max(bmp.getWidth(), bmp.getHeight()));
        if (k < 1f || deg != 0) {
            Matrix mx = new Matrix();
            if (k < 1f) mx.postScale(k, k);
            if (deg != 0) mx.postRotate(deg);
            Bitmap r = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), mx, true);
            if (r != bmp) bmp.recycle();
            bmp = r;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out);
        bmp.recycle();
        return out.toByteArray();
    }

    static Bitmap decode(byte[] data, int px) {
        BitmapFactory.Options b = new BitmapFactory.Options();
        b.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, b);
        if (b.outWidth <= 0 || b.outHeight <= 0) return null;
        int sample = 1;
        while (Math.max(b.outWidth, b.outHeight) / (sample * 2) >= px) sample *= 2;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(data, 0, data.length, o);
    }

    /** A plain copy of a PDF for a moment, in the private cache, removed by the caller. */
    private static File tempPdf(Context c, byte[] data) throws IOException {
        File f = new File(tmpDir(c), Crypt.newFid() + ".pdf");
        FileOutputStream out = new FileOutputStream(f);
        try { out.write(data); } finally { out.close(); }
        return f;
    }

    static int countPages(Context c, byte[] data) throws Exception {
        File f = tempPdf(c, data);
        ParcelFileDescriptor pfd = null;
        PdfRenderer r = null;
        try {
            pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
            r = new PdfRenderer(pfd);
            return r.getPageCount();
        } finally {
            if (r != null) try { r.close(); } catch (Exception e) { /* ignore */ }
            if (pfd != null) try { pfd.close(); } catch (Exception e) { /* ignore */ }
            f.delete();
        }
    }

    // ------------------------------------------------------------------ pictures of the pages
    /**
     * Up to maxPages pictures (JPEG, base64) of the documents' pages, each at most maxPx, for the screen or for Claude.
     * {images:[{fid,page,b64,w,h}], total, errors:[plain sentences]}
     */
    static JSONObject pages(Context c, JSONArray ids, int maxPx, int maxPages) { return pages(c, ids, maxPx, maxPages, 0); }

    /**
     * The same, starting at page {@code from} (0-based, counted across the documents in order), so a long document can
     * be shown or read 20 pages at a time. "from" in the answer echoes it; "total" is every page of the documents.
     */
    static JSONObject pages(Context c, JSONArray ids, int maxPx, int maxPages, int from) {
        JSONObject out = new JSONObject();
        JSONArray imgs = new JSONArray(), errs = new JSONArray();
        int total = 0, skip = Math.max(0, from);
        maxPx = Math.max(160, Math.min(2400, maxPx));
        maxPages = Math.max(1, Math.min(20, maxPages));
        int quality = maxPx <= 400 ? 70 : 80;
        for (int i = 0; i < ids.length(); i++) {
            String fid = ids.optString(i);
            if (!Crypt.fidOk(fid)) continue;
            JSONObject m = meta(c, fid);
            String name = m.optString("name", "");
            int count = Math.max(1, m.optInt("pages", 1));
            total += count;
            if (imgs.length() >= maxPages) continue;
            if (skip >= count) { skip -= count; continue; }           // this document comes before the first page wanted
            int first = skip;
            skip = 0;
            try {
                byte[] data = get(c, fid);
                if ("application/pdf".equals(m.optString("mime")) || sniff(data, "").equals("application/pdf")) {
                    File f = tempPdf(c, data);
                    ParcelFileDescriptor pfd = null;
                    PdfRenderer r = null;
                    try {
                        pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
                        r = new PdfRenderer(pfd);
                        for (int p = first; p < r.getPageCount() && imgs.length() < maxPages; p++) {
                            PdfRenderer.Page pg = r.openPage(p);
                            float k = Math.min(3f, (float) maxPx / Math.max(pg.getWidth(), pg.getHeight()));
                            int w = Math.max(1, Math.round(pg.getWidth() * k)), h = Math.max(1, Math.round(pg.getHeight() * k));
                            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                            bmp.eraseColor(Color.WHITE);
                            pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                            pg.close();
                            imgs.put(img(fid, p, bmp, quality));
                            bmp.recycle();
                        }
                    } catch (SecurityException e) {
                        errs.put((name.isEmpty() ? "This PDF" : name) + " has a password, so the app can't show or read it. Share it to open it in a PDF app, or save it again without the password.");
                    } finally {
                        if (r != null) try { r.close(); } catch (Exception e) { /* ignore */ }
                        if (pfd != null) try { pfd.close(); } catch (Exception e) { /* ignore */ }
                        f.delete();
                    }
                } else {
                    Bitmap bmp = decode(data, maxPx);
                    if (bmp == null) { errs.put((name.isEmpty() ? "A picture" : name) + " couldn't be shown."); continue; }
                    float k = Math.min(1f, (float) maxPx / Math.max(bmp.getWidth(), bmp.getHeight()));
                    if (k < 1f) { Bitmap s = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(bmp.getWidth() * k)), Math.max(1, Math.round(bmp.getHeight() * k)), true); if (s != bmp) bmp.recycle(); bmp = s; }
                    imgs.put(img(fid, 0, bmp, quality));
                    bmp.recycle();
                }
            } catch (OutOfMemoryError e) {
                errs.put("The phone ran out of memory showing that. Try fewer pages.");
            } catch (Exception e) {
                errs.put((name.isEmpty() ? "A file" : name) + " couldn't be opened (" + e.getClass().getSimpleName() + ").");
            }
        }
        try { out.put("images", imgs); out.put("total", total); out.put("from", Math.max(0, from)); out.put("errors", errs); } catch (Exception e) { /* ignore */ }
        return out;
    }

    private static JSONObject img(String fid, int page, Bitmap bmp, int quality) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, b);
        JSONObject o = new JSONObject();
        o.put("fid", fid);
        o.put("page", page);
        o.put("w", bmp.getWidth());
        o.put("h", bmp.getHeight());
        o.put("b64", Base64.encodeToString(b.toByteArray(), Base64.NO_WRAP));
        return o;
    }

    // ------------------------------------------------------------------ backups through Crypt
    static Crypt.Source source(final Context c) {
        return new Crypt.Source() {
            @Override public List<String> fids() { return Vault.fids(c); }
            @Override public byte[] read(String fid) throws Exception { return get(c, fid); }
            @Override public String meta(String fid) { return Vault.meta(c, fid).toString(); }
        };
    }
    static Crypt.Sink sink(final Context c) {
        return new Crypt.Sink() {
            @Override public boolean has(String fid) { return Vault.has(c, fid); }
            @Override public void put(String fid, byte[] plain, String meta) throws Exception { putAs(c, fid, plain, meta); }
        };
    }
}
