package android.content;
import android.content.res.Resources;
public class Context {
  public static final int MODE_PRIVATE=0;
  public static final String INPUT_METHOD_SERVICE="input_method";
  public Context getApplicationContext(){return this;}
  public SharedPreferences getSharedPreferences(String name,int mode){return null;}
  public Object getSystemService(String name){return null;}
  public ContentResolver getContentResolver(){return null;}
  public Resources getResources(){return null;}
  public int checkSelfPermission(String p){return 0;}
}
