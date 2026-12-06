package android.widget;
import android.content.Context; import android.graphics.Typeface; import android.view.KeyEvent; import android.view.View;
public class TextView extends View {
  public interface OnEditorActionListener { boolean onEditorAction(TextView view,int actionId,KeyEvent event); }
  public TextView(){} public TextView(Context c){}
  public void setText(CharSequence text){}
  public CharSequence getText(){return "";}
  public void setTextSize(float size){}
  public void setTextColor(int color){}
  public void setTypeface(Typeface tf,int style){}
  public void setOnEditorActionListener(OnEditorActionListener l){}
}
