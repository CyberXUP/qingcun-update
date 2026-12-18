package com.douyin.pocket;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.*;

/** A read grant covers one verified APK only, never a user-selected directory. */
public final class UpdateProvider extends ContentProvider {
    static final String APK = "application/vnd.android.package-archive";
    static Uri uri(Context c, String version) {
        return Uri.parse("content://" + c.getPackageName() + ".updates/" + UpdateFeed.fileName(version));
    }
    static File file(Context c, String version) {
        return new File(c.getCacheDir(), UpdateFeed.fileName(version));
    }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (!"r".equals(mode) || name == null || uri.getPathSegments().size() != 1
                || !name.matches("DouyinPocket-[0-9]{1,5}(\\.[0-9]{1,5}){2}-release\\.apk"))
            throw new FileNotFoundException();
        return ParcelFileDescriptor.open(new File(getContext().getCacheDir(), name), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return APK; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
