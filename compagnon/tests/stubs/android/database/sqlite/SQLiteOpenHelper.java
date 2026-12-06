package android.database.sqlite;
import android.content.Context;
public abstract class SQLiteOpenHelper {
  public SQLiteOpenHelper(Context c,String name,Object factory,int version){}
  public abstract void onCreate(SQLiteDatabase db);
  public abstract void onUpgrade(SQLiteDatabase db,int from,int to);
  public SQLiteDatabase getWritableDatabase(){return null;}
  public SQLiteDatabase getReadableDatabase(){return null;}
  public void close(){}
}
