package android.widget;
import android.view.View;
public class LinearLayout extends View {
  public static class LayoutParams { public static final int WRAP_CONTENT=-2,MATCH_PARENT=-1;
    public int gravity,topMargin,leftMargin,rightMargin;
    public LayoutParams(int w,int h){} }
  public void addView(View child){}
}
