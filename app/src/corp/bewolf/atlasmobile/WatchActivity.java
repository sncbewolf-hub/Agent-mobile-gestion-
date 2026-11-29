package corp.bewolf.atlasmobile;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.provider.Settings;
import android.view.WindowManager;
import android.widget.*;
import org.json.*;

/**
 * Veille screen: the only place where the content of the journal is readable, and the only
 * place where a sensitive action of the agent can be confirmed. FLAG_SECURE forbids any
 * screenshot or screen capture of this screen, including by the pilotage.
 */
public class WatchActivity extends Activity {
    static final int REQUEST_POST = 92, REQUEST_SMS = 93;
    WatchStore store;
    TextView state, journal;
    LinearLayout pendingBox, appsBox;
    final Handler handler = new Handler(Looper.getMainLooper());
    final Runnable refresh = new Runnable() { public void run() { render(); handler.postDelayed(this, 2000); } };

    Button button(LinearLayout box, String label, Runnable action) {
        Button b = new Button(this); b.setText(label); b.setAllCaps(false);
        b.setOnClickListener(v -> action.run()); box.addView(b); return b;
    }
    CheckBox toggle(LinearLayout box, String label, String key, boolean initial, Runnable after) {
        CheckBox view = new CheckBox(this); view.setText(label); view.setChecked(initial);
        view.setOnCheckedChangeListener((v, checked) -> {
            store.preferences().edit().putBoolean(key, checked).commit();
            store.audit("phone", "reglage", key + "=" + checked, "applique");
            if (after != null) after.run();
            render();
        });
        box.addView(view); return view;
    }
    TextView text(LinearLayout box, String value) {
        TextView view = new TextView(this); view.setText(value); box.addView(view); return view;
    }

    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        store = WatchStore.get(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL); box.setPadding(24, 24, 24, 24);
        ScrollView scroll = new ScrollView(this); scroll.addView(box); setContentView(scroll);

        TextView title = new TextView(this);
        title.setText("Veille du Pixel"); title.setTextSize(24); box.addView(title);
        state = new TextView(this); state.setTextIsSelectable(true); box.addView(state);
        text(box, "Mails, SMS, messages et notifications des applications cochées, plus les"
            + " passages au premier plan. Le journal reste sur ce téléphone : 14 jours,"
            + " 2000 événements au maximum. La passerelle ne reçoit que des compteurs,"
            + " sauf si tu autorises l'envoi des titres.");

        toggle(box, "Activer la veille locale", "enabled", store.enabled(),
            () -> { WatchListener.rebind(this); WatchListener.sweep("reglage"); });
        toggle(box, "SMS : détecter la réception (permission Android)", "sms", store.smsEnabled(),
            () -> { if (store.smsEnabled()) askSms(); });
        toggle(box, "Toutes les applications pour les notifications", "all_apps", store.allApps(),
            () -> WatchListener.sweep("tous_apps"));
        toggle(box, "Journaliser les applications affichées", "activity", store.activityEnabled(), null);
        toggle(box, "Confirmer sur le téléphone avant d'ouvrir une application",
            "confirm_launch", store.confirmLaunch(), null);
        text(box, "Les titres et les contenus ne sortent jamais du telephone : la passerelle"
            + " ne recoit que des compteurs et des horodatages.");

        text(box, "\nApplications suivies");
        for (String[] app : WatchLogic.KNOWN)
            toggle(box, app[1] + "  (" + app[2] + ")", "app:" + app[0], store.selected(app[0]), null);
        appsBox = new LinearLayout(this); appsBox.setOrientation(LinearLayout.VERTICAL); box.addView(appsBox);

        button(box, "Autoriser l'accès aux notifications", this::openNotificationAccess);
        button(box, "Autoriser les SMS", this::askSms);
        button(box, "Tester la réception locale", this::test);
        button(box, "Resynchroniser maintenant", () -> {
            WatchListener.rebind(this);
            int notifications = WatchListener.sweep("bouton");
            int sms = SmsWatcher.resync(this);
            Toast.makeText(this, "Récupéré : " + notifications + " notification(s), "
                + sms + " SMS", Toast.LENGTH_LONG).show();
            render();
        });
        button(box, "Effacer le journal", () -> new AlertDialog.Builder(this)
            .setMessage("Effacer les événements conservés sur ce téléphone ?")
            .setPositiveButton("Effacer", (d, w) -> { store.clear(); render(); })
            .setNegativeButton("Annuler", null).show());

        text(box, "\nDemandes à confirmer");
        pendingBox = new LinearLayout(this); pendingBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(pendingBox);

        journal = new TextView(this); journal.setTextIsSelectable(true); box.addView(journal);
    }

    void openNotificationAccess() {
        Intent intent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                new ComponentName(this, WatchListener.class).flattenToString());
        try { startActivity(intent); }
        catch (ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); }
    }

    /** Android decides; a refusal simply leaves SMS detection on the notification path. */
    void askSms() {
        if (store.smsPermission() && store.readSmsPermission()) {
            Toast.makeText(this, "Permissions SMS déjà accordées.", Toast.LENGTH_SHORT).show();
            SmsWatcher.resync(this); render(); return;
        }
        requestPermissions(new String[]{android.Manifest.permission.RECEIVE_SMS,
            android.Manifest.permission.READ_SMS}, REQUEST_SMS);
    }

    void test() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQUEST_POST);
            return;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("atlas_watch_test",
            "Test de veille local", NotificationManager.IMPORTANCE_DEFAULT));
        manager.notify("atlas-watch-test", 136, new Notification.Builder(this, "atlas_watch_test")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("Atlas — test local")
            .setContentText("Notification synthétique : " + System.currentTimeMillis())
            .setCategory(Notification.CATEGORY_MESSAGE).setAutoCancel(true).build());
        Toast.makeText(this, "Le test doit apparaître dans le journal en test_notification.",
            Toast.LENGTH_LONG).show();
    }

    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == REQUEST_SMS) {
            boolean granted = store.smsPermission();
            store.audit("phone", "permission_sms", "receive=" + granted + " read=" + store.readSmsPermission(),
                granted ? "accordee" : "refusee");
            if (granted) SmsWatcher.resync(this);
            else Toast.makeText(this, "SMS non autorisés : détection par notification seulement.",
                Toast.LENGTH_LONG).show();
        }
        render();
    }

    void render() {
        if (state == null) return;
        try {
            JSONObject s = store.status();
            JSONObject kinds = s.getJSONObject("by_kind");
            StringBuilder counters = new StringBuilder();
            String[] order = {WatchLogic.EMAIL, WatchLogic.SMS, WatchLogic.MESSAGE,
                WatchLogic.NOTIFICATION, WatchLogic.TEST, WatchLogic.APP};
            for (String kind : order)
                if (kinds.has(kind)) counters.append("\n  ").append(kind).append(" : ")
                    .append(kinds.getJSONObject(kind).getLong("count"));
            state.setText("Veille : " + (store.enabled() ? "activée" : "arrêtée")
                + "\nAccès notifications : " + (store.granted() ? "autorisé" : "à autoriser dans Android")
                + "\nÉcoute Android : " + (WatchListener.connected ? "connectée" : "non connectée")
                + "\nSMS : " + (store.smsEnabled()
                    ? (store.smsPermission() ? "diffusion système" + (store.readSmsPermission()
                        ? " + resynchronisation" : " (lecture refusée)") : "permission refusée")
                    : "non surveillés")
                + "\nJournal : " + s.getLong("local_events") + " événements" + counters
                + "\nDoublons écartés : " + s.getLong("duplicates_exact") + " exacts, "
                + s.getLong("duplicates_cross_source") + " multi-sources"
                + "\nRécupérés après coupure : " + s.getLong("backlog_recovered")
                + "\nBalayages : " + s.getLong("sweeps") + " · " + WatchListener.lastSweep
                + "\nAgent : " + WatchAgent.lastTick
                + "\nBase : schéma " + s.getInt("schema") + " · " + s.getString("migration")
                + (WatchStore.error.isEmpty() ? "" : "\nErreur : " + WatchStore.error));

            appsBox.removeAllViews();
            JSONArray observed = store.observedApps();
            boolean header = false;
            for (int i = 0; i < observed.length(); i++) {
                String app = observed.getJSONObject(i).getString("app");
                if (WatchLogic.known(app)) continue;
                if (!header) { text(appsBox, "Autres applications vues récemment"); header = true; }
                toggle(appsBox, app, "app:" + app, store.selected(app), null);
            }

            pendingBox.removeAllViews();
            JSONArray waiting = WatchAgent.pending(this);
            for (int i = 0; i < waiting.length(); i++) {
                JSONObject item = waiting.getJSONObject(i);
                final String token = item.getString("token");
                String line = WatchAgent.label(item.getString("action")) + " "
                    + WatchLogic.label(item.getString("detail")) + " · " + item.getString("state");
                text(pendingBox, line);
                if (!"pending".equals(item.getString("state"))) continue;
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                button(row, "Autoriser", () -> {
                    Toast.makeText(this, "Agent : " + WatchAgent.decide(this, token, true), Toast.LENGTH_LONG).show();
                    render();
                });
                button(row, "Refuser", () -> {
                    Toast.makeText(this, "Agent : " + WatchAgent.decide(this, token, false), Toast.LENGTH_LONG).show();
                    render();
                });
                pendingBox.addView(row);
            }

            StringBuilder body = new StringBuilder("\nÉvénements récents\n");
            JSONArray events = store.recent(60);
            for (int i = 0; i < events.length(); i++) {
                JSONObject event = events.getJSONObject(i);
                body.append("\n").append(android.text.format.DateFormat.format("dd/MM HH:mm:ss", event.getLong("time")))
                    .append(" · ").append(store.label(event.getString("app")))
                    .append(" · ").append(event.getString("kind"))
                    .append(" [").append(event.getString("sources")).append("]")
                    .append("\n").append(event.getString("title"))
                    .append("\n").append(event.getString("preview")).append("\n");
            }
            journal.setText(body.toString());
        } catch (Exception e) {
            state.setText("Diagnostic local : " + e.getClass().getSimpleName() + " " + String.valueOf(e.getMessage()));
        }
    }
    protected void onResume() {
        super.onResume();
        store.reconcile();
        WatchListener.rebind(this);
        WatchListener.sweep("ouverture_ecran");
        handler.removeCallbacks(refresh); handler.post(refresh);
    }
    protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }
}
