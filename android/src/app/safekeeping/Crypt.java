package app.safekeeping;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The encryption, with no Android in it so a computer can test it (android/test/CryptTest.java).
 *  - Every file and the index are sealed with AES-256-GCM under the vault's data key, with the file's own name as
 *    associated data, so a sealed file can't be swapped for another or changed without it being noticed.
 *  - A backup is a zip: a plain header (salt, rounds, a password check), then the index, each file's details and each
 *    file, every one sealed under a key made from the owner's password with PBKDF2-HMAC-SHA256.
 */
final class Crypt {
    private Crypt() {}
    static final Charset UTF8 = Charset.forName("UTF-8");
    static final SecureRandom RNG = new SecureRandom();
    static final String FORMAT = "safekeeping-backup";
    static final int ROUNDS = 600000;               // PBKDF2-HMAC-SHA256 rounds for new backups (OWASP's figure)
    static final long MAX_ENTRY = 60L * 1024 * 1024;  // no single file in a backup is bigger than this

    static byte[] random(int n) { byte[] b = new byte[n]; RNG.nextBytes(b); return b; }

    static String newFid() { return hex(random(16)); }
    static boolean fidOk(String fid) { return fid != null && fid.matches("[0-9a-f]{32}"); }

    /** AES-256-GCM: 12-byte random nonce, then the ciphertext with its 16-byte tag. */
    static byte[] seal(byte[] key, byte[] plain, String aad) throws GeneralSecurityException {
        byte[] iv = random(12);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        if (aad != null) c.updateAAD(aad.getBytes(UTF8));
        byte[] ct = c.doFinal(plain);
        byte[] out = new byte[12 + ct.length];
        System.arraycopy(iv, 0, out, 0, 12);
        System.arraycopy(ct, 0, out, 12, ct.length);
        return out;
    }

    static byte[] open(byte[] key, byte[] blob, String aad) throws GeneralSecurityException {
        if (blob == null || blob.length < 28) throw new GeneralSecurityException("too short");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, blob, 0, 12));
        if (aad != null) c.updateAAD(aad.getBytes(UTF8));
        return c.doFinal(blob, 12, blob.length - 12);
    }

    /** PBKDF2 with HMAC-SHA256, written out because older phones lack the built-in one. Same answer as the JDK's. */
    static byte[] pbkdf2(String password, byte[] salt, int rounds, int len) throws GeneralSecurityException {
        if (password == null || password.isEmpty()) throw new GeneralSecurityException("no password");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(password.getBytes(UTF8), "HmacSHA256"));
        byte[] out = new byte[len];
        int blocks = (len + 31) / 32;
        for (int b = 1; b <= blocks; b++) {
            mac.update(salt);
            mac.update(new byte[]{(byte) (b >>> 24), (byte) (b >>> 16), (byte) (b >>> 8), (byte) b});
            byte[] u = mac.doFinal(), t = u.clone();
            for (int i = 1; i < rounds; i++) {
                u = mac.doFinal(u);
                for (int k = 0; k < t.length; k++) t[k] ^= u[k];
            }
            System.arraycopy(t, 0, out, (b - 1) * 32, Math.min(32, len - (b - 1) * 32));
        }
        return out;
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) { s.append(Character.forDigit((x >> 4) & 15, 16)); s.append(Character.forDigit(x & 15, 16)); }
        return s.toString();
    }
    static byte[] unhex(String h) {
        if (h == null || h.length() % 2 != 0 || !h.matches("[0-9a-fA-F]*")) return null;
        byte[] b = new byte[h.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        return b;
    }

    static byte[] readAll(InputStream in, long max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > max) throw new IOException("too big");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    // ------------------------------------------------------------------ backups
    /** Where a backup's files come from: the vault, read back as plain bytes, with each file's details. */
    interface Source {
        List<String> fids();
        byte[] read(String fid) throws Exception;
        String meta(String fid) throws Exception;
    }
    /** Where a restore puts each file. */
    interface Sink {
        boolean has(String fid);
        void put(String fid, byte[] plain, String meta) throws Exception;
    }
    static final class BadPassword extends Exception { BadPassword() { super("That password doesn't open this backup"); } }
    static final class NotBackup extends Exception { NotBackup() { super("That file isn't a Safe Keeping backup"); } }
    static final class Result { String index; int files, skipped; }

    /** Writes a whole backup; returns how many files went in. */
    static int writeBackup(OutputStream os, String password, String index, Source src, int rounds) throws Exception {
        byte[] salt = random(16), key = pbkdf2(password, salt, rounds, 32);
        ZipOutputStream z = new ZipOutputStream(os);
        z.setLevel(0);                                        // sealed data doesn't compress
        JSONObject h = new JSONObject();
        h.put("format", FORMAT);
        h.put("v", 1);
        h.put("kdf", "pbkdf2-sha256");
        h.put("rounds", rounds);
        h.put("salt", hex(salt));
        h.put("check", hex(seal(key, FORMAT.getBytes(UTF8), "check")));
        put(z, "safekeeping.json", h.toString().getBytes(UTF8));
        put(z, "index.bin", seal(key, (index == null ? "" : index).getBytes(UTF8), "index.bin"));
        int n = 0;
        for (String fid : src.fids()) {
            if (!fidOk(fid)) continue;
            byte[] plain;
            String meta;
            try { plain = src.read(fid); meta = src.meta(fid); } catch (Exception e) { continue; }   // an unreadable file is left out, not the whole backup
            put(z, "m/" + fid, seal(key, (meta == null ? "{}" : meta).getBytes(UTF8), "m/" + fid));
            put(z, "f/" + fid, seal(key, plain, "f/" + fid));
            n++;
        }
        z.finish();
        z.flush();
        return n;
    }

    private static void put(ZipOutputStream z, String name, byte[] data) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(data);
        z.closeEntry();
    }

    /** Reads a backup: checks the password first, then hands each file it doesn't already have to the sink. */
    static Result readBackup(InputStream is, String password, Sink sink) throws Exception {
        ZipInputStream z = new ZipInputStream(is);
        ZipEntry e = z.getNextEntry();
        if (e == null || !"safekeeping.json".equals(e.getName())) throw new NotBackup();
        JSONObject h;
        try { h = new JSONObject(new String(readAll(z, 65536), UTF8)); } catch (Exception x) { throw new NotBackup(); }
        if (!FORMAT.equals(h.optString("format")) || h.optInt("v") != 1) throw new NotBackup();
        int rounds = h.optInt("rounds", 0);
        byte[] salt = unhex(h.optString("salt")), check = unhex(h.optString("check"));
        if (rounds < 1000 || rounds > 10000000 || salt == null || check == null) throw new NotBackup();
        byte[] key = pbkdf2(password, salt, rounds, 32);
        try { open(key, check, "check"); } catch (GeneralSecurityException x) { throw new BadPassword(); }
        Result r = new Result();
        Map<String, String> metas = new HashMap<String, String>();
        while ((e = z.getNextEntry()) != null) {
            String name = e.getName();
            byte[] data = readAll(z, MAX_ENTRY + 64);
            if ("index.bin".equals(name)) r.index = new String(open(key, data, name), UTF8);
            else if (name.startsWith("m/") && fidOk(name.substring(2))) metas.put(name.substring(2), new String(open(key, data, name), UTF8));
            else if (name.startsWith("f/") && fidOk(name.substring(2))) {
                String fid = name.substring(2);
                if (sink.has(fid)) { r.skipped++; continue; }
                sink.put(fid, open(key, data, name), metas.get(fid));
                r.files++;
            }
        }
        return r;
    }
}
