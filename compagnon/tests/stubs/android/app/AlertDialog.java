package android.app;
import android.content.Context; import android.content.DialogInterface;
public class AlertDialog {
  public static class Builder {
    public Builder(Context c){}
    public Builder setMessage(String m){return this;}
    public Builder setPositiveButton(String t,DialogInterface.OnClickListener l){return this;}
    public Builder setNegativeButton(String t,DialogInterface.OnClickListener l){return this;}
    public AlertDialog show(){return null;}
  }
}
