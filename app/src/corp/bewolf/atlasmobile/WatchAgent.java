package corp.bewolf.atlasmobile;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

/**
 * Local agent of the Pixel: periodic recovery of what was missed, read-only journal
 * queries and application opening behind an on-phone confirmation.
 *
 * It deliberately introduces no new gateway operation. gateway_broker.py and
 * phone_gateway_tools.py both hold a fixed list of operation names, and both would have to
 * be restarted to learn a new one, which would interrupt the 24/24 pilotage. The agent is
 * therefore carried by the payload of the existing "network" operation: an empty payload
 * behaves exactly as in 0.38.
 *
 * Nothing here can send a message or a mail. No SEND_SMS permission is requested and no
 * composing action is implemented; a sensitive action is limited to opening an application,
 * and only after the owner confirms it on the phone itself.
 */
public final class WatchAgent {
    private WatchAgent() {}

    static final long TICK_MS = 60000L;
    static final long PENDING_TTL_MS = 600000L;
    static final String CONFIRM_CHANNEL = "atlas_agent_confirm";
    static volatile long lastTickMs;
    static volatile String lastTick = "";
    static volatile String lastLaunch = "";

    /**
     * Called from the relay loop. Recovers the backlog of the notification shade and the
     * SMS provider. Must never throw: the 24/24 pilotage comes first.
     */
    static void tick(Context context, boolean reconnected) {
        try {
            long now = System.currentTimeMillis();
            if (!reconnected && now - lastTickMs < TICK_MS) return;
            lastTickMs = now;
            WatchStore store = WatchStore.get(context);
            if (!store.enabled()) { lastTick = "veille_arretee"; return; }
            int merged = store.reconcile();
            if (!WatchListener.connected) WatchListener.rebind(context);
            int recovered = WatchListener.sweep(reconnected ? "reconnexion" : "periodique");
            int sms = SmsWatcher.resync(context);
            expire(context);
            lastTick = (reconnected ? "reconnexion" : "periodique") + " notifications=" + recovered
                + " sms=" + sms + " fusionnes=" + merged + " listener=" + WatchListener.connected;
        } catch (Throwable t) {
            lastTick = "erreur:" + t.getClass().getSimpleName();
        }
    }

    /**
     * Agent commands carried by the network payload. Returns null when the payload holds
     * nothing for the agent, so the 0.38 behaviour is preserved byte for byte.
     */
    static JSONObject handle(Context context, JSONObject payload) {
        if (payload == null) return null;
        String watch = payload.optString("watch", "");
        String open = payload.optString("app_open", "");
        if (watch.isEmpty() && open.isEmpty()) return null;
        WatchStore store = WatchStore.get(context);
        JSONObject out = new JSONObject();
        try {
            if (!watch.isEmpty()) {
                out.put("command", watch);
                if (watch.equals("status")) out.put("status", store.status());
                else if (watch.equals("events"))
                    out.put("journal", store.events(payload.optString("kind", ""),
                        payload.optString("app", ""), payload.optLong("before", 0),
                        payload.optLong("since", 0), payload.optInt("limit", 50)));
                else if (watch.equals("match"))
                    out.put("probe", store.match(payload.optString("needle", ""),
                        payload.optInt("limit", 5)));
                else if (watch.equals("active"))
                    out.put("active", WatchListener.inventory(context));
                else if (watch.equals("apps")) out.put("apps", store.observedApps());
                else if (watch.equals("audit")) out.put("audit", store.auditTail(payload.optInt("limit", 25)));
                else if (watch.equals("pending")) out.put("pending", pending(context));
                else if (watch.equals("resync")) {
                    WatchListener.rebind(context);
                    int notifications = WatchListener.sweep("resync_demandee");
                    int sms = SmsWatcher.resync(context);
                    store.audit("agent", "resync", "notifications=" + notifications + " sms=" + sms, "execute");
                    out.put("recovered_notifications", notifications).put("recovered_sms", sms)
                       .put("listener_connected", WatchListener.connected)
                       .put("last_sweep", WatchListener.lastSweep);
                } else out.put("error", "commande de veille inconnue");
            }
            if (!open.isEmpty()) out.put("app_open", launch(context, open));
            out.put("tick", lastTick).put("tick_ms", lastTickMs);
        } catch (Exception e) {
            try { out.put("error", e.getClass().getSimpleName() + ":" + String.valueOf(e.getMessage())); }
            catch (JSONException ignored) { }
        }
        return out;
    }

    /**
     * Opening an application. A mail or messaging application is always treated as
     * sensitive: the request only becomes a pending action, and the owner allows or
     * refuses it on the phone. Nothing is opened by the mere arrival of a remote request.
     */
    static JSONObject launch(Context context, String application) throws JSONException {
        WatchStore store = WatchStore.get(context);
        JSONObject result = new JSONObject().put("application", application);
        if (application.equals(context.getPackageName()))
            return result.put("state", "refuse").put("reason", "application_locale");
        Intent intent = null;
        try { intent = context.getPackageManager().getLaunchIntentForPackage(application); }
        catch (Exception ignored) { }
        if (intent == null) {
            store.audit("agent", "app_open", application, "introuvable_ou_non_visible");
            return result.put("state", "refuse").put("reason", "application_absente_ou_non_declaree");
        }
        boolean sensitive = WatchLogic.incoming(WatchLogic.kind(application, null, false));
        result.put("sensitive", sensitive);
        if (sensitive || store.confirmLaunch()) {
            String token = request(context, "app_open", application);
            store.audit("agent", "app_open", application, "confirmation_requise token=" + token);
            return result.put("state", "confirmation_requise").put("token", token)
                .put("confirm_on", "ecran du Pixel : Veille > Demandes a confirmer, ou la notification");
        }
        return result.put("state", start(context, intent, application) ? "ouverte" : "refusee_par_android");
    }

    static boolean start(Context context, Intent intent, String application) {
        WatchStore store = WatchStore.get(context);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        // An accessibility service already bound by Android is the least restricted context
        // for a start requested while no screen of this application is visible.
        AtlasAssist assist = AtlasAssist.instance;
        try {
            if (assist != null) assist.startActivity(intent);
            else context.startActivity(intent);
            lastLaunch = application + ":demarree";
            store.audit("agent", "app_open", application, "ouverte");
            return true;
        } catch (Exception e) {
            lastLaunch = application + ":" + e.getClass().getSimpleName();
            store.audit("agent", "app_open", application, "refus_android:" + e.getClass().getSimpleName());
            return false;
        }
    }

    // ---- actions awaiting a confirmation given on the phone ----

    static String request(Context context, String action, String detail) {
        WatchStore store = WatchStore.get(context);
        String token = UUID.randomUUID().toString().substring(0, 8);
        synchronized (store) {
            ContentValues row = new ContentValues();
            row.put("token", token); row.put("time", System.currentTimeMillis());
            row.put("action", action); row.put("detail", detail); row.put("state", "pending");
            store.getWritableDatabase().insertWithOnConflict("pending", null, row, SQLiteDatabase.CONFLICT_REPLACE);
        }
        notifyOwner(context, token, action, detail);
        return token;
    }

    static void notifyOwner(Context context, String token, String action, String detail) {
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager == null) return;
            manager.createNotificationChannel(new NotificationChannel(CONFIRM_CHANNEL,
                "Demandes de l'agent", NotificationManager.IMPORTANCE_HIGH));
            Intent allow = new Intent(context, ConfirmReceiver.class)
                .setAction("corp.bewolf.atlasmobile.CONFIRM")
                .putExtra("token", token).putExtra("decision", "allow");
            Intent refuse = new Intent(context, ConfirmReceiver.class)
                .setAction("corp.bewolf.atlasmobile.CONFIRM")
                .putExtra("token", token).putExtra("decision", "refuse");
            manager.notify("atlas-agent-" + token, 137, new Notification.Builder(context, CONFIRM_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle("Agent : autorisation demandee")
                .setContentText(label(action) + " " + WatchLogic.label(detail))
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, 0,
                    new Intent(context, WatchActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .addAction(new Notification.Action.Builder(null, "AUTORISER",
                    PendingIntent.getBroadcast(context, token.hashCode(), allow,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build())
                .addAction(new Notification.Action.Builder(null, "REFUSER",
                    PendingIntent.getBroadcast(context, token.hashCode() + 1, refuse,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build())
                .build());
        } catch (Exception e) { WatchStore.error = "confirm:" + e.getClass().getSimpleName(); }
    }

    static String label(String action) {
        return "app_open".equals(action) ? "Ouvrir l'application" : action;
    }

    /** Called only from the phone: a notification button or the Veille screen. */
    static String decide(Context context, String token, boolean allow) {
        WatchStore store = WatchStore.get(context);
        String action = "", detail = "";
        synchronized (store) {
            SQLiteDatabase db = store.getWritableDatabase();
            try (Cursor c = db.rawQuery("SELECT action, detail, state, time FROM pending WHERE token = ?",
                    new String[]{token})) {
                if (!c.moveToFirst()) return "demande_inconnue";
                if (!"pending".equals(c.getString(2))) return "deja_traitee";
                if (System.currentTimeMillis() - c.getLong(3) > PENDING_TTL_MS) {
                    set(db, token, "expired");
                    return "expiree";
                }
                action = c.getString(0); detail = c.getString(1);
            }
            set(db, token, allow ? "allowed" : "refused");
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel("atlas-agent-" + token, 137);
        if (!allow) {
            store.audit("phone", action, detail, "refuse par le proprietaire");
            return "refusee";
        }
        if ("app_open".equals(action)) {
            Intent intent = null;
            try { intent = context.getPackageManager().getLaunchIntentForPackage(detail); }
            catch (Exception ignored) { }
            if (intent == null) { store.audit("phone", action, detail, "autorise mais introuvable"); return "application_absente"; }
            boolean started = start(context, intent, detail);
            synchronized (store) { set(store.getWritableDatabase(), token, started ? "done" : "failed"); }
            return started ? "ouverte" : "refusee_par_android";
        }
        store.audit("phone", action, detail, "autorise");
        return "autorisee";
    }

    private static void set(SQLiteDatabase db, String token, String state) {
        ContentValues values = new ContentValues();
        values.put("state", state);
        db.update("pending", values, "token = ?", new String[]{token});
    }

    static void expire(Context context) {
        WatchStore store = WatchStore.get(context);
        synchronized (store) {
            ContentValues values = new ContentValues();
            values.put("state", "expired");
            store.getWritableDatabase().update("pending", values, "state = ? AND time < ?",
                new String[]{"pending", Long.toString(System.currentTimeMillis() - PENDING_TTL_MS)});
        }
    }

    static JSONArray pending(Context context) throws JSONException {
        WatchStore store = WatchStore.get(context);
        JSONArray result = new JSONArray();
        synchronized (store) {
            try (Cursor c = store.getWritableDatabase().rawQuery(
                    "SELECT token, time, action, detail, state FROM pending ORDER BY time DESC LIMIT 20", null)) {
                while (c.moveToNext()) result.put(new JSONObject()
                    .put("token", c.getString(0)).put("time", c.getLong(1))
                    .put("action", c.getString(2)).put("detail", c.getString(3))
                    .put("state", c.getString(4)));
            }
        }
        return result;
    }
}
