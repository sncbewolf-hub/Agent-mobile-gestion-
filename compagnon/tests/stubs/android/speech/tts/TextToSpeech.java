package android.speech.tts;
import android.content.Context; import android.os.Bundle; import java.util.Locale;
public class TextToSpeech {
  public static final int SUCCESS=0, QUEUE_FLUSH=0, QUEUE_ADD=1;
  public interface OnInitListener { void onInit(int status); }
  public TextToSpeech(Context c,OnInitListener l){}
  public int setLanguage(Locale locale){return 0;}
  public int setPitch(float pitch){return 0;}
  public int setSpeechRate(float rate){return 0;}
  public int speak(CharSequence text,int mode,Bundle params,String utteranceId){return 0;}
  public int stop(){return 0;}
  public void shutdown(){}
}
