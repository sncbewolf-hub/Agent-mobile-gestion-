package android.database.sqlite;
import android.content.ContentValues; import android.database.Cursor;
public class SQLiteDatabase {
  public static final int CONFLICT_IGNORE=4;
  public void execSQL(String sql){}
  public long insert(String table,String n,ContentValues v){return 0;}
  public long insertWithOnConflict(String table,String n,ContentValues v,int conflict){return 0;}
  public Cursor rawQuery(String sql,String[] args){return null;}
  public void execSQL(String sql, Object[] args){}
}
