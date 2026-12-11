package android.content;
import java.util.Map;
public interface SharedPreferences {
  Map<String,?> getAll();
  interface Editor { Editor putString(String k,String v); void apply(); }
  Editor edit();
}
