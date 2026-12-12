package app.safekeeping;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.security.MessageDigest;

/**
 * A short summary for the family's other apps on this phone (Forever Home, Golden Nest and DG20 Care), and nothing else: how
 * many documents, how much of the mortgage pack is ready and what's missing, the next things to expire, how many
 * jobs are due. Never a document or a figure from one. Every call checks the caller is one of those apps, signed
 * with that app's own key. Read with ContentResolver.call("content://app.safekeeping.link", "get").
 */
public class LinkProvider extends ContentProvider {
    static final String OUT = "link-out.json";
    /** package → SHA-256 of its signing certificate */
    static final String[][] PEERS = {
        {"app.foreverhome", "289d8b28ce92732d7df39aea21b6b0e9d9221e852b286cf78dabc52b2e3a58af"},
        {"app.goldennest", "69c5d9905dbb16cfedd58abff4c44192a46ec5f76fea97f6abb10567a337447a"},
        {"app.dg20care", "d39f86ec179aee0ac6b199046517b40215ecfaf95c35e12aa57aa808876c1244"},
    };
    /** package → the authority of its own link provider */
    static final String[][] AUTH = {{"app.foreverhome", "app.foreverhome.link"}, {"app.goldennest", "app.goldennest.link"}, {"app.dg20care", "app.dg20care.link"}};

    @Override public boolean onCreate() { return true; }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (!"get".equals(method)) return null;
        if (!callerOk(getContext(), Binder.getCallingUid())) throw new SecurityException("Not one of the family's apps");
        Bundle out = new Bundle();
        out.putString("json", mine(getContext()));
        return out;
    }

    static boolean callerOk(Context c, int uid) {
        String[] pkgs = c.getPackageManager().getPackagesForUid(uid);
        if (pkgs == null) return false;
        for (String p : pkgs) for (String[] peer : PEERS) if (peer[0].equals(p) && signedBy(c, p, peer[1])) return true;
        return false;
    }

    @SuppressWarnings("deprecation")
    static boolean signedBy(Context c, String pkg, String cert) {
        byte[] want = Crypt.unhex(cert);
        if (want == null || want.length != 32) return false;
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            try {
                return (Boolean) PackageManager.class.getMethod("hasSigningCertificate", String.class, byte[].class, int.class)
                    .invoke(c.getPackageManager(), pkg, want, 1 /* CERT_INPUT_SHA256 */);
            } catch (Exception e) { /* fall back below */ }
        }
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
            if (pi.signatures == null || pi.signatures.length != 1) return false;
            return Crypt.hex(MessageDigest.getInstance("SHA-256").digest(pi.signatures[0].toByteArray())).equals(cert);
        } catch (Exception e) { return false; }
    }

    /** The page's summary, checked and stamped; kept until the next one replaces it. */
    static synchronized boolean put(Context c, String json, String version) {
        if (json == null || json.length() > 120000) return false;   // a summary plus the facts of up to 30 documents for the other apps to check
        try {
            JSONObject o = new JSONObject(json);
            o.put("at", System.currentTimeMillis());
            o.put("from", "Safe Keeping");
            o.put("app", version);
            File tmp = new File(c.getFilesDir(), OUT + ".tmp");
            FileOutputStream f = new FileOutputStream(tmp);
            f.write(o.toString().getBytes("UTF-8"));
            f.close();
            return tmp.renameTo(new File(c.getFilesDir(), OUT));
        } catch (Exception e) { return false; }
    }

    static synchronized String mine(Context c) {
        try { return new String(Vault.read(new File(c.getFilesDir(), OUT)), "UTF-8"); } catch (Exception e) { return null; }
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
