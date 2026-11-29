package corp.bewolf.atlasmobile;

import android.app.NotificationManager;
import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import org.json.*;

/**
 * Bounded, application-private local journal of the Pixel agent.
 *
 * Privacy contract, unchanged from 0.38 and widened to SMS: titles and previews stay in
 * this SQLite database on the phone. The gateway only receives counters, kinds, package
 * names, timestamps and digest prefixes, unless the device owner explicitly turns on
 * "titles to the Hub" in the Veille screen.
 *
 * Schema 2 adds event_time, conversation, sources and digest. The 0.38 onUpgrade threw
 * IllegalStateException, which would have made the application unusable after an update;
 * a real migration is performed instead and the existing rows are kept.
 */
public final class WatchStore extends SQLiteOpenHelper {
    static final int SCHEMA = 3;
    static final int MAX_FOREGROUND = 200;
    static final int MAX_ROWS = 2000;
    static final long MAX_AGE_MS = 14L * 86400000L;

    private static WatchStore instance;
    final Context context;
    private String lastApp = "";
    private long lastAppAt;
    static volatile String error = "";
    static volatile String migration = "";

    static synchronized WatchStore get(Context c) {
        if (instance == null) instance = new WatchStore(c.getApplicationContext());
        return instance;
    }
    private WatchStore(Context c) { super(c, "atlas_watch.db", null, SCHEMA); context = c; }

    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE events(id INTEGER PRIMARY KEY, time INTEGER NOT NULL,"
            + " event_time INTEGER NOT NULL DEFAULT 0, kind TEXT NOT NULL, app TEXT NOT NULL,"
            + " conversation TEXT NOT NULL DEFAULT '', title TEXT NOT NULL, preview TEXT NOT NULL,"
            + " sources TEXT NOT NULL DEFAULT '', digest TEXT NOT NULL DEFAULT '',"
            + " fingerprint TEXT UNIQUE)");
        indexes(db);
        db.execSQL("CREATE TABLE apps(app TEXT PRIMARY KEY, last INTEGER NOT NULL, seen INTEGER NOT NULL,"
            + " notifications INTEGER NOT NULL DEFAULT 0, foreground INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE audit(id INTEGER PRIMARY KEY, time INTEGER NOT NULL,"
            + " actor TEXT NOT NULL, action TEXT NOT NULL, detail TEXT NOT NULL, outcome TEXT NOT NULL)");
        db.execSQL("CREATE TABLE pending(token TEXT PRIMARY KEY, time INTEGER NOT NULL,"
            + " action TEXT NOT NULL, detail TEXT NOT NULL, state TEXT NOT NULL)");
        migration = "schema_created";
    }
    private void indexes(SQLiteDatabase db) {
        db.execSQL("CREATE INDEX IF NOT EXISTS events_digest ON events(digest, time)");
        db.execSQL("CREATE INDEX IF NOT EXISTS events_time ON events(time)");
        db.execSQL("CREATE INDEX IF NOT EXISTS events_kind ON events(kind, time)");
    }
    /** Real migration: the journal of an already installed phone must survive the update. */
    public void onUpgrade(SQLiteDatabase db, int before, int after) {
        if (before < 2) {
            add(db, "events", "event_time INTEGER NOT NULL DEFAULT 0");
            add(db, "events", "conversation TEXT NOT NULL DEFAULT ''");
            add(db, "events", "sources TEXT NOT NULL DEFAULT ''");
            add(db, "events", "digest TEXT NOT NULL DEFAULT ''");
            db.execSQL("UPDATE events SET event_time = time WHERE event_time = 0");
            db.execSQL("CREATE TABLE IF NOT EXISTS apps(app TEXT PRIMARY KEY, last INTEGER NOT NULL, seen INTEGER NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS audit(id INTEGER PRIMARY KEY, time INTEGER NOT NULL,"
                + " actor TEXT NOT NULL, action TEXT NOT NULL, detail TEXT NOT NULL, outcome TEXT NOT NULL)");
            db.execSQL("CREATE TABLE IF NOT EXISTS pending(token TEXT PRIMARY KEY, time INTEGER NOT NULL,"
                + " action TEXT NOT NULL, detail TEXT NOT NULL, state TEXT NOT NULL)");
            indexes(db);
        }
        if (before < 3) {
            // Un seul compteur melangeait notifications et passages au premier plan, ce qui
            // empechait de dire si une application de courrier avait publie quelque chose.
            add(db, "apps", "notifications INTEGER NOT NULL DEFAULT 0");
            add(db, "apps", "foreground INTEGER NOT NULL DEFAULT 0");
        }
        migration = "migrated_" + before + "_to_" + after;
    }
    public void onDowngrade(SQLiteDatabase db, int before, int after) { migration = "downgrade_refused"; }
    private void add(SQLiteDatabase db, String table, String column) {
        try { db.execSQL("ALTER TABLE " + table + " ADD COLUMN " + column); }
        catch (Exception already) { /* column already present */ }
    }

    SharedPreferences preferences() { return context.getSharedPreferences("atlas_watch", 0); }
    boolean enabled() { return preferences().getBoolean("enabled", true); }
    boolean allApps() { return preferences().getBoolean("all_apps", false); }
    boolean smsEnabled() { return preferences().getBoolean("sms", false); }
    boolean confirmLaunch() { return preferences().getBoolean("confirm_launch", true); }
    boolean activityEnabled() { return preferences().getBoolean("activity", true); }

    /** A package is watched when the owner selected it, or in "all applications" mode. */
    boolean selected(String app) {
        if (app == null || app.isEmpty()) return false;
        if (app.equals(context.getPackageName())) return false; // never watch our own notifications
        SharedPreferences p = preferences();
        if (p.contains("app:" + app)) return p.getBoolean("app:" + app, false);
        return allApps() || WatchLogic.defaultSelected(app);
    }
    String label(String app) { return WatchLogic.label(app); }

    boolean granted() {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        return manager != null && manager.isNotificationListenerAccessGranted(
            new ComponentName(context, WatchListener.class));
    }
    boolean smsPermission() {
        return context.checkSelfPermission(android.Manifest.permission.RECEIVE_SMS)
            == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
    boolean readSmsPermission() {
        return context.checkSelfPermission(android.Manifest.permission.READ_SMS)
            == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
    static String clip(CharSequence value, int max) { return WatchLogic.clip(value, max); }

    private void bump(String key, long by) {
        preferences().edit().putLong(key, preferences().getLong(key, 0) + by).apply();
    }
    long counter(String key) { return preferences().getLong(key, 0); }
    void mark(String key, long value) { preferences().edit().putLong(key, value).apply(); }

    private void prune(SQLiteDatabase db) {
        db.delete("events", "time < ?", new String[]{Long.toString(System.currentTimeMillis() - MAX_AGE_MS)});
        db.execSQL("DELETE FROM events WHERE id NOT IN (SELECT id FROM events ORDER BY id DESC LIMIT " + MAX_ROWS + ")");
        db.execSQL("DELETE FROM events WHERE kind = '" + WatchLogic.APP + "' AND id NOT IN"
            + " (SELECT id FROM events WHERE kind = '" + WatchLogic.APP + "' ORDER BY id DESC LIMIT " + MAX_FOREGROUND + ")");
        db.execSQL("DELETE FROM audit WHERE id NOT IN (SELECT id FROM audit ORDER BY id DESC LIMIT 500)");
        db.delete("pending", "time < ?", new String[]{Long.toString(System.currentTimeMillis() - 3600000L)});
    }

    /**
     * Records one observation. Returns true only when it is genuinely new.
     * Level 1: identical observation (same fingerprint) is an update, never a second event,
     * so a sweep of the notification shade may run as often as needed.
     * Level 2: same content seen by another source inside the window is the same event; the
     * source is merely added to the existing row.
     */
    synchronized boolean record(String kind, String app, String conversation, long eventTime,
                                String title, String preview, String sender, String source) {
        boolean test = WatchLogic.TEST.equals(kind);
        if (!enabled()) return false;
        if (!test && !WatchLogic.APP.equals(kind) && !selected(app)) return false;
        if (eventTime <= 0) eventTime = System.currentTimeMillis();
        String safeTitle = clip(title, 200), safePreview = clip(preview, 1000);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            String fingerprint = WatchLogic.fingerprint(kind, app, conversation, eventTime, safeTitle, safePreview);
            String digest = WatchLogic.digest(kind, app, sender, safeTitle, safePreview);
            long now = System.currentTimeMillis();
            seen(db, app, now, kind);
            if (merge(db, "fingerprint = ?", fingerprint, source)) { bump("duplicates_exact", 1); db.setTransactionSuccessful(); return false; }
            if (!WatchLogic.APP.equals(kind) && !digest.isEmpty()) {
                // Compared on the time of the event, not on the time it was read: the same
                // message seen by another source, or re-read hours later by a sweep, keeps
                // its own timestamp while the reading time differs.
                try (Cursor c = db.rawQuery("SELECT id, sources FROM events WHERE digest = ?"
                        + " AND ABS(event_time - ?) <= ? ORDER BY id DESC LIMIT 1",
                        new String[]{digest, Long.toString(eventTime),
                            Long.toString(WatchLogic.CROSS_SOURCE_WINDOW_MS)})) {
                    if (c.moveToFirst()) {
                        ContentValues update = new ContentValues();
                        update.put("sources", WatchLogic.addSource(c.getString(1), source));
                        db.update("events", update, "id = ?", new String[]{Long.toString(c.getLong(0))});
                        bump("duplicates_cross_source", 1);
                        db.setTransactionSuccessful();
                        return false;
                    }
                }
            }
            ContentValues row = new ContentValues();
            row.put("time", now); row.put("event_time", eventTime); row.put("kind", kind);
            row.put("app", app == null ? "" : app); row.put("conversation", clip(conversation, 120));
            row.put("title", safeTitle); row.put("preview", safePreview);
            row.put("sources", WatchLogic.addSource("", source)); row.put("digest", digest);
            row.put("fingerprint", fingerprint);
            long id = db.insertWithOnConflict("events", null, row, SQLiteDatabase.CONFLICT_IGNORE);
            prune(db);
            db.setTransactionSuccessful();
            if (id < 0) { bump("duplicates_exact", 1); return false; }
            bump("recorded", 1);
            bump("recorded_" + kind, 1);
            mark("last_event_ms", now);
            error = "";
            return true;
        } catch (Exception e) { error = e.getClass().getSimpleName() + ":" + String.valueOf(e.getMessage()); return false; }
        finally { db.endTransaction(); }
    }
    private boolean merge(SQLiteDatabase db, String where, String value, String source) {
        try (Cursor c = db.rawQuery("SELECT id, sources FROM events WHERE " + where, new String[]{value})) {
            if (!c.moveToFirst()) return false;
            ContentValues update = new ContentValues();
            update.put("sources", WatchLogic.addSource(c.getString(1), source));
            db.update("events", update, "id = ?", new String[]{Long.toString(c.getLong(0))});
            return true;
        }
    }
    private void seen(SQLiteDatabase db, String app, long now, String kind) {
        if (app == null || app.isEmpty()) return;
        boolean foreground = WatchLogic.APP.equals(kind);
        db.execSQL("INSERT INTO apps(app, last, seen, notifications, foreground) VALUES(?,?,1,?,?)"
            + " ON CONFLICT(app) DO UPDATE SET last = ?, seen = seen + 1,"
            + " notifications = notifications + ?, foreground = foreground + ?",
            new Object[]{app, now, foreground ? 0 : 1, foreground ? 1 : 0,
                now, foreground ? 0 : 1, foreground ? 1 : 0});
    }

    /** SMS seen by the system broadcast or resynchronised from the provider. */
    synchronized boolean recordSms(String sender, String body, long when, String source) {
        if (!smsEnabled()) return false;
        return record(WatchLogic.SMS, "com.google.android.apps.messaging",
            WatchLogic.normalizeSender(sender), when, sender, body, sender, source);
    }

    /**
     * Le journal d'activite exige une selection explicite de l'application : le mode
     * « toutes les applications » ne vaut que pour les notifications. Sinon le clavier et
     * le lanceur remplissent le journal et chassent les mails.
     */
    boolean foregroundWatched(String app) {
        if (app == null || app.isEmpty() || WatchLogic.foregroundNoise(app)) return false;
        if (app.equals(context.getPackageName())) return false;
        return preferences().getBoolean("app:" + app, WatchLogic.defaultSelected(app));
    }

    synchronized void activity(CharSequence packageName) {
        String app = packageName == null ? "" : packageName.toString();
        if (!enabled() || !activityEnabled() || !foregroundWatched(app)) return;
        long now = System.currentTimeMillis();
        if (app.equals(lastApp) && now - lastAppAt < 1500) return;
        lastApp = app; lastAppAt = now;
        record(WatchLogic.APP, app, "", now, "Application affichee", "", "", "foreground");
    }

    synchronized void audit(String actor, String action, String detail, String outcome) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            ContentValues row = new ContentValues();
            row.put("time", System.currentTimeMillis()); row.put("actor", clip(actor, 40));
            row.put("action", clip(action, 60)); row.put("detail", clip(detail, 200));
            row.put("outcome", clip(outcome, 120));
            db.insert("audit", null, row);
        } catch (Exception e) { error = e.getClass().getSimpleName(); }
    }

    /** Metadata only: this object is what the gateway may transmit. */
    synchronized JSONObject status() throws JSONException {
        SQLiteDatabase db = getWritableDatabase(); prune(db);
        long count = 0, last = 0;
        try (Cursor c = db.rawQuery("SELECT COUNT(*), COALESCE(MAX(time),0) FROM events", null)) {
            if (c.moveToFirst()) { count = c.getLong(0); last = c.getLong(1); }
        }
        JSONObject kinds = new JSONObject();
        try (Cursor c = db.rawQuery("SELECT kind, COUNT(*), COALESCE(MAX(time),0) FROM events GROUP BY kind", null)) {
            while (c.moveToNext())
                kinds.put(c.getString(0), new JSONObject().put("count", c.getLong(1)).put("last_ms", c.getLong(2)));
        }
        return new JSONObject()
            .put("enabled", enabled()).put("notification_access", granted())
            .put("listener_connected", WatchListener.connected)
            .put("all_apps", allApps()).put("sms_watch", smsEnabled())
            .put("sms_permission", smsPermission()).put("read_sms_permission", readSmsPermission())
            .put("titles_to_hub", false).put("content_export", "jamais")
            .put("confirm_launch", confirmLaunch())
            .put("local_events", count).put("last_event_ms", last).put("by_kind", kinds)
            .put("recorded_total", counter("recorded"))
            .put("duplicates_exact", counter("duplicates_exact"))
            .put("duplicates_cross_source", counter("duplicates_cross_source"))
            .put("backlog_recovered", counter("backlog_recovered"))
            .put("sweeps", counter("sweeps")).put("last_sweep_ms", counter("last_sweep_ms"))
            .put("sms_resyncs", counter("sms_resyncs")).put("last_sms_resync_ms", counter("last_sms_resync_ms"))
            .put("schema", SCHEMA).put("migration", migration)
            .put("migration_merged", counter("migration_merged"))
            .put("reconciled", preferences().getBoolean("reconciled_v2", false))
            .put("last_error", error).put("content_location", "phone_only");
    }

    /**
     * Journal destine a la passerelle : aucun titre, aucun apercu, jamais. Filtrable par
     * type et par application, et paginable par curseur decroissant sur l'identifiant.
     */
    synchronized JSONObject events(String kinds, String app, long before, long since, int limit)
            throws JSONException {
        SQLiteDatabase db = getWritableDatabase();
        StringBuilder where = new StringBuilder("time > ?");
        java.util.List<String> args = new java.util.ArrayList<String>();
        args.add(Long.toString(Math.max(0, since)));
        if (before > 0) { where.append(" AND id < ?"); args.add(Long.toString(before)); }
        if (app != null && !app.isEmpty()) { where.append(" AND app = ?"); args.add(app); }
        String wanted = kinds == null ? "" : kinds.trim();
        if (wanted.isEmpty()) {
            // Par defaut l'activite des applications est exclue : c'est du volume, pas un message.
            where.append(" AND kind <> ?");
            args.add(WatchLogic.APP);
        } else if (!wanted.equals("tous")) {
            String[] list = wanted.split(",");
            StringBuilder in = new StringBuilder();
            for (String one : list) {
                if (one.trim().isEmpty()) continue;
                in.append(in.length() == 0 ? "" : ",").append("?");
                args.add(one.trim());
            }
            if (in.length() > 0) where.append(" AND kind IN (").append(in).append(")");
        }
        int bounded = Math.max(1, Math.min(200, limit));
        JSONArray result = new JSONArray();
        long lowest = 0;
        try (Cursor c = db.rawQuery("SELECT id, time, event_time, kind, app, sources, digest,"
                + " LENGTH(title), LENGTH(preview) FROM events WHERE " + where
                + " ORDER BY id DESC LIMIT " + bounded, args.toArray(new String[0]))) {
            while (c.moveToNext()) {
                lowest = c.getLong(0);
                result.put(new JSONObject()
                    .put("id", c.getLong(0)).put("time", c.getLong(1))
                    .put("event_time", c.getLong(2)).put("kind", c.getString(3))
                    .put("app", c.getString(4)).put("sources", c.getString(5))
                    .put("digest8", clip(c.getString(6), 8))
                    .put("title_length", c.getInt(7)).put("preview_length", c.getInt(8)));
            }
        }
        return new JSONObject().put("events", result).put("count", result.length())
            .put("next_before", result.length() < bounded ? 0 : lowest)
            .put("content_export", "jamais");
    }

    /**
     * Sonde de reception : dit si un marqueur fourni par l'operateur apparait dans un
     * evenement journalise, et renvoie seulement les metadonnees de cet evenement. Sert a
     * prouver une reception sans exporter de titre ni de contenu.
     */
    synchronized JSONObject match(String needle, int limit) throws JSONException {
        JSONObject answer = new JSONObject().put("needle_length",
            needle == null ? 0 : needle.length()).put("content_export", "jamais");
        if (!WatchLogic.validNeedle(needle))
            return answer.put("error", "marqueur de 4 a 64 caracteres attendu");
        SQLiteDatabase db = getWritableDatabase();
        JSONArray result = new JSONArray();
        String like = "%" + needle + "%";
        try (Cursor c = db.rawQuery("SELECT id, time, event_time, kind, app, sources, digest"
                + " FROM events WHERE title LIKE ? OR preview LIKE ? ORDER BY id DESC LIMIT "
                + Math.max(1, Math.min(20, limit)), new String[]{like, like})) {
            while (c.moveToNext()) result.put(new JSONObject()
                .put("id", c.getLong(0)).put("time", c.getLong(1))
                .put("event_time", c.getLong(2)).put("kind", c.getString(3))
                .put("app", c.getString(4)).put("sources", c.getString(5))
                .put("digest8", clip(c.getString(6), 8)));
        }
        audit("agent", "sonde_reception", "longueur=" + needle.length(),
            result.length() + " correspondance(s)");
        return answer.put("matches", result).put("found", result.length() > 0);
    }

    /** Full journal, shown on the phone screen only. */
    synchronized JSONArray recent(int limit) throws JSONException {
        SQLiteDatabase db = getWritableDatabase(); prune(db);
        JSONArray result = new JSONArray();
        try (Cursor c = db.rawQuery("SELECT time, kind, app, title, preview, sources, conversation"
                + " FROM events ORDER BY id DESC LIMIT " + Math.max(1, Math.min(200, limit)), null)) {
            while (c.moveToNext()) result.put(new JSONObject()
                .put("time", c.getLong(0)).put("kind", c.getString(1)).put("app", c.getString(2))
                .put("title", c.getString(3)).put("preview", c.getString(4))
                .put("sources", c.getString(5)).put("conversation", c.getString(6)));
        }
        return result;
    }

    /** Applications that actually posted a notification, so the owner can select the right ones. */
    synchronized JSONArray observedApps() throws JSONException {
        SQLiteDatabase db = getWritableDatabase();
        JSONArray result = new JSONArray();
        try (Cursor c = db.rawQuery("SELECT app, last, seen, notifications, foreground FROM apps"
                + " ORDER BY notifications DESC, last DESC LIMIT 60", null)) {
            while (c.moveToNext()) result.put(new JSONObject().put("app", c.getString(0))
                .put("last_ms", c.getLong(1)).put("seen", c.getLong(2))
                .put("notifications", c.getLong(3)).put("foreground", c.getLong(4))
                .put("selected", selected(c.getString(0)))
                .put("foreground_watched", foregroundWatched(c.getString(0))));
        }
        return result;
    }

    synchronized JSONArray auditTail(int limit) throws JSONException {
        SQLiteDatabase db = getWritableDatabase();
        JSONArray result = new JSONArray();
        try (Cursor c = db.rawQuery("SELECT time, actor, action, detail, outcome FROM audit"
                + " ORDER BY id DESC LIMIT " + Math.max(1, Math.min(100, limit)), null)) {
            while (c.moveToNext()) result.put(new JSONObject().put("time", c.getLong(0))
                .put("actor", c.getString(1)).put("action", c.getString(2))
                .put("detail", c.getString(3)).put("outcome", c.getString(4)));
        }
        return result;
    }

    /**
     * One-shot reconciliation after the migration from schema 1. Rows written by 0.38 have
     * no content digest, and their fingerprint used another formula, so a sweep could record
     * a notification still on screen a second time. Their digest is computed, then rows that
     * describe the same event are collapsed into the oldest one.
     */
    synchronized int reconcile() {
        if (preferences().getBoolean("reconciled_v2", false)) return 0;
        SQLiteDatabase db = getWritableDatabase();
        int merged = 0;
        db.beginTransaction();
        try {
            java.util.List<long[]> ids = new java.util.ArrayList<long[]>();
            java.util.List<String> digests = new java.util.ArrayList<String>();
            try (Cursor c = db.rawQuery("SELECT id, kind, app, title, preview FROM events"
                    + " WHERE digest = ''", null)) {
                while (c.moveToNext()) {
                    ids.add(new long[]{c.getLong(0)});
                    digests.add(WatchLogic.digest(c.getString(1), c.getString(2), c.getString(3),
                        c.getString(3), c.getString(4)));
                }
            }
            for (int i = 0; i < ids.size(); i++) {
                ContentValues values = new ContentValues();
                values.put("digest", digests.get(i));
                values.put("sources", "0.38");
                db.update("events", values, "id = ?", new String[]{Long.toString(ids.get(i)[0])});
            }
            java.util.List<String> keptDigest = new java.util.ArrayList<String>();
            java.util.List<Long> keptTime = new java.util.ArrayList<Long>();
            java.util.List<Long> keptId = new java.util.ArrayList<Long>();
            java.util.List<Long> drop = new java.util.ArrayList<Long>();
            try (Cursor c = db.rawQuery("SELECT id, digest, event_time, sources FROM events"
                    + " WHERE kind <> ? ORDER BY id ASC", new String[]{WatchLogic.APP})) {
                while (c.moveToNext()) {
                    long id = c.getLong(0), when = c.getLong(2);
                    String digest = c.getString(1), sources = c.getString(3);
                    int found = -1;
                    for (int i = 0; i < keptDigest.size(); i++)
                        if (keptDigest.get(i).equals(digest)
                                && Math.abs(keptTime.get(i) - when) <= WatchLogic.CROSS_SOURCE_WINDOW_MS) {
                            found = i; break;
                        }
                    if (found < 0 || digest.isEmpty()) {
                        keptDigest.add(digest); keptTime.add(when); keptId.add(id);
                    } else {
                        ContentValues values = new ContentValues();
                        values.put("sources", WatchLogic.addSource(sources, "reconcilie"));
                        db.update("events", values, "id = ?", new String[]{Long.toString(keptId.get(found))});
                        drop.add(id);
                    }
                }
            }
            for (Long id : drop) {
                db.delete("events", "id = ?", new String[]{Long.toString(id)});
                merged++;
            }
            db.setTransactionSuccessful();
        } catch (Exception e) {
            error = "reconcile:" + e.getClass().getSimpleName();
            return 0;
        } finally { db.endTransaction(); }
        preferences().edit().putBoolean("reconciled_v2", true).apply();
        mark("migration_merged", merged);
        audit("agent", "reconcile_schema2", "lignes fusionnees=" + merged, "unique");
        return merged;
    }

    synchronized void clear() {
        getWritableDatabase().delete("events", null, null);
        audit("phone", "clear_journal", "events", "cleared");
    }
    synchronized long maxEventTime(String kind) {
        try (Cursor c = getWritableDatabase().rawQuery(
                "SELECT COALESCE(MAX(event_time),0) FROM events WHERE kind = ?", new String[]{kind})) {
            return c.moveToFirst() ? c.getLong(0) : 0;
        } catch (Exception e) { return 0; }
    }
}
