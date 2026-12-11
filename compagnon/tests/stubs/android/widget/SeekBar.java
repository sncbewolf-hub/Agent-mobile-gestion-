package android.widget;
import android.view.View;
public class SeekBar extends View {
  public interface OnSeekBarChangeListener { void onProgressChanged(SeekBar bar,int value,boolean fromUser);
    void onStartTrackingTouch(SeekBar bar); void onStopTrackingTouch(SeekBar bar); }
  public void setOnSeekBarChangeListener(OnSeekBarChangeListener l){}
  public int getProgress(){return 0;}
  public void setProgress(int value){}
}
