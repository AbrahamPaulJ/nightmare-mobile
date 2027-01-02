package com.abrah.gpucheck;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/** Hands the one picture, and nothing else, to the app it is shared with. */
public class Picture extends ContentProvider {
    private File file() {
        return new File(getContext().getFilesDir(), "picture.png");
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("read only");
        return ParcelFileDescriptor.open(file(), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri u, String[] what, String where, String[] args, String order) {
        String[] w = what == null ? new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : what;
        Object[] r = new Object[w.length];
        for (int i = 0; i < w.length; i++) r[i] = w[i].equals(OpenableColumns.DISPLAY_NAME) ? "gpu-check.png" : w[i].equals(OpenableColumns.SIZE) ? file().length() : null;
        MatrixCursor c = new MatrixCursor(w);
        c.addRow(r);
        return c;
    }

    @Override
    public String getType(Uri u) {
        return "image/png";
    }

    @Override
    public Uri insert(Uri u, ContentValues v) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri u, ContentValues v, String w, String[] a) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri u, String w, String[] a) {
        throw new UnsupportedOperationException();
    }
}
