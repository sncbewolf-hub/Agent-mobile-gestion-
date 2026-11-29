package corp.bewolf.atlasmobile;

import java.security.MessageDigest;
import java.util.Locale;

/**
 * Pure detection logic of the local Pixel agent: classification, deduplication keys
 * and redaction. No Android dependency on purpose, so WatchLogicTest can prove this
 * logic on a desktop JVM before any APK reaches the phone.
 *
 * Two independent dedup levels:
 *  - fingerprint: exact identity of one observation (kind, app, conversation, event
 *    time, content). UNIQUE in SQLite, so re-reading the notification shade any number
 *    of times can never create a second row.
 *  - digest: content identity, timestamp and source removed. Combined with
 *    CROSS_SOURCE_WINDOW_MS it collapses the same message seen twice, for instance one
 *    SMS seen by the system broadcast and by the Messages notification.
 */
public final class WatchLogic {
    private WatchLogic() {}

    public static final String EMAIL = "email";
    public static final String SMS = "sms";
    public static final String MESSAGE = "message";
    public static final String NOTIFICATION = "notification";
    public static final String APP = "app_foreground";
    public static final String TEST = "test_notification";

    /** Same message seen by two sources within this delay is one event. */
    public static final long CROSS_SOURCE_WINDOW_MS = 120000L;

    /** package, human label, family. The family decides the kind; the Android category is only a fallback. */
    public static final String[][] KNOWN = {
        {"com.google.android.gm", "Gmail", EMAIL},
        {"com.microsoft.office.outlook", "Outlook", EMAIL},
        {"ch.protonmail.android", "Proton Mail", EMAIL},
        {"com.fsck.k9", "K-9 Mail", EMAIL},
        {"com.yahoo.mobile.client.android.mail", "Yahoo Mail", EMAIL},
        {"com.samsung.android.email.provider", "E-mail Samsung", EMAIL},
        {"com.google.android.apps.messaging", "Messages (SMS)", SMS},
        {"com.android.mms", "SMS", SMS},
        {"com.whatsapp", "WhatsApp", MESSAGE},
        {"org.thoughtcrime.securesms", "Signal", MESSAGE},
        {"org.telegram.messenger", "Telegram", MESSAGE},
        {"com.microsoft.teams", "Teams", MESSAGE},
        {"com.Slack", "Slack", MESSAGE},
        {"com.linkedin.android", "LinkedIn", NOTIFICATION}
    };

    /** Applications watched as soon as the feature is enabled, as asked by the device owner. */
    private static final String[] DEFAULT_SELECTED = {
        "com.linkedin.android", "com.google.android.gm",
        "com.microsoft.office.outlook", "com.google.android.apps.messaging"
    };

    public static boolean known(String application) {
        return family(application) != null;
    }

    public static String family(String application) {
        if (application == null) return null;
        for (String[] entry : KNOWN) if (entry[0].equals(application)) return entry[2];
        return null;
    }

    public static String label(String application) {
        if (application == null) return "";
        for (String[] entry : KNOWN) if (entry[0].equals(application)) return entry[1];
        return application;
    }

    /**
     * Paquets exclus du journal d'activite au premier plan. Un clavier, un lanceur ou
     * l'interface systeme passent au premier plan en permanence : 32 des 50 derniers
     * evenements venaient du clavier, ce qui noyait les mails et les messages.
     */
    public static boolean foregroundNoise(String application) {
        if (application == null || application.isEmpty()) return true;
        String value = application.toLowerCase(Locale.ROOT);
        return value.equals("android")
            || value.equals("com.android.systemui")
            || value.contains("inputmethod")
            || value.contains("launcher")
            || value.contains("ext.services")
            || value.contains("permissioncontroller")
            || value.contains("packageinstaller");
    }

    /** Longueur acceptee pour une sonde de reception, qui ne renvoie aucun contenu. */
    public static boolean validNeedle(String needle) {
        return needle != null && needle.length() >= 4 && needle.length() <= 64;
    }

    public static boolean defaultSelected(String application) {
        for (String entry : DEFAULT_SELECTED) if (entry.equals(application)) return true;
        return false;
    }

    /**
     * Classification of one observation. The package family is authoritative because the
     * Android category is often absent: 0.38 classified every Gmail notification as a plain
     * "notification" whenever Gmail omitted CATEGORY_EMAIL.
     */
    public static String kind(String application, String category, boolean test) {
        if (test) return TEST;
        String family = family(application);
        if (family != null) return family;
        if ("email".equals(category)) return EMAIL;
        if ("msg".equals(category) || "message".equals(category)) return MESSAGE;
        return NOTIFICATION;
    }

    public static boolean incoming(String kind) {
        return EMAIL.equals(kind) || SMS.equals(kind) || MESSAGE.equals(kind);
    }

    public static String clip(CharSequence value, int max) {
        String text = value == null ? "" : value.toString();
        return text.length() <= max ? text : text.substring(0, max);
    }

    public static String sha256(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes("UTF-8"));
            StringBuilder result = new StringBuilder(64);
            for (byte b : hash) result.append(String.format(Locale.ROOT, "%02x", b & 255));
            return result.toString();
        } catch (Exception impossible) {
            throw new IllegalStateException("SHA-256 absent", impossible);
        }
    }

    /** Exact identity of one observation; a replayed sweep produces the same value. */
    public static String eventKey(String kind, String application, String conversation,
                                 long eventTime, String title, String text) {
        return kind + "|" + nullSafe(application) + "|" + nullSafe(conversation) + "|" + eventTime
            + "|" + sha256(nullSafe(title) + "\u0000" + nullSafe(text));
    }

    public static String fingerprint(String kind, String application, String conversation,
                                     long eventTime, String title, String text) {
        return sha256(eventKey(kind, application, conversation, eventTime, title, text));
    }

    /**
     * Content identity without timestamp. SMS and chat messages drop the application and the
     * sender as well, because the system broadcast reports a phone number while the
     * notification reports a contact name for the very same message.
     */
    public static String digest(String kind, String application, String sender,
                                String title, String text) {
        if (SMS.equals(kind) || MESSAGE.equals(kind))
            return sha256("msg|" + normalizeBody(text.isEmpty() ? title : text));
        return sha256(kind + "|" + nullSafe(application) + "|" + normalizeBody(title)
            + "|" + normalizeBody(text));
    }

    /** Keeps the comparable part of a phone number, else a trimmed lowercase name. */
    public static String normalizeSender(String sender) {
        String value = nullSafe(sender).trim();
        String digits = value.replaceAll("[^0-9]", "");
        if (digits.length() >= 9 && value.replaceAll("[0-9+ ().-]", "").isEmpty())
            return digits.substring(digits.length() - 9);
        return value.toLowerCase(Locale.ROOT);
    }

    public static String normalizeBody(String body) {
        String value = nullSafe(body).replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
        return value.length() <= 400 ? value : value.substring(0, 400);
    }

    public static boolean withinWindow(long earlier, long later) {
        return later - earlier <= CROSS_SOURCE_WINDOW_MS && later >= earlier;
    }

    /** Sources that saw one event, kept as a short ordered list without repetition. */
    public static String addSource(String sources, String source) {
        String current = nullSafe(sources);
        if (source == null || source.isEmpty()) return current;
        for (String entry : current.split(",")) if (entry.equals(source)) return current;
        return current.isEmpty() ? source : current + "," + source;
    }

    private static String nullSafe(String value) { return value == null ? "" : value; }
}
