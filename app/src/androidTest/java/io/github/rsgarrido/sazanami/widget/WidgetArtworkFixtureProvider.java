package io.github.rsgarrido.sazanami.widget;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Objects;

/** Synthetic original art served from the test APK, as a separate document provider would. */
public final class WidgetArtworkFixtureProvider extends ContentProvider {
    private static final String AUTHORITY = "io.github.rsgarrido.sazanami.test.widget.artwork";

    public static Uri uri(String file) {
        return Uri.parse("content://" + AUTHORITY + "/" + file);
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) {
        return "rotated".equals(uri.getLastPathSegment()) ? "image/jpeg" : "image/png";
    }

    @Override
    public synchronized ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        boolean rotated = "rotated".equals(name);
        if (!"r".equals(mode) || !AUTHORITY.equals(uri.getAuthority()) || uri.getPathSegments().size() != 1
                || (!"high".equals(name) && !"small".equals(name) && !"corrupt".equals(name) && !rotated)) {
            throw new FileNotFoundException("Unknown widget image");
        }
        File file = new File(Objects.requireNonNull(getContext()).getCacheDir(), "widget-fixture-" + name);
        if (!file.isFile()) {
            try {
                try (FileOutputStream output = new FileOutputStream(file)) {
                    if ("corrupt".equals(name)) {
                        output.write(new byte[] { 0, 1, 2, 3 });
                    } else {
                        boolean large = "high".equals(name);
                        Bitmap image = Bitmap.createBitmap(
                                large ? 1600 : 120, large ? 1000 : 80, Bitmap.Config.ARGB_8888);
                        try {
                            image.eraseColor(Color.BLUE);
                            Bitmap.CompressFormat format = rotated ? Bitmap.CompressFormat.JPEG : Bitmap.CompressFormat.PNG;
                            if (!image.compress(format, 100, output)) {
                                throw new IOException("Unable to encode widget test image");
                            }
                        } finally {
                            image.recycle();
                        }
                    }
                }
                if (rotated) {
                    ExifInterface exif = new ExifInterface(file.getAbsolutePath());
                    exif.setAttribute(ExifInterface.TAG_ORIENTATION, String.valueOf(ExifInterface.ORIENTATION_ROTATE_90));
                    exif.saveAttributes();
                }
            } catch (IOException error) {
                file.delete();
                throw new FileNotFoundException("Unable to create widget image fixture");
            }
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        return null;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int update(Uri uri, ContentValues values, String where, String[] args) { return 0; }
    @Override public int delete(Uri uri, String where, String[] args) { return 0; }
}
