package corp.bewolf.atlasmobile;

import android.app.Notification;
import android.app.Person;
import android.content.ComponentName;
import android.content.Context;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.*;

import java.util.List;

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
            if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0 && !test) return 0;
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
            // Each pending message of a conversation is a separate incoming event.
            Notification.MessagingStyle style = messaging(n);
            if (style != null) {
                List<Notification.MessagingStyle.Message> messages = style.getMessages();
                if (messages != null && !messages.isEmpty()) {
                    String group = WatchLogic.clip(style.getConversationTitle(), 120);
                    if (group.isEmpty()) group = conversation;
                    for (Notification.MessagingStyle.Message message : messages) {
                        String sender = sender(message);
                        String body = WatchLogic.clip(message.getText(), 1000);
                        long time = message.getTimestamp() > 0 ? message.getTimestamp() : when;
                        if (store.record(kind, app, group, time,
                                sender.isEmpty() ? title : sender, body, sender, source)) recorded++;
                    }
                    return recorded;
                }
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

    private Notification.MessagingStyle messaging(Notification n) {
        try { return Notification.MessagingStyle.extractMessagingStyleFromNotification(n); }
        catch (Exception unsupported) { return null; }
    }

    private String sender(Notification.MessagingStyle.Message message) {
        try {
            Person person = message.getSenderPerson();
            if (person != null && person.getName() != null) return WatchLogic.clip(person.getName(), 120);
        } catch (Exception ignored) { }
        try { return WatchLogic.clip(message.getSender(), 120); }
        catch (Exception ignored) { return ""; }
    }

    /** A summary is only redundant when one of its children is really present. */
    private boolean hasChild(StatusBarNotification summary) {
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
