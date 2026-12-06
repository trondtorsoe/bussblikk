package no.entursanntid.android;

import android.content.ContentProvider;
import android.content.Context;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import javax.net.ssl.HttpsURLConnection;

public final class UpdateApk extends ContentProvider {
    private static final String MIME = "application/vnd.android.package-archive";
    private static final String FILE = "bussblikk-update.apk";
    private static final long MAX_SIZE = 32L * 1024 * 1024;

    static Intent download(Context context, ReleaseUpdate update) throws IOException {
        File partial = File.createTempFile("bussblikk-", ".apk", context.getCacheDir());
        try {
            download(new URL(update.downloadUrl()), partial);
            PackageInfo archive = context.getPackageManager().getPackageArchiveInfo(partial.getPath(), 0);
            if (archive == null || !context.getPackageName().equals(archive.packageName)
                    || !update.version().equals(archive.versionName)) {
                throw new IOException("APK-en stemmer ikke med utgivelsen");
            }
            Files.move(partial.toPath(), file(context).toPath(), StandardCopyOption.REPLACE_EXISTING);
            Uri uri = Uri.parse("content://" + context.getPackageName() + ".updates/" + FILE);
            return new Intent(Intent.ACTION_VIEW).setDataAndType(uri, MIME)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } finally {
            Files.deleteIfExists(partial.toPath());
        }
    }

    private static void download(URL url, File partial) throws IOException {
        long deadline = SystemClock.elapsedRealtime() + 60_000;
        for (int redirects = 0; redirects < 5; redirects++) {
            if (!"https".equals(url.getProtocol())) throw new IOException("Ugyldig nedlastingsadresse");
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(10_000);
            try {
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("Mangler nedlastingsadresse");
                    url = new URL(url, location);
                    continue;
                }
                long expectedSize = connection.getContentLengthLong();
                if (status != 200 || expectedSize > MAX_SIZE) throw new IOException("Ugyldig nedlasting");
                try (var in = connection.getInputStream(); var out = new FileOutputStream(partial)) {
                    byte[] buffer = new byte[16384];
                    long size = 0;
                    for (int count; (count = in.read(buffer)) != -1;) {
                        size += count;
                        if (size > MAX_SIZE || SystemClock.elapsedRealtime() > deadline
                                || Thread.currentThread().isInterrupted()) throw new IOException("Nedlastingen ble avbrutt");
                        out.write(buffer, 0, count);
                    }
                    if (size == 0 || (expectedSize >= 0 && size != expectedSize)) {
                        throw new IOException("Ufullstendig nedlasting");
                    }
                }
                return;
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("For mange videresendinger");
    }

    private static File file(Context context) {
        return new File(context.getCacheDir(), FILE);
    }

    private void checkUri(Uri uri) {
        if (!("/" + FILE).equals(uri.getPath())) throw new IllegalArgumentException("Ukjent fil");
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { checkUri(uri); return MIME; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        checkUri(uri);
        if (!"r".equals(mode)) throw new FileNotFoundException("Filen er skrivebeskyttet");
        return ParcelFileDescriptor.open(file(getContext()), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        checkUri(uri);
        String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor result = new MatrixCursor(columns, 1);
        MatrixCursor.RowBuilder row = result.newRow();
        for (String column : columns) {
            if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add(FILE);
            else if (OpenableColumns.SIZE.equals(column)) row.add(file(getContext()).length());
            else row.add(null);
        }
        return result;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
