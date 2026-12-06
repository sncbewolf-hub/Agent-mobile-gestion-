package corp.bewolf.compagnon;

import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Appel du cerveau, hors du fil principal.
 * Protocole « chat completions » compatible OpenAI : fonctionne tel quel avec Ollama,
 * llama.cpp, vLLM, LM Studio en local, et avec DashScope ou OpenRouter pour Qwen en ligne.
 */
public final class BrainCall {

    public interface Listener {
        /** Reponse prete : texte affichable et faits a retenir. */
        void onReply(String text, List<String> memos);

        /** Echec : message lisible par l'utilisateur, sans trace technique. */
        void onFailure(String message);
    }

    private final ExecutorService workers = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    public void ask(final Persona rawPersona, final List<String> facts,
                    final List<Turn> history, final String userText, final Listener listener) {
        final Persona persona = rawPersona.normalized();
        final String body = Brain.request(persona, facts, history, userText);
        workers.execute(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection connection = null;
                try {
                    connection = (HttpURLConnection) new URL(persona.endpoint).openConnection();
                    connection.setRequestMethod("POST");
                    connection.setConnectTimeout(10000);
                    connection.setReadTimeout(120000);
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    if (!persona.apiKey.isEmpty()) {
                        connection.setRequestProperty("Authorization", "Bearer " + persona.apiKey);
                    }
                    OutputStream out = connection.getOutputStream();
                    try {
                        out.write(body.getBytes(Charset.forName("UTF-8")));
                    } finally {
                        out.close();
                    }
                    int code = connection.getResponseCode();
                    String payload = read(code >= 400 ? connection.getErrorStream()
                            : connection.getInputStream());
                    if (code >= 400) {
                        String detail = Brain.errorMessage(payload);
                        fail(listener, detail == null
                                ? "Le cerveau a repondu " + code + "."
                                : "Le cerveau a repondu " + code + " : " + detail);
                        return;
                    }
                    String reply = Brain.reply(payload);
                    if (reply == null) {
                        fail(listener, "Reponse du cerveau illisible. Verifie l'adresse et le modele.");
                        return;
                    }
                    final String spoken = Brain.spoken(reply);
                    final List<String> memos = persona.memoryEnabled
                            ? Brain.memos(reply) : new ArrayList<String>();
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            listener.onReply(spoken.isEmpty() ? "..." : spoken, memos);
                        }
                    });
                } catch (java.net.SocketTimeoutException timeout) {
                    fail(listener, "Le cerveau n'a pas repondu a temps.");
                } catch (java.net.UnknownHostException unknown) {
                    fail(listener, "Serveur introuvable. Verifie l'adresse et le reseau.");
                } catch (java.net.ConnectException refused) {
                    fail(listener, "Connexion refusee. Le serveur du modele est-il demarre ?");
                } catch (Exception other) {
                    String detail = other.getMessage();
                    fail(listener, "Echec de l'appel" + (detail == null ? "." : " : " + detail));
                } finally {
                    if (connection != null) {
                        connection.disconnect();
                    }
                }
            }
        });
    }

    public void shutdown() {
        workers.shutdownNow();
    }

    private void fail(final Listener listener, final String message) {
        main.post(new Runnable() {
            @Override
            public void run() {
                listener.onFailure(message);
            }
        });
    }

    private static String read(InputStream stream) throws java.io.IOException {
        if (stream == null) {
            return "";
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int read;
        try {
            while ((read = stream.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
        } finally {
            stream.close();
        }
        return new String(buffer.toByteArray(), Charset.forName("UTF-8"));
    }
}
