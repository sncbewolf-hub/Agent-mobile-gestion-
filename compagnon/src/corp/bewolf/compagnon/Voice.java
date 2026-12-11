package corp.bewolf.compagnon;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Voix du personnage (synthese) et ecoute de l'utilisateur (dictee).
 * Les deux reposent sur les moteurs du telephone : rien n'est envoye a un service tiers
 * par cette classe, et le micro n'est ouvert que sur appui explicite.
 */
public final class Voice {

    public interface Heard {
        void onText(String text);

        void onFailure(String message);
    }

    private final Context context;
    private TextToSpeech tts;
    private boolean ttsReady;
    private String pendingText;
    private Persona persona = new Persona();
    private SpeechRecognizer recognizer;
    private boolean listening;

    public Voice(Context context) {
        this.context = context.getApplicationContext();
        this.tts = new TextToSpeech(this.context, new TextToSpeech.OnInitListener() {
            @Override
            public void onInit(int status) {
                ttsReady = status == TextToSpeech.SUCCESS;
                if (!ttsReady) {
                    return;
                }
                apply(persona);
                if (pendingText != null) {
                    String text = pendingText;
                    pendingText = null;
                    speak(text);
                }
            }
        });
    }

    /** Applique la langue, la hauteur et la vitesse du personnage. */
    public void apply(Persona newPersona) {
        persona = newPersona.normalized();
        if (!ttsReady || tts == null) {
            return;
        }
        try {
            tts.setLanguage(Locale.forLanguageTag(persona.voiceLanguage));
        } catch (Exception ignored) {
            tts.setLanguage(Locale.FRANCE);
        }
        tts.setPitch(persona.voicePitch);
        tts.setSpeechRate(persona.voiceSpeed);
    }

    /** Ajoute une phrase a la suite de ce qui est deja en train d'etre dit. */
    public void speakMore(String text) {
        if (text == null || text.trim().isEmpty() || !ttsReady || tts == null) {
            return;
        }
        tts.speak(text, TextToSpeech.QUEUE_ADD, null, "compagnon");
    }

    public void speak(String text) {
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        if (!ttsReady || tts == null) {
            pendingText = text;
            return;
        }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "compagnon");
    }

    public void stopSpeaking() {
        if (ttsReady && tts != null) {
            tts.stop();
        }
    }

    public boolean listening() {
        return listening;
    }

    /** Ouvre le micro une fois et rend le texte reconnu. */
    public void listen(final Heard heard) {
        if (listening) {
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            heard.onFailure("Aucun moteur de dictee sur ce telephone.");
            return;
        }
        stopSpeaking();
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context);
        }
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onResults(Bundle results) {
                listening = false;
                ArrayList<String> texts =
                        results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (texts == null || texts.isEmpty() || texts.get(0).trim().isEmpty()) {
                    heard.onFailure("Je n'ai rien entendu.");
                } else {
                    heard.onText(texts.get(0).trim());
                }
            }

            @Override
            public void onError(int error) {
                listening = false;
                heard.onFailure(describe(error));
            }

            @Override
            public void onReadyForSpeech(Bundle params) {
            }

            @Override
            public void onBeginningOfSpeech() {
            }

            @Override
            public void onRmsChanged(float rms) {
            }

            @Override
            public void onBufferReceived(byte[] buffer) {
            }

            @Override
            public void onEndOfSpeech() {
            }

            @Override
            public void onPartialResults(Bundle partial) {
            }

            @Override
            public void onEvent(int type, Bundle params) {
            }
        });
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, persona.voiceLanguage);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
        listening = true;
        try {
            recognizer.startListening(intent);
        } catch (Exception failure) {
            listening = false;
            heard.onFailure("Micro indisponible.");
        }
    }

    public void cancelListening() {
        if (recognizer != null && listening) {
            recognizer.cancel();
            listening = false;
        }
    }

    public void release() {
        cancelListening();
        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
            ttsReady = false;
        }
    }

    private static String describe(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_AUDIO:
                return "Probleme de micro.";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "Autorisation micro refusee.";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                return "Dictee indisponible sans reseau.";
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "Je n'ai rien entendu.";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "Le micro est deja pris.";
            default:
                return "Dictee impossible pour le moment.";
        }
    }
}
