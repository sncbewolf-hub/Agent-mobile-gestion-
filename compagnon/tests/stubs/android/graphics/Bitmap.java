package android.graphics;

import java.io.OutputStream;

/** Stub de compilation : juste ce que Compagnon utilise. */
public class Bitmap {
    public enum CompressFormat { JPEG, PNG, WEBP }
    public int getWidth() { return 0; }
    public int getHeight() { return 0; }
    public boolean compress(CompressFormat format, int quality, OutputStream out) { return true; }
    public void recycle() { }
    public static Bitmap createScaledBitmap(Bitmap src, int w, int h, boolean filter) { return src; }
}
