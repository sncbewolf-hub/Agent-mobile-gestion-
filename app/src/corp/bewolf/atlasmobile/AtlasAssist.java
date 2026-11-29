package corp.bewolf.atlasmobile;
import android.accessibilityservice.*;
import android.view.accessibility.*;
import android.graphics.*;
import android.hardware.HardwareBuffer;
import android.os.*;
import android.app.KeyguardManager;
import android.view.Display;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Pilotage par accessibilite.
 *
 * 0.42 : une action devient un seul aller-retour.
 *  - "tap" accepte une cible ("target") resolue ici, au moment du geste, au lieu d'une
 *    lecture d'ecran complete transferee au PC puis d'un second appel ;
 *  - toute action accepte une attente ("wait_for") evaluee ici, au lieu d'une relecture de
 *    l'ecran entier depuis le PC toutes les 40 ms ;
 *  - chaque resultat porte la geometrie, le paquet au premier plan et l'instant de fin du
 *    geste dans l'horloge de capture, pour choisir une image reellement posterieure au geste.
 * L'arbre est relu sans cache : la 0.41 pouvait renvoyer l'ecran precedent.
 * Une action executee n'est jamais transformee en erreur par ce qui suit, donc jamais rejouee.
 */
public class AtlasAssist extends AccessibilityService {
    static volatile AtlasAssist instance;
    static final int MAX_NODES=250, MAX_SCAN=600, MAX_WAIT_MS=5000;
    private final Object uiChanged=new Object();
    private long uiChangeCount;

    protected void onServiceConnected(){
        super.onServiceConnected();
        instance=this;
        android.util.Log.i("AtlasAssist","Accessibility service connected");
        if(PersistentAccess.enabled(this))PersistentAccess.restore(this);
    }
    public void onAccessibilityEvent(AccessibilityEvent e){
        if(e==null)return;
        if(e.getEventType()==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            try { WatchStore.get(this).activity(e.getPackageName()); }
            catch(Exception failure) { WatchStore.error=failure.getClass().getSimpleName(); }
        synchronized(uiChanged){uiChangeCount++;uiChanged.notifyAll();}
    }
    public void onInterrupt(){}
    public boolean onUnbind(android.content.Intent i){
        if(instance==this)instance=null;
        android.util.Log.w("AtlasAssist","Accessibility service unbound");
        return super.onUnbind(i);
    }
    public void onDestroy(){
        if(instance==this)instance=null;
        android.util.Log.w("AtlasAssist","Accessibility service destroyed");
        super.onDestroy();
    }
    int[] geometry(){
        android.view.Display d=getSystemService(android.hardware.display.DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        if(d==null)throw new IllegalStateException("Écran principal absent");
        Point size=new Point();d.getRealSize(size);return new int[]{size.x,size.y,d.getRotation()};
    }
    /** Horloge monotone du telephone, la meme que celle des horodatages de capture video. */
    static long clockUs(){return System.nanoTime()/1000L;}
    JSONObject geometryJson(JSONObject result,int[] g)throws JSONException{
        return result.put("display_width",g[0]).put("display_height",g[1]).put("display_rotation",g[2]).put("coordinate_space","display_pixels").put("observed_uptime_ms",SystemClock.uptimeMillis()).put("clock_us",clockUs());
    }
    void unlocked(){if(((KeyguardManager)getSystemService(KEYGUARD_SERVICE)).isKeyguardLocked())throw new IllegalStateException("Déverrouille le téléphone");}

    // ---- lecture de l'arbre, sans cache ----

    /** Racine de la fenetre active, relue depuis l'application et non depuis le cache du service. */
    AccessibilityNodeInfo freshRoot(){
        if(Build.VERSION.SDK_INT>=33){try{clearCache();}catch(RuntimeException ignored){}}
        AccessibilityNodeInfo root=getRootInActiveWindow();
        for(int attempt=0;root==null&&attempt<3;attempt++){
            // Pendant une transition Android ne designe aucune fenetre active.
            try{Thread.sleep(70);}catch(InterruptedException e){Thread.currentThread().interrupt();break;}
            root=getRootInActiveWindow();
        }
        if(root!=null){try{root.refresh();}catch(RuntimeException ignored){}}
        return root;
    }
    List<AccessibilityNodeInfo> roots(boolean allWindows){
        List<AccessibilityNodeInfo> out=new ArrayList<AccessibilityNodeInfo>();
        AccessibilityNodeInfo active=freshRoot();
        if(active!=null)out.add(active);
        if(allWindows){
            try{
                for(AccessibilityWindowInfo window:getWindows()){
                    AccessibilityNodeInfo root=window.getRoot();
                    if(root!=null&&(active==null||!root.equals(active)))out.add(root);
                }
            }catch(RuntimeException ignored){}
        }
        return out;
    }
    void collect(AccessibilityNodeInfo n,List<AccessibilityNodeInfo> out,int depth){
        if(n==null||depth>20||out.size()>=MAX_SCAN||!n.isVisibleToUser())return;
        out.add(n);
        for(int i=0;i<n.getChildCount();i++)collect(n.getChild(i),out,depth+1);
    }
    List<AccessibilityNodeInfo> visible(boolean allWindows){
        List<AccessibilityNodeInfo> out=new ArrayList<AccessibilityNodeInfo>();
        for(AccessibilityNodeInfo root:roots(allWindows))collect(root,out,0);
        return out;
    }
    String activePackage(){
        try{AccessibilityNodeInfo root=getRootInActiveWindow();return root==null?"":String.valueOf(root.getPackageName());}
        catch(RuntimeException e){return "";}
    }

    // ---- conditions : memes champs et meme egalite stricte que live_control.py ----

    static final List<String> TEXT_KEYS=Arrays.asList("id","text","description","package");
    static final List<String> FLAG_KEYS=Arrays.asList("editable","clickable","enabled");

    static JSONArray conditions(Object spec,boolean flagsAllowed)throws JSONException{
        JSONArray list=spec instanceof JSONArray?(JSONArray)spec:new JSONArray().put(spec);
        if(list.length()<1||list.length()>8)throw new IllegalArgumentException("Une à huit conditions explicites attendues");
        for(int i=0;i<list.length();i++){
            Object item=list.get(i);
            if(!(item instanceof JSONObject)||((JSONObject)item).length()==0)throw new IllegalArgumentException("Condition d'écran invalide");
            JSONObject condition=(JSONObject)item;boolean identifiable=false;
            Iterator<String> keys=condition.keys();
            while(keys.hasNext()){
                String key=keys.next();
                if(TEXT_KEYS.contains(key)){identifiable=true;if(!(condition.get(key) instanceof String))throw new IllegalArgumentException("Condition d'écran invalide");}
                else if(!flagsAllowed||!FLAG_KEYS.contains(key)||!(condition.get(key) instanceof Boolean))throw new IllegalArgumentException("Champ de condition non pris en charge");
            }
            if(!identifiable)throw new IllegalArgumentException("Une condition exige une cible identifiable");
        }
        return list;
    }
    static boolean matches(AccessibilityNodeInfo n,JSONObject condition)throws JSONException{
        Iterator<String> keys=condition.keys();
        while(keys.hasNext()){
            String key=keys.next();
            if(key.equals("text")){if(n.isPassword()||!String.valueOf(n.getText()).equals(condition.getString(key)))return false;}
            else if(key.equals("description")){if(n.isPassword()||!String.valueOf(n.getContentDescription()).equals(condition.getString(key)))return false;}
            else if(key.equals("id")){if(!String.valueOf(n.getViewIdResourceName()).equals(condition.getString(key)))return false;}
            else if(key.equals("package")){if(!String.valueOf(n.getPackageName()).equals(condition.getString(key)))return false;}
            else if(key.equals("editable")){if(n.isEditable()!=condition.getBoolean(key))return false;}
            else if(key.equals("clickable")){if(n.isClickable()!=condition.getBoolean(key))return false;}
            else if(key.equals("enabled")){if(n.isEnabled()!=condition.getBoolean(key))return false;}
        }
        return true;
    }
    static boolean satisfied(List<AccessibilityNodeInfo> nodes,JSONArray conditions)throws JSONException{
        for(int i=0;i<conditions.length();i++){
            JSONObject condition=conditions.getJSONObject(i);boolean found=false;
            for(AccessibilityNodeInfo node:nodes)if(matches(node,condition)){found=true;break;}
            if(!found)return false;
        }
        return true;
    }

    /** Cible d'un appui : visible, cliquable, active et unique, sinon l'action est refusee avant tout geste. */
    Rect resolve(JSONObject target,String expectedPackage)throws JSONException{
        JSONArray wanted=conditions(target,false);
        JSONObject condition=wanted.getJSONObject(0);
        List<AccessibilityNodeInfo> nodes=visible(false);
        if(!expectedPackage.isEmpty()){
            boolean present=false;
            for(AccessibilityNodeInfo n:nodes)if(expectedPackage.equals(String.valueOf(n.getPackageName()))){present=true;break;}
            if(!present)throw new IllegalStateException("Application changée depuis la vue ; actualise avant d'agir");
        }
        List<Rect> found=candidates(nodes,condition);
        if(found.isEmpty())found=candidates(visible(true),condition); // boite de dialogue ou fenetre secondaire
        if(found.size()!=1)throw new IllegalStateException("Cible visible active non unique ("+found.size()+") ; action refusée");
        return found.get(0);
    }
    static List<Rect> candidates(List<AccessibilityNodeInfo> nodes,JSONObject condition)throws JSONException{
        List<Rect> found=new ArrayList<Rect>();
        for(AccessibilityNodeInfo n:nodes){
            if(!n.isClickable()||!n.isEnabled()||!matches(n,condition))continue;
            Rect r=new Rect();n.getBoundsInScreen(r);
            if(r.width()>0&&r.height()>0&&!found.contains(r))found.add(r);
        }
        return found;
    }

    /** Attente d'un etat d'ecran, evaluee ici. Ne leve jamais : l'action est deja faite. */
    JSONObject waitFor(JSONArray conditions,int waitMs){
        JSONObject out=new JSONObject();
        long start=SystemClock.uptimeMillis(),deadline=start+Math.max(50,Math.min(MAX_WAIT_MS,waitMs));
        int reads=0;
        try{
            while(true){
                long seen;synchronized(uiChanged){seen=uiChangeCount;}
                reads++;
                boolean ok=satisfied(visible(false),conditions)||satisfied(visible(true),conditions);
                long now=SystemClock.uptimeMillis();
                if(ok)return out.put("matched",true).put("waited_ms",now-start).put("reads",reads).put("ui_ready_us",clockUs());
                if(now>=deadline)return out.put("matched",false).put("waited_ms",now-start).put("reads",reads);
                synchronized(uiChanged){if(uiChangeCount==seen)uiChanged.wait(Math.min(deadline-now,90));}
            }
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();
            try{return out.put("matched",false).put("reads",reads).put("error","interrompu");}catch(JSONException impossible){return out;}
        }catch(Exception e){
            try{return out.put("matched",false).put("reads",reads).put("error",e.getClass().getSimpleName());}catch(JSONException impossible){return out;}
        }
    }

    JSONObject run(String op,JSONObject input)throws Exception{
        unlocked();
        final JSONObject p=input==null?new JSONObject():input;
        if(op.equals("screen")){
            if(!GatewayService.screenAllowed())throw new IllegalStateException("Pilotage désactivé");
            JSONArray a=new JSONArray();boolean compact=p.optBoolean("compact",false);
            for(AccessibilityNodeInfo root:roots(p.optBoolean("windows",false)))walk(root,a,0,compact);
            return geometryJson(new JSONObject().put("nodes",a),geometry());
        }
        // Tout ce qui peut etre refuse l'est avant le geste.
        final boolean action=op.equals("tap")||op.equals("swipe")||op.equals("home")||op.equals("back")||op.equals("text");
        final JSONArray wait=action&&p.has("wait_for")?conditions(p.get("wait_for"),true):null;
        final long startedMs=SystemClock.uptimeMillis();
        String targetBounds=null;
        if(action){
            if(!GatewayService.screenAllowed())throw new IllegalStateException("Pilotage désactivé");
            String expected=p.optString("expected_package","");
            if(op.equals("tap")&&p.has("target")){
                Rect r=resolve(p.getJSONObject("target"),expected);
                p.put("x",r.centerX());p.put("y",r.centerY());
                // Coordonnees deja exprimees dans l'ecran courant : les gardes d'une vue anterieure ne s'appliquent pas.
                p.remove("image_width");p.remove("image_height");
                p.remove("display_width");p.remove("display_height");p.remove("display_rotation");
                targetBounds=r.toShortString();
            }else if(p.has("target")){
                throw new IllegalArgumentException("Une cible explicite n'est prise en charge que pour tap");
            }else if(!expected.isEmpty()){
                boolean present=false;
                for(AccessibilityNodeInfo n:visible(false))if(expected.equals(String.valueOf(n.getPackageName()))){present=true;break;}
                if(!present)throw new IllegalStateException("Application changée depuis la vue ; actualise avant d'agir");
            }
        }
        final long preparedMs=SystemClock.uptimeMillis();
        CompletableFuture<JSONObject> f=new CompletableFuture<>();
        new Handler(Looper.getMainLooper()).post(()->{try{
            unlocked(); if(!GatewayService.screenAllowed())throw new IllegalStateException("Pilotage désactivé");
            if(op.equals("screenshot")){
                takeScreenshot(Display.DEFAULT_DISPLAY,getMainExecutor(),new TakeScreenshotCallback(){
                    public void onSuccess(ScreenshotResult r){HardwareBuffer h=r.getHardwareBuffer();Bitmap src=null,b=null;try{
                        src=Bitmap.wrapHardwareBuffer(h,r.getColorSpace());if(src==null)throw new IOException("Image absente");
                        int w=Math.min(1080,src.getWidth());b=Bitmap.createScaledBitmap(src,w,src.getHeight()*w/src.getWidth(),true).copy(Bitmap.Config.ARGB_8888,false);
                        ByteArrayOutputStream out=new ByteArrayOutputStream();b.compress(Bitmap.CompressFormat.JPEG,75,out);
                        int[] g=geometry();if(src.getWidth()!=g[0]||src.getHeight()!=g[1])throw new IOException("Rotation pendant la capture ; actualise la vue");
                        f.complete(geometryJson(new JSONObject().put("mime","image/jpeg").put("width",b.getWidth()).put("height",b.getHeight()).put("base64",android.util.Base64.encodeToString(out.toByteArray(),2)),g));
                    }catch(Exception e){f.completeExceptionally(e);}finally{if(b!=null)b.recycle();if(src!=null)src.recycle();h.close();}}
                    public void onFailure(int code){f.completeExceptionally(new IOException("Capture refusée par Android : "+code));}
                });return;
            }
            if(op.equals("text")){
                AccessibilityNodeInfo root=freshRoot(),node=root==null?null:root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if(node==null||node.isPassword())throw new IllegalStateException("Champ actif absent ou protégé");
                String text=p.getString("text");if(text.length()>8000)throw new IllegalArgumentException("Texte trop long");
                Bundle b=new Bundle();b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text);
                boolean ok=node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,b);
                f.complete(new JSONObject().put("ok",ok).put("action_done_us",clockUs()));return;
            }
            if(op.equals("back")||op.equals("home")){
                boolean ok=performGlobalAction(op.equals("back")?GLOBAL_ACTION_BACK:GLOBAL_ACTION_HOME);
                f.complete(new JSONObject().put("ok",ok).put("action_done_us",clockUs()));return;
            }
            if(op.equals("tap")||op.equals("swipe")){
                int[] g=geometry();
                ControlGeometry.requireCurrent(g[0],g[1],g[2],p.optInt("display_width",0),p.optInt("display_height",0),p.optInt("display_rotation",-1));
                float[] xy=ControlGeometry.point(p.getDouble("x"),p.getDouble("y"),g[0],g[1],p.optInt("image_width",0),p.optInt("image_height",0));
                float x=xy[0],y=xy[1];
                Path path=new Path();path.moveTo(x,y);long duration=80;
                if(op.equals("swipe")){float[] xy2=ControlGeometry.point(p.getDouble("x2"),p.getDouble("y2"),g[0],g[1],p.optInt("image_width",0),p.optInt("image_height",0));float x2=xy2[0],y2=xy2[1];path.lineTo(x2,y2);duration=Math.max(100,Math.min(2000,p.optInt("duration",400)));}
                GestureDescription gesture=new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(path,0,duration)).build();
                if(!dispatchGesture(gesture,new GestureResultCallback(){public void onCompleted(GestureDescription g){try{f.complete(new JSONObject().put("ok",true).put("action_done_us",clockUs()));}catch(Exception e){f.completeExceptionally(e);}}public void onCancelled(GestureDescription g){f.completeExceptionally(new IOException("Geste annulé"));}},null))throw new IOException("Geste refusé");return;
            }
            throw new IllegalArgumentException("Action écran inconnue");
        }catch(Exception e){f.completeExceptionally(e);}});
        JSONObject result=f.get(6,TimeUnit.SECONDS);
        if(!action)return result;
        // L'action est faite : a partir d'ici plus rien ne doit la faire passer pour un echec.
        try{
            final long gestureMs=SystemClock.uptimeMillis();
            if(targetBounds!=null)result.put("target_bounds",targetBounds);
            if(wait!=null&&result.optBoolean("ok",false))result.put("wait",waitFor(wait,p.optInt("wait_ms",3000)));
            result.put("package",activePackage());
            geometryJson(result,geometry());
            // Temps passes sur le telephone, pour distinguer le reseau du travail local.
            result.put("phone_ms",new JSONObject().put("prepare",preparedMs-startedMs).put("gesture",gestureMs-preparedMs)
                .put("after",SystemClock.uptimeMillis()-gestureMs).put("total",SystemClock.uptimeMillis()-startedMs));
        }catch(Exception e){
            try{result.put("post_action_note",e.getClass().getSimpleName());}catch(JSONException ignored){}
        }
        return result;
    }
    void walk(AccessibilityNodeInfo n,JSONArray a,int depth,boolean compact)throws JSONException{
        if(n==null||depth>20||a.length()>=MAX_NODES||!n.isVisibleToUser())return;
        Rect r=new Rect();n.getBoundsInScreen(r);boolean secret=n.isPassword();
        JSONObject o=new JSONObject();
        CharSequence text=n.getText(),description=n.getContentDescription();String id=n.getViewIdResourceName();
        if(compact){
            // Forme reduite : les champs absents ne voyagent pas sous la forme de chaines "null".
            if(secret)o.put("text","[protégé]");else if(text!=null&&text.length()>0)o.put("text",text.toString());
            if(!secret&&description!=null&&description.length()>0)o.put("description",description.toString());
            if(id!=null)o.put("id",id);
        }else{
            o.put("text",secret?"[protégé]":String.valueOf(text)).put("description",secret?"":String.valueOf(description)).put("id",String.valueOf(id));
        }
        o.put("package",String.valueOf(n.getPackageName())).put("clickable",n.isClickable()).put("enabled",n.isEnabled()).put("checkable",n.isCheckable()).put("checked",n.isChecked()).put("editable",n.isEditable()).put("bounds",r.toShortString());
        a.put(o);
        for(int i=0;i<n.getChildCount();i++){AccessibilityNodeInfo child=n.getChild(i);if(child!=null)walk(child,a,depth+1,compact);}
    }
}
