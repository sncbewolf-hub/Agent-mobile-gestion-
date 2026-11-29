package corp.bewolf.atlasmobile;

import android.app.Notification;
import android.app.Person;
import android.content.ComponentName;
import android.content.Context;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.*;

/**
 * Local notification observer. Uses the normal Android notification-access grant of the
 * device owner and never opens a network connection of its own.
 *
 * Detection faults of 0.38 fixed here:
 *  1. onListenerConnected only flipped a flag. Everything already in the notification shade
 *     after a reboot, after an application update or after an Android rebind was lost.
 *     The backlog is now read on every connection, and swept periodically.
 *  2. A group summary was always discarded. Gmail and several mail clients post only a
 *     summary with EXTRA_TEXT_LINES when they bundle messages, so new mail was invisible.
 *     The summary is now used when no child of its group is present.
 *  3. Only the latest line of a conversation was recorded. MessagingStyle notifications
 *     carry every pending message, so three SMS arriving together produced one event.
 *     Each message is now recorded with its own timestamp.
 *  4. The kind came from the Android category, often absent. It now comes from the package.
 */
public class WatchListener extends NotificationListenerService {
    static volatile boolean connected;
    static volatile WatchListener live;
    static volatile String lastSweep = "";

    public void onListenerConnected() {
        super.onListenerConnected();
        connected = true; live = this;
        sweep("listener_connected");
    }
    public void onListenerDisconnected() {
        connected = false; if (live == this) live = null;
        super.onListenerDisconnected();
        rebind(this);
    }
    public void onDestroy() {
        connected = false; if (live == this) live = null;
        super.onDestroy();
    }

    /** Android unbinds the listener on update or under memory pressure; ask for it back. */
    static void rebind(Context context) {
        try {
            WatchStore store = WatchStore.get(context);
            if (store.enabled() && store.granted())
                requestRebind(new ComponentName(context, WatchListener.class));
        } catch (Exception e) { WatchStore.error = "rebind:" + e.getClass().getSimpleName(); }
    }

    public void onNotificationPosted(StatusBarNotification sbn) {
        handle(sbn, "notification");
    }

    /**
     * Re-reads the whole notification shade. Idempotent: the fingerprint of an observation
     * does not depend on the moment it is read, so sweeping again adds nothing.
     * Returns the number of events genuinely recovered.
     */
    static int sweep(String reason) {
        WatchListener service = live;
        if (service == null) { lastSweep = reason + ":listener_absent"; return 0; }
        int recovered = 0;
        try {
            StatusBarNotification[] active = service.getActiveNotifications();
            if (active == null) { lastSweep = reason + ":none"; return 0; }
            for (StatusBarNotification sbn : active) recovered += service.handle(sbn, "sweep");
            WatchStore store = WatchStore.get(service);
            store.mark("last_sweep_ms", System.currentTimeMillis());
            store.mark("sweeps", store.counter("sweeps") + 1);
            if (recovered > 0) store.mark("backlog_recovered", store.counter("backlog_recovered") + recovered);
            lastSweep = reason + ":" + active.length + "_actives_" + recovered + "_nouveaux";
        } catch (Exception e) {
            lastSweep = reason + ":" + e.getClass().getSimpleName();
            WatchStore.error = "sweep:" + e.getClass().getSimpleName();
        }
        return recovered;
    }

    /**
     * Inventaire des notifications reellement affichees, avec la raison pour laquelle
     * chacune est retenue ou ecartee. Metadonnees seules : aucun titre, aucun apercu.
     * C'est l'outil qui permet de repondre « pourquoi ce mail n'a pas ete detecte ».
     */
    static org.json.JSONArray inventory(Context context) throws org.json.JSONException {
        org.json.JSONArray result = new org.json.JSONArray();
        WatchListener service = live;
        if (service == null) return result;
        StatusBarNotification[] active = service.getActiveNotifications();
        if (active == null) return result;
        WatchStore store = WatchStore.get(context);
        for (StatusBarNotification sbn : active) {
            Notification n = sbn.getNotification();
            if (n == null) continue;
            String app = sbn.getPackageName();
            boolean own = app.equals(context.getPackageName());
            boolean summary = (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0;
            boolean ongoing = (n.flags & Notification.FLAG_ONGOING_EVENT) != 0;
            boolean selected = store.selected(app);
            String kind = WatchLogic.kind(app, n.category, false);
            Parcelable[] messages = n.extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            CharSequence[] lines = n.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
            if (text == null) text = n.extras.getCharSequence(Notification.EXTRA_TEXT);
            String reason = "retenue";
            if (own) reason = "application_locale";
            else if (!selected) reason = "application_non_selectionnee";
            else if (ongoing && WatchLogic.family(app) == null) reason = "bandeau_persistant";
            else if (summary) reason = service.hasChild(sbn) ? "resume_avec_enfant" : "resume_exploite";
            else if ((title == null || title.length() == 0) && (text == null || text.length() == 0)
                && messages == null && lines == null) reason = "sans_contenu";
            result.put(new org.json.JSONObject()
                .put("app", app).put("kind", kind)
                .put("category", n.category == null ? org.json.JSONObject.NULL : n.category)
                .put("selected", selected).put("group_summary", summary).put("ongoing", ongoing)
                .put("group", n.getGroup() == null ? org.json.JSONObject.NULL : "present")
                .put("messages", messages == null ? 0 : messages.length)
                .put("text_lines", lines == null ? 0 : lines.length)
                .put("title_length", title == null ? 0 : title.length())
                .put("text_length", text == null ? 0 : text.length())
                .put("post_time", sbn.getPostTime()).put("when", n.when)
                .put("outcome", reason));
        }
        return result;
    }

    int handle(StatusBarNotification sbn, String source) {
        try {
            if (sbn == null) return 0;
            WatchStore store = WatchStore.get(this);
            String app = sbn.getPackageName();
            boolean test = app.equals(getPackageName()) && "atlas-watch-test".equals(sbn.getTag());
            if (!store.enabled()) return 0;
            if (!test && !store.selected(app)) return 0;
            Notification n = sbn.getNotification();
            if (n == null) return 0;
            // 0.40 ecartait toute notification persistante, ce qui pouvait faire disparaitre
            // un avis de courrier publie en permanent par son application. L'exclusion ne
            // vise plus que les bandeaux de service des applications hors courrier/messagerie.
            if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0 && !test
                    && WatchLogic.family(app) == null) return 0;
            boolean summary = (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0;
            if (summary && hasChild(sbn)) return 0;

            Bundle extras = n.extras;
            String kind = WatchLogic.kind(app, n.category, test);
            String title = WatchLogic.clip(extras.getCharSequence(Notification.EXTRA_TITLE), 200);
            String conversation = WatchLogic.clip(
                extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE), 120);
            if (conversation.isEmpty()) conversation = title;
            long when = n.when > 0 ? n.when : sbn.getPostTime();

            int recorded = 0;
            // Each pending message of a conversation is a separate incoming event. The
            // framework Notification carries them in EXTRA_MESSAGES; the AndroidX helper
            // extractMessagingStyleFromNotification does not exist in android.app.
            Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (messages != null && messages.length > 0) {
                for (Parcelable item : messages) {
                    if (!(item instanceof Bundle)) continue;
                    Bundle message = (Bundle) item;
                    String body = WatchLogic.clip(message.getCharSequence(KEY_TEXT), 1000);
                    String sender = sender(message);
                    if (body.isEmpty() && sender.isEmpty()) continue;
                    long time = message.getLong(KEY_TIME, 0);
                    if (time <= 0) time = when;
                    if (store.record(kind, app, conversation, time,
                            sender.isEmpty() ? title : sender, body, sender, source)) recorded++;
                }
                return recorded;
            }
            // Bundled mail clients post one summary holding several lines.
            CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null && lines.length > 0) {
                for (int i = 0; i < lines.length; i++) {
                    String body = WatchLogic.clip(lines[i], 1000);
                    if (body.isEmpty()) continue;
                    if (store.record(kind, app, conversation, when, title, body, title, source)) recorded++;
                }
                if (recorded > 0 || lines.length > 0) return recorded;
            }
            CharSequence preview = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
            if (preview == null || preview.length() == 0) preview = extras.getCharSequence(Notification.EXTRA_TEXT);
            String text = WatchLogic.clip(preview, 1000);
            if (store.record(kind, app, conversation, when, title, text, title, source)) recorded++;
            return recorded;
        } catch (Exception e) {
            WatchStore.error = "handle:" + e.getClass().getSimpleName();
            return 0;
        }
    }

    /** Keys of one MessagingStyle entry, stable in the Android notification bundle. */
    static final String KEY_TEXT = "text", KEY_TIME = "time",
        KEY_SENDER = "sender", KEY_SENDER_PERSON = "sender_person";

    private String sender(Bundle message) {
        try {
            Parcelable person = message.getParcelable(KEY_SENDER_PERSON);
            if (person instanceof Person) {
                CharSequence name = ((Person) person).getName();
                if (name != null) return WatchLogic.clip(name, 120);
            }
        } catch (Exception ignored) { }
        return WatchLogic.clip(message.getCharSequence(KEY_SENDER), 120);
    }

    /** A summary is only redundant when one of its children is really present. */
    boolean hasChild(StatusBarNotification summary) {
        try {
            String group = summary.getNotification().getGroup();
            if (group == null) return false;
            StatusBarNotification[] active = getActiveNotifications();
            if (active == null) return false;
            for (StatusBarNotification other : active) {
                if (other.getKey().equals(summary.getKey())) continue;
                if (!other.getPackageName().equals(summary.getPackageName())) continue;
                Notification n = other.getNotification();
                if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
                if (group.equals(n.getGroup())) return true;
            }
            return false;
        } catch (Exception e) { return false; }
    }
}
