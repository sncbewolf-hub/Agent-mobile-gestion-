package corp.bewolf.compagnon;

import android.app.Activity;
import android.graphics.PixelFormat;
import android.graphics.drawable.ColorDrawable;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;

/**
 * Ecran Personnage : tout ce qui definit la compagne et son cerveau se modifie ici.
 * Rien n'est enregistre tant que « Enregistrer » n'est pas presse.
 */
public final class PersonaActivity extends Activity {

    private static final int PICK_AVATAR = 71;

    private Store store;
    private BrainCall brain;
    private Persona draft;

    private EditText name;
    private EditText greeting;
    private EditText character;
    private EditText aboutUser;
    private EditText voiceLanguage;
    private EditText endpoint;
    private EditText fallbackEndpoint;
    private EditText model;
    private EditText apiKey;
    private EditText maxTokens;
    private EditText historyTurns;
    private CheckBox speakReplies;
    private CheckBox memoryEnabled;
    private CheckBox thinking;
    private CheckBox ollamaNative;
    private CheckBox streaming;
    private EditText contextSize;
    private SeekBar pitch;
    private SeekBar speed;
    private SeekBar temperature;
    private TextView pitchValue;
    private TextView speedValue;
    private TextView temperatureValue;
    private TextView testResult;
    private ImageView preview;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // Ceinture et bretelles : le theme declare deja une fenetre opaque, mais un
        // fond non peint laisse voir l'ecran precedent. Ces deux lignes l'imposent au
        // niveau de la fenetre elle-meme, quel que soit le theme effectivement applique.
        getWindow().setBackgroundDrawable(new ColorDrawable(0xFF05050A));
        getWindow().setFormat(PixelFormat.OPAQUE);
        setContentView(R.layout.activity_persona);
        store = new Store(this);
        brain = new BrainCall();
        draft = store.loadPersona();

        name = (EditText) findViewById(R.id.f_name);
        greeting = (EditText) findViewById(R.id.f_greeting);
        character = (EditText) findViewById(R.id.f_character);
        aboutUser = (EditText) findViewById(R.id.f_about);
        voiceLanguage = (EditText) findViewById(R.id.f_language);
        endpoint = (EditText) findViewById(R.id.f_endpoint);
        fallbackEndpoint = (EditText) findViewById(R.id.f_fallback);
        model = (EditText) findViewById(R.id.f_model);
        apiKey = (EditText) findViewById(R.id.f_key);
        maxTokens = (EditText) findViewById(R.id.f_tokens);
        historyTurns = (EditText) findViewById(R.id.f_history);
        speakReplies = (CheckBox) findViewById(R.id.f_speak);
        memoryEnabled = (CheckBox) findViewById(R.id.f_memory);
        thinking = (CheckBox) findViewById(R.id.f_thinking);
        ollamaNative = (CheckBox) findViewById(R.id.f_native);
        streaming = (CheckBox) findViewById(R.id.f_streaming);
        contextSize = (EditText) findViewById(R.id.f_context);
        pitch = (SeekBar) findViewById(R.id.f_pitch);
        speed = (SeekBar) findViewById(R.id.f_speed);
        temperature = (SeekBar) findViewById(R.id.f_temperature);
        pitchValue = (TextView) findViewById(R.id.v_pitch);
        speedValue = (TextView) findViewById(R.id.v_speed);
        temperatureValue = (TextView) findViewById(R.id.v_temperature);
        testResult = (TextView) findViewById(R.id.test_result);
        preview = (ImageView) findViewById(R.id.preview);

        fill();

        SeekBar.OnSeekBarChangeListener refresh = new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                showSliderValues();
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        };
        pitch.setOnSeekBarChangeListener(refresh);
        speed.setOnSeekBarChangeListener(refresh);
        temperature.setOnSeekBarChangeListener(refresh);

        findViewById(R.id.pick_avatar).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                pickAvatar();
            }
        });
        findViewById(R.id.clear_avatar).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                draft.avatarUri = "";
                preview.setImageResource(R.drawable.avatar_defaut);
            }
        });
        findViewById(R.id.test_brain).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                testBrain();
            }
        });
        findViewById(R.id.forget_chat).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                confirm("Effacer toute la conversation ?", new Runnable() {
                    @Override
                    public void run() {
                        store.clearConversation();
                        toast("Conversation effacee.");
                    }
                });
            }
        });
        findViewById(R.id.forget_facts).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                confirm("Oublier les " + store.factCount() + " fait(s) memorise(s) ?",
                        new Runnable() {
                            @Override
                            public void run() {
                                store.clearFacts();
                                toast("Faits oublies.");
                            }
                        });
            }
        });
        ((Button) findViewById(R.id.save)).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                store.savePersona(collect().normalized());
                toast("Personnage enregistre.");
                finish();
            }
        });
        findViewById(R.id.cancel).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        brain.shutdown();
        store.close();
    }

    private void fill() {
        Persona p = draft;
        name.setText(p.name);
        greeting.setText(p.greeting);
        character.setText(p.character);
        aboutUser.setText(p.aboutUser);
        voiceLanguage.setText(p.voiceLanguage);
        endpoint.setText(p.endpoint);
        fallbackEndpoint.setText(p.fallbackEndpoint);
        model.setText(p.model);
        apiKey.setText(p.apiKey);
        maxTokens.setText(String.valueOf(p.maxTokens));
        historyTurns.setText(String.valueOf(p.historyTurns));
        speakReplies.setChecked(p.speakReplies);
        memoryEnabled.setChecked(p.memoryEnabled);
        thinking.setChecked(p.thinking);
        ollamaNative.setChecked(p.ollamaNative);
        streaming.setChecked(p.streaming);
        contextSize.setText(String.valueOf(p.contextSize));
        pitch.setProgress(Math.round((p.voicePitch - 0.5f) * 100f));
        speed.setProgress(Math.round((p.voiceSpeed - 0.5f) * 100f));
        temperature.setProgress(Math.round(p.temperature * 100f));
        showSliderValues();
        showAvatar();
    }

    private void showAvatar() {
        if (draft.avatarUri == null || draft.avatarUri.isEmpty()) {
            preview.setImageResource(R.drawable.avatar_defaut);
            return;
        }
        try {
            preview.setImageURI(Uri.parse(draft.avatarUri));
            if (preview.getDrawable() == null) {
                preview.setImageResource(R.drawable.avatar_defaut);
            }
        } catch (Exception unreadable) {
            preview.setImageResource(R.drawable.avatar_defaut);
        }
    }

    private void showSliderValues() {
        pitchValue.setText(format(0.5f + pitch.getProgress() / 100f));
        speedValue.setText(format(0.5f + speed.getProgress() / 100f));
        temperatureValue.setText(format(temperature.getProgress() / 100f));
    }

    private static String format(float value) {
        return String.format(java.util.Locale.FRANCE, "%.2f", value);
    }

    private Persona collect() {
        Persona p = draft.copy();
        p.name = name.getText().toString();
        p.greeting = greeting.getText().toString();
        p.character = character.getText().toString();
        p.aboutUser = aboutUser.getText().toString();
        p.voiceLanguage = voiceLanguage.getText().toString();
        p.endpoint = endpoint.getText().toString();
        p.fallbackEndpoint = fallbackEndpoint.getText().toString();
        p.model = model.getText().toString();
        p.apiKey = apiKey.getText().toString();
        p.speakReplies = speakReplies.isChecked();
        p.memoryEnabled = memoryEnabled.isChecked();
        p.thinking = thinking.isChecked();
        p.ollamaNative = ollamaNative.isChecked();
        p.streaming = streaming.isChecked();
        p.contextSize = number(contextSize.getText().toString(), p.contextSize);
        p.voicePitch = 0.5f + pitch.getProgress() / 100f;
        p.voiceSpeed = 0.5f + speed.getProgress() / 100f;
        p.temperature = temperature.getProgress() / 100f;
        p.maxTokens = number(maxTokens.getText().toString(), p.maxTokens);
        p.historyTurns = number(historyTurns.getText().toString(), p.historyTurns);
        return p;
    }

    private static int number(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Exception bad) {
            return fallback;
        }
    }

    private void pickAvatar() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, PICK_AVATAR);
        } catch (Exception none) {
            toast("Aucune application de fichiers disponible.");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_AVATAR || result != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        try {
            // Sans cette autorisation persistante, l'image ne serait plus lisible
            // au prochain demarrage de l'application.
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception notPersistable) {
            toast("Image lisible seulement pour cette session.");
        }
        draft.avatarUri = uri.toString();
        showAvatar();
    }

    private void testBrain() {
        final Persona candidate = collect().normalized();
        testResult.setVisibility(View.VISIBLE);
        testResult.setText("Appel de " + candidate.model + "...");
        brain.ask(candidate, new ArrayList<String>(), new ArrayList<Turn>(),
                "Reponds seulement par : je suis la.", new BrainCall.Listener() {
                    @Override
                    public void onChunk(String partiel) {
                        testResult.setText("Reponse en cours : " + partiel);
                    }

                    @Override
                    public void onReply(String text, java.util.List<String> memos) {
                        testResult.setText("Cerveau joignable. Reponse : " + text);
                    }

                    @Override
                    public void onFailure(String message) {
                        testResult.setText(message);
                    }
                });
    }

    private void confirm(String question, final Runnable action) {
        new AlertDialog.Builder(this)
                .setMessage(question)
                .setNegativeButton("Non", null)
                .setPositiveButton("Oui", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        action.run();
                    }
                })
                .show();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
