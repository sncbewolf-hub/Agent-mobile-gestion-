package corp.bewolf.atlasmobile;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

/**
 * Receives the confirmation given on the phone, from the notification buttons of the agent.
 * Not exported: only this application can trigger it, so a remote request can never
 * confirm itself.
 */
public final class ConfirmReceiver extends BroadcastReceiver {
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String token = intent.getStringExtra("token");
        if (token == null || token.isEmpty()) return;
        boolean allow = "allow".equals(intent.getStringExtra("decision"));
        String outcome = WatchAgent.decide(context, token, allow);
        try { Toast.makeText(context, "Agent : " + outcome, Toast.LENGTH_LONG).show(); }
        catch (Exception ignored) { }
    }
}
