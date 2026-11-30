package com.j.joker.mobile;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.UUID;

/** 系统分享仅授予收件应用临时读取单张战绩图的权限。 */
public final class ShareImageProvider extends ContentProvider {
    static Uri publish(Context context, String image) throws IOException {
        File dir = new File(context.getCacheDir(), "result-shares");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法建立图片缓存");
        File[] cached = dir.listFiles();
        if (cached != null) for (File file : cached) {
            if (file.lastModified() < System.currentTimeMillis() - 86400000L) file.delete();
        }
        File output = new File(dir, UUID.randomUUID() + ".png");
        try (FileInputStream in = new FileInputStream(image); FileOutputStream out = new FileOutputStream(output)) {
            byte[] buffer = new byte[32768];
            int length;
            while ((length = in.read(buffer)) != -1) out.write(buffer, 0, length);
        }
        return new Uri.Builder().scheme("content").authority(context.getPackageName() + ".shares")
                .appendPath(output.getName()).build();
    }

    private File file(Uri uri) {
        String name = uri.getLastPathSegment();
        if (uri.getPathSegments().size() != 1 || name == null || !name.matches("[a-f0-9-]{36}\\.png"))
            throw new IllegalArgumentException("无效的分享图片");
        return new File(new File(getContext().getCacheDir(), "result-shares"), name);
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "image/png"; }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] columns, String selection, String[] args, String order) {
        File f = file(uri);
        String[] selected = columns == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : columns;
        MatrixCursor cursor = new MatrixCursor(selected);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String c : selected) row.add(OpenableColumns.SIZE.equals(c) ? (Object)f.length() :
                OpenableColumns.DISPLAY_NAME.equals(c) ? "强运战绩.png" : null);
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException(); }
}
