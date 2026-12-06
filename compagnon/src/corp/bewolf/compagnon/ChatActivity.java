package corp.bewolf.compagnon;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Ecran unique de conversation : l'avatar, les bulles, le clavier et le micro. */
public final class ChatActivity extends Activity {

    private static final int ASK_MIC = 41;

    private Store store;
    private Voice voice;
    private BrainCall brain;
    private Persona persona;

    private ImageView avatar;
    private TextView nameLabel;
    private TextView status;
    private LinearLayout bubbles;
    private ScrollView scroll;
    private EditText input;
    private Button send;
    private ImageButton mic;

    private boolean waiting;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_chat);

        store = new Store(this);
        voice = new Voice(this);
        brain = new BrainCall();
        persona = store.loadPersona();

        avatar = (ImageView) findViewById(R.id.avatar);
        nameLabel = (TextView) findViewById(R.id.name);
        status = (TextView) findViewById(R.id.status);
        bubbles = (LinearLayout) findViewById(R.id.bubbles);
        scroll = (ScrollView) findViewById(R.id.scroll);
        input = (EditText) findViewById(R.id.input);
        send = (Button) findViewById(R.id.send);
        mic = (ImageButton) findViewById(R.id.mic);

        findViewById(R.id.settings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                voice.stopSpeaking();
                startActivity(new Intent(ChatActivity.this, PersonaActivity.class));
            }
        });
        send.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                submit(input.getText().toString());
            }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView view, int actionId, android.view.KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    submit(input.getText().toString());
                    return true;
                }
                return false;
            }
        });
        mic.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                startDictation();
            }
        });
        avatar.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                voice.stopSpeaking();
            }
        });

        restoreConversation();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Le personnage a pu etre modifie dans l'autre ecran : nom, avatar et voix suivent.
        persona = store.loadPersona();
        applyPersona();
    }

    @Override
    protected void onPause() {
        super.onPause();
        voice.stopSpeaking();
        voice.cancelListening();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        voice.release();
        brain.shutdown();
        store.close();
    }

    private void applyPersona() {
        Persona p = persona.normalized();
        nameLabel.setText(p.name);
        voice.apply(p);
        if (p.avatarUri.isEmpty()) {
            avatar.setImageResource(R.drawable.avatar_defaut);
            return;
        }
        try {
            avatar.setImageURI(Uri.parse(p.avatarUri));
            if (avatar.getDrawable() == null) {
                avatar.setImageResource(R.drawable.avatar_defaut);
            }
        } catch (Exception unreadable) {
            avatar.setImageResource(R.drawable.avatar_defaut);
        }
    }

    private void restoreConversation() {
        List<Turn> history = store.recentTurns(60);
        for (int i = 0; i < history.size(); i++) {
            addBubble(history.get(i).fromUser(), history.get(i).text);
        }
        if (history.isEmpty()) {
            String greeting = persona.normalized().greeting;
            if (!greeting.isEmpty()) {
                addBubble(false, greeting);
            }
        }
        scrollDown();
    }

    private void submit(String rawText) {
        final String text = rawText == null ? "" : rawText.trim();
        if (text.isEmpty() || waiting) {
            return;
        }
        input.setText("");
        hideKeyboard();
        voice.stopSpeaking();
        addBubble(true, text);
        store.addTurn(new Turn(Turn.USER, text));
        scrollDown();
        setWaiting(true);

        List<Turn> history = store.recentTurns(persona.normalized().historyTurns + 4);
        // Le tour qui vient d'etre enregistre est deja dans l'historique :
        // il est retire ici pour ne pas etre envoye deux fois.
        List<Turn> previous = new ArrayList<Turn>(history);
        if (!previous.isEmpty()) {
            previous.remove(previous.size() - 1);
        }
        brain.ask(persona, store.facts(40), previous, text, new BrainCall.Listener() {
            @Override
            public void onReply(String reply, List<String> memos) {
                setWaiting(false);
                addBubble(false, reply);
                store.addTurn(new Turn(Turn.ASSISTANT, reply));
                for (int i = 0; i < memos.size(); i++) {
                    store.addFact(memos.get(i));
                }
                scrollDown();
                if (persona.normalized().speakReplies) {
                    voice.speak(reply);
                }
            }

            @Override
            public void onFailure(String message) {
                setWaiting(false);
                status.setText(message);
                status.setVisibility(View.VISIBLE);
            }
        });
    }

    private void startDictation() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, ASK_MIC);
            return;
        }
        if (voice.listening()) {
            voice.cancelListening();
            status.setVisibility(View.GONE);
            return;
        }
        status.setText("J'ecoute...");
        status.setVisibility(View.VISIBLE);
        voice.listen(new Voice.Heard() {
            @Override
            public void onText(String text) {
                status.setVisibility(View.GONE);
                submit(text);
            }

            @Override
            public void onFailure(String message) {
                status.setText(message);
                status.setVisibility(View.VISIBLE);
            }
        });
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != ASK_MIC) {
            return;
        }
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            startDictation();
        } else {
            Toast.makeText(this, "Sans micro, la conversation reste au clavier.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void setWaiting(boolean busy) {
        waiting = busy;
        send.setEnabled(!busy);
        if (busy) {
            status.setText(persona.normalized().name + " reflechit...");
            status.setVisibility(View.VISIBLE);
        } else {
            status.setVisibility(View.GONE);
        }
    }

    private void addBubble(boolean fromUser, String text) {
        if (TextUtils.isEmpty(text)) {
            return;
        }
        TextView bubble = new TextView(this);
        bubble.setText(text);
        bubble.setTextSize(16f);
        bubble.setTextColor(0xFFF2F2F7);
        bubble.setBackgroundResource(fromUser ? R.drawable.bulle_moi : R.drawable.bulle_elle);
        bubble.setPadding(dp(14), dp(10), dp(14), dp(10));
        if (!fromUser) {
            bubble.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.gravity = fromUser ? Gravity.END : Gravity.START;
        params.topMargin = dp(6);
        params.leftMargin = fromUser ? dp(48) : 0;
        params.rightMargin = fromUser ? 0 : dp(48);
        bubble.setLayoutParams(params);
        bubbles.addView(bubble);
    }

    private void scrollDown() {
        scroll.post(new Runnable() {
            @Override
            public void run() {
                scroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private void hideKeyboard() {
        InputMethodManager manager =
                (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(input.getWindowToken(), 0);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
