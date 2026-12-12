package app.safekeeping;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** JVM checks for the encryption and backups: java -cp out/c:android/test/lib/org-json.jar:$ANDROID_JAR app.safekeeping.CryptTest */
public class CryptTest {
    static int pass, fail;
    static void ok(boolean c, String what) { if (c) pass++; else { fail++; System.out.println("FAIL: " + what); } }
    interface Run { void run() throws Exception; }
    static boolean throwsIt(Run r, Class<?> want) { try { r.run(); return false; } catch (Exception e) { return want == null || want.isInstance(e); } }

    public static void main(String[] a) throws Exception {
        final byte[] key = Crypt.random(32), other = Crypt.random(32);
        final byte[] plain = "Payslip: gross 2,500.00".getBytes("UTF-8");

        // sealing
        final byte[] s1 = Crypt.seal(key, plain, "aaaa"), s2 = Crypt.seal(key, plain, "aaaa");
        ok(!Arrays.equals(s1, s2), "same file sealed twice looks different (fresh nonce)");
        ok(s1.length == plain.length + 28, "nonce and tag add 28 bytes");
        ok(Arrays.equals(Crypt.open(key, s1, "aaaa"), plain), "opens with the right key and name");
        ok(throwsIt(new Run() { public void run() throws Exception { Crypt.open(other, s1, "aaaa"); } }, null), "wrong key refused");
        ok(throwsIt(new Run() { public void run() throws Exception { Crypt.open(key, s1, "bbbb"); } }, null), "a file swapped under another name is refused");
        final byte[] bent = s1.clone(); bent[bent.length - 5] ^= 1;
        ok(throwsIt(new Run() { public void run() throws Exception { Crypt.open(key, bent, "aaaa"); } }, null), "a changed byte is refused");
        ok(throwsIt(new Run() { public void run() throws Exception { Crypt.open(key, new byte[10], "aaaa"); } }, null), "too short refused");
        ok(Crypt.fidOk(Crypt.newFid()) && !Crypt.fidOk("../index") && !Crypt.fidOk("ABCDEF0123456789abcdef0123456789") && !Crypt.fidOk(null), "file ids: 32 lower-case hex only");

        // PBKDF2 gives the same as the JDK's own
        byte[] salt = Crypt.random(16);
        for (String pw : new String[]{"a long enough pw", "naïve pässwörd £€ 汉字"}) {
            byte[] mine = Crypt.pbkdf2(pw, salt, 5000, 32);
            byte[] jdk = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec(pw.toCharArray(), salt, 5000, 256)).getEncoded();
            ok(Arrays.equals(mine, jdk), "PBKDF2 matches the JDK for " + pw);
        }
        byte[] l48 = Crypt.pbkdf2("pw", salt, 100, 48), l48j = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec("pw".toCharArray(), salt, 100, 384)).getEncoded();
        ok(Arrays.equals(l48, l48j), "PBKDF2 longer than one block");
        ok(throwsIt(new Run() { public void run() throws Exception { Crypt.pbkdf2("", new byte[16], 10, 32); } }, null), "empty password refused");
        long t0 = System.nanoTime(); Crypt.pbkdf2("timing test pw", salt, Crypt.ROUNDS, 32);
        System.out.println("  (" + Crypt.ROUNDS + " rounds took " + (System.nanoTime() - t0) / 1000000 + " ms here)");

        // a backup and its restore
        final Map<String, byte[]> files = new HashMap<String, byte[]>();
        final Map<String, String> metas = new HashMap<String, String>();
        for (int i = 0; i < 5; i++) { String f = Crypt.newFid(); byte[] d = new byte[1000 + i * 70000]; Crypt.RNG.nextBytes(d); files.put(f, d); metas.put(f, "{\"mime\":\"application/pdf\",\"pages\":" + (i + 1) + "}"); }
        final String broken = Crypt.newFid(); files.put(broken, null);
        Crypt.Source src = new Crypt.Source() {
            public List<String> fids() { List<String> l = new ArrayList<String>(files.keySet()); l.add("../../etc"); return l; }
            public byte[] read(String fid) throws Exception { byte[] d = files.get(fid); if (d == null) throw new Exception("unreadable"); return d; }
            public String meta(String fid) { return metas.get(fid); }
        };
        String index = "{\"v\":1,\"docs\":[{\"id\":\"a\",\"title\":\"Passport\"}]}";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int n = Crypt.writeBackup(out, "correct horse battery", index, src, 2000);
        final byte[] bk = out.toByteArray();
        ok(n == 5, "every readable file goes in, a broken one and a bad id don't: " + n);
        ok(!new String(bk, "ISO-8859-1").contains("Passport"), "nothing readable inside the backup file");

        final Map<String, byte[]> got = new HashMap<String, byte[]>();
        final Map<String, String> gotMeta = new HashMap<String, String>();
        final Crypt.Sink sink = new Crypt.Sink() {
            public boolean has(String fid) { return got.containsKey(fid); }
            public void put(String fid, byte[] p, String m) { got.put(fid, p); gotMeta.put(fid, m); }
        };
        Crypt.Result r = Crypt.readBackup(new ByteArrayInputStream(bk), "correct horse battery", sink);
        ok(r.files == 5 && r.skipped == 0 && index.equals(r.index), "restore gives back the index and every file");
        boolean same = true;
        for (String f : got.keySet()) same &= Arrays.equals(got.get(f), files.get(f)) && metas.get(f).equals(gotMeta.get(f));
        ok(same, "every file and its details come back exactly");
        Crypt.Result again = Crypt.readBackup(new ByteArrayInputStream(bk), "correct horse battery", sink);
        ok(again.files == 0 && again.skipped == 5, "restoring twice adds nothing");
        ok(throwsIt(new Run() { public void run() throws Exception { Crypt.readBackup(new ByteArrayInputStream(bk), "wrong password!!", sink); } }, Crypt.BadPassword.class), "wrong password: says so");
        ok(throwsIt(new Run() { public void run() throws Exception { Crypt.readBackup(new ByteArrayInputStream("not a zip".getBytes()), "x", sink); } }, Crypt.NotBackup.class), "not a backup: says so");

        // a zip that pretends to be a backup but has tampered contents
        ByteArrayOutputStream t = new ByteArrayOutputStream();
        ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(bk));
        ZipOutputStream zout = new ZipOutputStream(t);
        ZipEntry e;
        String target = null;
        while ((e = zin.getNextEntry()) != null) {
            byte[] d = Crypt.readAll(zin, 1 << 26);
            String name = e.getName();
            if (target == null && name.startsWith("f/")) { target = name; d[d.length - 1] ^= 1; }
            zout.putNextEntry(new ZipEntry(name)); zout.write(d); zout.closeEntry();
        }
        zout.close();
        final byte[] tampered = t.toByteArray();
        final Map<String, byte[]> got2 = new HashMap<String, byte[]>();
        ok(throwsIt(new Run() { public void run() throws Exception { Crypt.readBackup(new ByteArrayInputStream(tampered), "correct horse battery", new Crypt.Sink() {
            public boolean has(String fid) { return false; }
            public void put(String fid, byte[] p, String m) { got2.put(fid, p); }
        }); } }, null), "a tampered file in a backup is refused");

        ok(Crypt.hex(Crypt.unhex("00ff10")).equals("00ff10") && Crypt.unhex("xyz") == null, "hex both ways");

        System.out.println("CryptTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
