package corp.bewolf.atlasmobile;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsMessage;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SMS detection. 0.38 had no SMS permission at all: an SMS was only seen through the
 * Messages notification, so it was missed whenever that notification was silenced,
 * already dismissed, or posted while the listener was unbound.
 *
 * Two paths, both deduplicated against each other by WatchLogic.digest:
 *  - the system SMS_RECEIVED broadcast, which arrives even with notifications turned off;
 *  - a resynchronisation from the SMS provider, which recovers what arrived while the
 *    application was stopped (reboot, Android kill, update).
 *
 * Both paths run only when the owner turned SMS watching on in the Veille screen AND
 * Android actually granted the permission. Nothing is sent anywhere: an SMS stays in the
 * local journal of this phone.
 */
public final class SmsWatcher extends BroadcastReceiver {

    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) return;
        try {
            WatchStore store = WatchStore.get(context);
            if (!store.enabled() || !store.smsEnabled()) return;
            SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(intent);
            if (parts == null || parts.length == 0) return;
            // A long SMS arrives in several parts that belong to one message.
            Map<String, StringBuilder> bodies = new LinkedHashMap<String, StringBuilder>();
            Map<String, Long> times = new LinkedHashMap<String, Long>();
            for (SmsMessage part : parts) {
                if (part == null) continue;
                String sender = part.getOriginatingAddress();
                if (sender == null) sender = "";
                StringBuilder body = bodies.get(sender);
                if (body == null) { body = new StringBuilder(); bodies.put(sender, body); }
                String piece = part.getMessageBody();
                if (piece != null) body.append(piece);
                long when = part.getTimestampMillis();
                Long known = times.get(sender);
                if (known == null || when < known) times.put(sender, when);
            }
            int recorded = 0;
            for (Map.Entry<String, StringBuilder> entry : bodies.entrySet()) {
                Long when = times.get(entry.getKey());
                if (store.recordSms(entry.getKey(), entry.getValue().toString(),
                        when == null || when <= 0 ? System.currentTimeMillis() : when, "broadcast")) recorded++;
            }
            if (recorded > 0) store.audit("android", "sms_received", String.valueOf(recorded), "journalise");
        } catch (Exception e) {
            WatchStore.error = "sms:" + e.getClass().getSimpleName();
        }
    }

    /**
     * Recovers the SMS that arrived while the application was not running.
     * Reads only the inbox, only messages newer than the last one already journalled.
     */
    static int resync(Context context) {
        WatchStore store = WatchStore.get(context);
        if (!store.enabled() || !store.smsEnabled() || !store.readSmsPermission()) return 0;
        int recovered = 0;
        try {
            long known = store.maxEventTime(WatchLogic.SMS);
            long since = Math.max(known, System.currentTimeMillis() - 7L * 86400000L);
            ContentResolver resolver = context.getContentResolver();
            Uri inbox = Telephony.Sms.Inbox.CONTENT_URI;
            String[] columns = {Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE};
            try (Cursor c = resolver.query(inbox, columns, Telephony.Sms.DATE + " > ?",
                    new String[]{Long.toString(since)}, Telephony.Sms.DATE + " DESC LIMIT 50")) {
                if (c != null) while (c.moveToNext()) {
                    if (store.recordSms(c.getString(0), c.getString(1), c.getLong(2), "provider")) recovered++;
                }
            }
            store.mark("sms_resyncs", store.counter("sms_resyncs") + 1);
            store.mark("last_sms_resync_ms", System.currentTimeMillis());
            if (recovered > 0) {
                store.mark("backlog_recovered", store.counter("backlog_recovered") + recovered);
                store.audit("agent", "sms_resync", "since=" + since, recovered + " recuperes");
            }
        } catch (Exception e) {
            WatchStore.error = "sms_resync:" + e.getClass().getSimpleName();
        }
        return recovered;
    }
}
