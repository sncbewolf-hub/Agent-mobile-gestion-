package android.graphics;

/** Stub de compilation : juste ce que Compagnon utilise. */
public final class ImageDecoder {
    public static final int ALLOCATOR_SOFTWARE = 1;

    public static final class Source { }

    public static final class ImageInfo {
        public android.util.Size getSize() { return null; }
    }

    public interface OnHeaderDecodedListener {
        void onHeaderDecoded(ImageDecoder decodeur, ImageInfo info, Source source);
    }

    public static Source createSource(android.content.ContentResolver resolver,
            android.net.Uri uri) {
        return null;
    }

    public static Bitmap decodeBitmap(Source source, OnHeaderDecodedListener listener) {
        return null;
    }

    public void setAllocator(int allocator) { }

    public void setTargetSize(int largeur, int hauteur) { }
}
