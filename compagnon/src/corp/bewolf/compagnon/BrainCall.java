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
        /** Texte recu jusqu'ici, pendant que la reponse s'ecrit. Jamais appele hors flux. */
        void onChunk(String textePartiel);

        /** Reponse prete : texte affichable et faits a retenir. */
        void onReply(String text, List<String> memos);

        /** Echec : message lisible par l'utilisateur, sans trace technique. */
        void onFailure(String message);
    }

    private final ExecutorService workers = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    public void ask(final Persona rawPersona, final List<String> facts,
                    final List<Turn> history, final String userText, final Listener listener) {
        ask(rawPersona, facts, history, userText, null, listener);
    }

    /** Meme appel, avec une photo jointe au message (base64, sans en-tete). */
    public void ask(final Persona rawPersona, final List<String> facts,
                    final List<Turn> history, final String userText, final String imageBase64,
                    final Listener listener) {
        ask(rawPersona, facts, history, userText, imageBase64, null, null, listener);
    }

    /** Meme appel, avec ce que le personnage retrouve de ses conversations passees. */
    public void ask(final Persona rawPersona, final List<String> facts,
                    final List<Turn> history, final String userText, final String imageBase64,
                    final List<String> souvenirs, final String rappels,
                    final Listener listener) {
        final Persona persona = rawPersona.normalized();
        final String body = Brain.request(persona, facts, history, userText, imageBase64,
                souvenirs, rappels);
        final List<String> adresses = Brain.endpoints(persona);
        enCours = listener;
        workers.execute(new Runnable() {
            @Override
            public void run() {
                String dernierEchec = null;
                for (int i = 0; i < adresses.size(); i++) {
                    String adresse = adresses.get(i);
                    Tentative tentative = appeler(adresse, persona, body, imageBase64 != null);
                    if (tentative.reussie) {
                        final String spoken = Brain.spoken(tentative.reponse);
                        if (spoken.isEmpty()) {
                            // Mieux vaut le dire que laisser une bulle muette a l'ecran.
                            fail(listener, "Le cerveau n'a rien dit d'affichable. Reformule.");
                            return;
                        }
                        final List<String> memos = persona.memoryEnabled
                                ? Brain.memos(tentative.reponse) : new ArrayList<String>();
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                listener.onReply(spoken, memos);
                            }
                        });
                        return;
                    }
                    dernierEchec = tentative.erreur;
                    // Une adresse injoignable fait basculer sur la suivante ; une erreur
                    // rendue par le serveur lui-meme est definitive, on n'insiste pas.
                    if (!tentative.reseau) {
                        break;
                    }
                }
                fail(listener, dernierEchec == null ? "Echec de l'appel." : dernierEchec);
            }
        });
    }

    /** Ce que rend une traduction de demande en mots-cles. */
    public interface TagsListener {
        /** Mots-cles obtenus, jamais vides. */
        void onTags(String tags);

        /** Traduction impossible : l'appelant se rabat sur la demande d'origine. */
        void onGiveUp();
    }

    /**
     * Traduit une demande en francais en mots-cles anglais, en passant par le cerveau.
     * L'echec n'est pas une erreur a montrer : on redonne simplement la main a l'appelant.
     */
    public void toTags(final Persona rawPersona, final String demande,
                       final TagsListener listener) {
        final Persona persona = rawPersona.normalized();
        final String body = Brain.requestTags(persona, demande);
        final List<String> adresses = Brain.endpoints(persona);
        workers.execute(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < adresses.size(); i++) {
                    Tentative essai = appeler(adresses.get(i), persona, body, false);
                    if (!essai.reussie) {
                        if (!essai.reseau) {
                            break;
                        }
                        continue;
                    }
                    final String tags = Brain.tagsPropres(essai.reponse);
                    if (tags.isEmpty()) {
                        break;
                    }
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            listener.onTags(tags);
                        }
                    });
                    return;
                }
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        listener.onGiveUp();
                    }
                });
            }
        });
    }

    /** Resume d'une tranche de conversation, ou abandon silencieux. */
    public interface ResumeListener {
        void onResume(String souvenir);

        void onGiveUp();
    }

    /**
     * Fait condenser une tranche de conversation en quelques phrases a garder.
     * Travail de fond : un echec ne se montre pas, il se retentera plus tard.
     */
    public void toSouvenir(final Persona rawPersona, final String conversation,
                           final ResumeListener listener) {
        final Persona persona = rawPersona.normalized();
        final StringBuilder corps = new StringBuilder();
        corps.append("{\"model\":").append(Json.quote(persona.model));
        corps.append(",\"stream\":false,\"think\":false,\"keep_alive\":\"30m\"");
        corps.append(",\"options\":{\"temperature\":0.3,\"num_predict\":200,\"num_ctx\":")
             .append(persona.contextSize).append("}");
        corps.append(",\"messages\":[{\"role\":\"system\",\"content\":")
             .append(Json.quote(Memoire.CONSIGNE_RESUME)).append("},");
        corps.append("{\"role\":\"user\",\"content\":")
             .append(Json.quote(conversation)).append("}]}");
        final List<String> adresses = Brain.endpoints(persona);
        workers.execute(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < adresses.size(); i++) {
                    Tentative essai = appeler(adresses.get(i), persona, corps.toString(), false);
                    if (!essai.reussie) {
                        if (!essai.reseau) {
                            break;
                        }
                        continue;
                    }
                    final String souvenir = Memoire.resumePropre(essai.reponse);
                    if (souvenir.isEmpty()) {
                        break;
                    }
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            listener.onResume(souvenir);
                        }
                    });
                    return;
                }
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        listener.onGiveUp();
                    }
                });
            }
        });
    }

    /** Resultat d'une tentative sur une adresse. */
    private static final class Tentative {
        boolean reussie;
        boolean reseau;
        String reponse;
        String erreur;
    }

    /**
     * Lit une reponse diffusee au fil de l'eau : une ligne JSON par morceau de texte.
     * Chaque morceau est remonte a l'ecran des son arrivee, le texte complet est rendu
     * a la fin pour la memoire et la relecture.
     */
    private Tentative lireFlux(HttpURLConnection connection) throws java.io.IOException {
        Tentative t = new Tentative();
        StringBuilder complet = new StringBuilder();
        java.io.BufferedReader lecteur = new java.io.BufferedReader(
                new java.io.InputStreamReader(connection.getInputStream(),
                        Charset.forName("UTF-8")));
        try {
            String ligne;
            while ((ligne = lecteur.readLine()) != null) {
                String morceau = Brain.streamChunk(ligne);
                if (morceau != null && !morceau.isEmpty()) {
                    complet.append(morceau);
                    publier(complet.toString());
                }
                if (Brain.streamFini(ligne)) {
                    break;
                }
            }
        } finally {
            lecteur.close();
        }
        if (complet.length() == 0) {
            t.erreur = "Le cerveau n'a rien dit. Verifie le modele.";
            return t;
        }
        t.reussie = true;
        t.reponse = complet.toString();
        return t;
    }

    private void publier(final String texte) {
        final Listener destinataire = enCours;
        if (destinataire == null) {
            return;
        }
        main.post(new Runnable() {
            @Override
            public void run() {
                destinataire.onChunk(Brain.spoken(texte));
            }
        });
    }

    private volatile Listener enCours;

    /**
     * Une photo coute cher : le modele doit d'abord la regarder, puis ecrire plus lentement.
     * Mesure sur le lab : pres de deux minutes pour une capture d'ecran. Le delai d'attente
     * est donc allonge quand une image accompagne le message.
     */
    private static final int ATTENTE_TEXTE = 120000;
    private static final int ATTENTE_PHOTO = 420000;

    private Tentative appeler(String adresse, Persona persona, String body, boolean avecPhoto) {
        Tentative t = new Tentative();
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(adresse).openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(6000);
            connection.setReadTimeout(avecPhoto ? ATTENTE_PHOTO : ATTENTE_TEXTE);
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
            if (code < 400 && persona.streaming) {
                return lireFlux(connection);
            }
            String payload = read(code >= 400 ? connection.getErrorStream()
                    : connection.getInputStream());
            if (code >= 400) {
                String detail = Brain.errorMessage(payload);
                t.erreur = detail == null
                        ? "Le cerveau a repondu " + code + "."
                        : "Le cerveau a repondu " + code + " : " + detail;
                return t;
            }
            String reply = Brain.reply(payload);
            if (reply == null) {
                t.erreur = "Reponse du cerveau illisible. Verifie l'adresse et le modele.";
                return t;
            }
            t.reussie = true;
            t.reponse = reply;
            return t;
        } catch (java.net.SocketTimeoutException timeout) {
            t.reseau = true;
            t.erreur = "Aucune reponse a temps. Verifie le reseau ou le modele charge.";
            return t;
        } catch (java.net.UnknownHostException unknown) {
            t.reseau = true;
            t.erreur = "Serveur introuvable. Wi-Fi ou Tailscale actif ?";
            return t;
        } catch (java.net.ConnectException refused) {
            t.reseau = true;
            t.erreur = "Connexion refusee. Le serveur du modele est-il demarre ?";
            return t;
        } catch (java.net.NoRouteToHostException route) {
            t.reseau = true;
            t.erreur = "Serveur hors de portee sur ce reseau.";
            return t;
        } catch (Exception other) {
            t.reseau = true;
            String detail = other.getMessage();
            t.erreur = "Echec de l'appel" + (detail == null ? "." : " : " + detail);
            return t;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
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
