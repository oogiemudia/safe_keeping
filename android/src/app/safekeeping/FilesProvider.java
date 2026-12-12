package app.safekeeping;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

/**
 * Hands files to other apps, only for a moment and only when this app gives them a one-off permission:
 *  - content://app.safekeeping.files/camera/shot.jpg: the camera app writes the photo here (then it's sealed into the vault)
 *  - content://app.safekeeping.files/out/<token>/<name>: a plain copy of a document you chose to share, read-only,
 *    cleared within the hour.
 * Not exported: no app can open anything here without the permission that comes with that one intent.
 */
public class FilesProvider extends ContentProvider {
    static final String AUTHORITY = "app.safekeeping.files";

    @Override public boolean onCreate() { return true; }

    File fileFor(Uri u) {
        if (getContext() == null || u == null) return null;
        List<String> s = u.getPathSegments();
        try {
            File base;
            File f;
            if (s.size() == 2 && "camera".equals(s.get(0)) && "shot.jpg".equals(s.get(1))) {
                base = new File(getContext().getCacheDir(), "camera");
                f = new File(base, "shot.jpg");
            } else if (s.size() == 3 && "out".equals(s.get(0)) && s.get(1).matches("[0-9a-f]{32}")) {
                base = new File(new File(getContext().getCacheDir(), "out"), s.get(1));
                f = new File(base, s.get(2));
            } else return null;
            String b = base.getCanonicalPath() + File.separator;
            return f.getCanonicalPath().startsWith(b) ? f : null;
        } catch (Exception e) { return null; }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = fileFor(uri);
        if (f == null) throw new FileNotFoundException("Not here");
        boolean camera = "camera".equals(uri.getPathSegments().get(0));
        if (camera) {
            File d = f.getParentFile();
            if (d != null && !d.isDirectory()) d.mkdirs();
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_CREATE | (mode != null && mode.contains("t") ? ParcelFileDescriptor.MODE_TRUNCATE : 0));
        }
        if (mode != null && mode.contains("w")) throw new FileNotFoundException("Read only");
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String sel, String[] args, String order) {
        File f = fileFor(uri);
        if (f == null) return null;
        String[] cols = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
        }
        c.addRow(row);
        return c;
    }

    @Override public String getType(Uri uri) { return mime(uri.getLastPathSegment()); }
    static String mime(String name) {
        String n = name == null ? "" : name.toLowerCase();
        return n.endsWith(".pdf") ? "application/pdf" : n.endsWith(".jpg") || n.endsWith(".jpeg") ? "image/jpeg" : "application/octet-stream";
    }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
