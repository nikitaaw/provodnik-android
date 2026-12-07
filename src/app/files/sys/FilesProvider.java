package app.files.sys;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Отдаёт файлы из общей памяти другим приложениям по content:// — без AndroidX
 * и без XML-описания путей: корень проверяется здесь.
 */
public class FilesProvider extends ContentProvider {

    public static final String AUTHORITY = "app.files.files";

    public static Uri uriFor(File f) {
        return Uri.parse("content://" + AUTHORITY + "/f" + Uri.encode(f.getAbsolutePath(), "/"));
    }

    public static String nameOf(Uri uri) {
        File f = fileFor(uri);
        return f == null ? null : f.getName();
    }

    private static File fileFor(Uri uri) {
        String path = uri.getPath();
        if (path == null || !path.startsWith("/f/")) return null;
        File f = new File(path.substring(2));
        try {
            String root = Environment.getExternalStorageDirectory().getCanonicalPath();
            String canon = f.getCanonicalPath();
            if (!canon.equals(root) && !canon.startsWith(root + File.separator)) return null;
            return new File(canon);
        } catch (Exception e) {
            return null;
        }
    }

    public static String mimeOf(File f) {
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && dot < name.length() - 1) {
            String ext = name.substring(dot + 1).toLowerCase();
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (mime != null) return mime;
        }
        return "application/octet-stream";
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri uri) {
        File f = fileFor(uri);
        if (f == null || f.isDirectory()) return null;
        return mimeOf(f);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        File f = fileFor(uri);
        if (f == null) return null;
        String[] cols = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
            else row[i] = null;
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = fileFor(uri);
        if (f == null || !f.exists() || f.isDirectory()) throw new FileNotFoundException(uri.toString());
        int flags;
        if ("w".equals(mode)) flags = ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_CREATE;
        else if ("wt".equals(mode)) flags = ParcelFileDescriptor.MODE_WRITE_ONLY
                | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE;
        else if ("rw".equals(mode)) flags = ParcelFileDescriptor.MODE_READ_WRITE;
        else if ("rwt".equals(mode)) flags = ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_TRUNCATE;
        else flags = ParcelFileDescriptor.MODE_READ_ONLY;
        return ParcelFileDescriptor.open(f, flags);
    }

    @Override
    public AssetFileDescriptor openAssetFile(Uri uri, String mode) throws FileNotFoundException {
        ParcelFileDescriptor fd = openFile(uri, mode);
        return fd == null ? null : new AssetFileDescriptor(fd, 0, AssetFileDescriptor.UNKNOWN_LENGTH);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("только чтение");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("только чтение");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("только чтение");
    }
}
