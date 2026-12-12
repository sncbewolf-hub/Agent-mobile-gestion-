package android.content;
import android.net.Uri;
public class Intent {
  public static final String ACTION_OPEN_DOCUMENT="android.intent.action.OPEN_DOCUMENT";
  public static final String ACTION_GET_CONTENT="android.intent.action.GET_CONTENT";
  public static final String CATEGORY_OPENABLE="android.intent.category.OPENABLE";
  public static final int FLAG_GRANT_READ_URI_PERMISSION=1;
  public Intent(){} public Intent(String action){} public Intent(Context from,Class<?> target){}
  public Intent addCategory(String c){return this;}
  public Intent setType(String t){return this;}
  public Intent addFlags(int f){return this;}
  public Intent putExtra(String k,String v){return this;}
  public Intent putExtra(String k,boolean v){return this;}
  public Uri getData(){return null;}
  public ClipData getClipData(){return null;}
  public static class ClipData {
    public int getItemCount(){return 0;}
    public Item getItemAt(int i){return null;}
    public static class Item { public Uri getUri(){return null;} }
  }
}
