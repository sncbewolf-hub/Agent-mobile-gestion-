package android.app;
import android.content.Context; import android.content.Intent; import android.os.Bundle; import android.view.View;
import android.view.Window;
public class Activity extends Context {
  public static final int RESULT_OK=-1;
  protected void onCreate(Bundle b){}
  protected void onResume(){}
  protected void onPause(){}
  protected void onDestroy(){}
  protected void onActivityResult(int req,int res,Intent data){}
  public void onRequestPermissionsResult(int code,String[] permissions,int[] results){}
  public void setContentView(int layout){}
  public Window getWindow(){return new Window();}
  public View findViewById(int id){return null;}
  public void startActivity(Intent i){}
  public void startActivityForResult(Intent i,int code){}
  public void requestPermissions(String[] permissions,int code){}
  public void finish(){}
}
