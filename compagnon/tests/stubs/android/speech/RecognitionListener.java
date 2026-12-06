package android.speech;
import android.os.Bundle;
public interface RecognitionListener {
  void onReadyForSpeech(Bundle params); void onBeginningOfSpeech(); void onRmsChanged(float rms);
  void onBufferReceived(byte[] buffer); void onEndOfSpeech(); void onError(int error);
  void onResults(Bundle results); void onPartialResults(Bundle partial); void onEvent(int type,Bundle params);
}
