package android.graphics;

import java.io.InputStream;

/** Stub de compilation : juste ce que Compagnon utilise. */
public class BitmapFactory {
    public static class Options {
        public boolean inJustDecodeBounds;
        public int inSampleSize;
        public int outWidth;
        public int outHeight;
    }
    public static Bitmap decodeStream(InputStream in) { return null; }
    public static Bitmap decodeStream(InputStream in, Rect pad, Options options) { return null; }
}
