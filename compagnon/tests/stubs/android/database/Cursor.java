package android.database;
public interface Cursor { boolean moveToNext(); boolean moveToFirst(); long getLong(int i); int getInt(int i); String getString(int i); void close(); }
