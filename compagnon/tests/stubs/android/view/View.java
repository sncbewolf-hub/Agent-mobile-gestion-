package android.view;
import android.graphics.drawable.Drawable;
public class View {
  public static final int VISIBLE=0,INVISIBLE=4,GONE=8,FOCUS_DOWN=130;
  public interface OnClickListener { void onClick(View view); }
  public void setOnClickListener(OnClickListener l){}
  public void setVisibility(int v){}
  public void setEnabled(boolean e){}
  public void setPadding(int l,int t,int r,int b){}
  public void setBackgroundResource(int res){}
  public void setLayoutParams(Object params){}
  public boolean post(Runnable r){r.run();return true;}
  public Object getWindowToken(){return null;}
  public Drawable getDrawable(){return null;}
  public interface OnLongClickListener { boolean onLongClick(View v); }
  public void setOnLongClickListener(OnLongClickListener l){}
}
