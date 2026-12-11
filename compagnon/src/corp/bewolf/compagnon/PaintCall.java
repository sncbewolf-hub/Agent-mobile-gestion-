package corp.bewolf.compagnon;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Demande un dessin a ComfyUI, hors du fil principal.
 *
 * <p>Le serveur rend la main des que la tache est acceptee : l'image arrive plus tard.
 * On interroge donc l'historique a intervalle regulier, en disant ou on en est, puis on
 * telecharge l'image une fois qu'elle existe.</p>
 */
public final class PaintCall {

    public interface Listener {
        /** Ou en est le dessin, en secondes ecoulees. */
        void onProgress(int secondes);

        /** Image prete. */
        void onImage(Bitmap image);

        /** Echec, message lisible. */
        void onFailure(String message);
    }

    /** Au-dela, on considere que le dessin ne viendra pas. Une image prend des minutes. */
    private static final int ATTENTE_MAX_SECONDES = 900;
    private static final int PAS_MILLIS = 3000;

    private final ExecutorService workers = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    public void draw(final Persona rawPersona, final String demande, final Listener listener) {
        final Persona persona = rawPersona.normalized();
        workers.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    dessiner(persona, demande, listener);
                } catch (Exception echec) {
                    String detail = echec.getMessage();
                    echouer(listener, "Le dessin a echoue"
                            + (detail == null ? "." : " : " + detail));
                }
            }
        });
    }

    private void dessiner(Persona persona, String demande, Listener listener) throws Exception {
        String serveur = persona.imageServer;
        if (serveur == null || serveur.trim().isEmpty()) {
            echouer(listener, "Aucun generateur d'images configure.");
            return;
        }
        if (persona.imageModel == null || persona.imageModel.trim().isEmpty()) {
            echouer(listener, "Aucun modele de dessin choisi dans l'ecran Personnage.");
            return;
        }
        long graine = Math.abs(System.nanoTime() % 1000000000L);
        String corps = Painter.graphe(persona.imageModel.trim(), demande, graine);
        String reponse = poster(Painter.urlPrompt(serveur), corps);
        String id = Painter.identifiant(reponse);
        if (id == null) {
            String erreur = Painter.erreur(reponse);
            echouer(listener, erreur == null
                    ? "Le generateur a refuse la demande."
                    : "Le generateur a refuse : " + erreur);
            return;
        }
        long debut = System.currentTimeMillis();
        while (true) {
            int ecoulees = (int) ((System.currentTimeMillis() - debut) / 1000L);
            if (ecoulees > ATTENTE_MAX_SECONDES) {
                echouer(listener, "Le dessin n'est pas arrive a temps.");
                return;
            }
            avancer(listener, ecoulees);
            Thread.sleep(PAS_MILLIS);
            String histoire = lire(Painter.urlHistoire(serveur, id));
            Painter.Resultat pret = Painter.image(histoire, id);
            if (pret == null) {
                continue;
            }
            byte[] octets = telecharger(
                    Painter.urlVue(serveur, pret.fichier, pret.sousDossier, pret.type));
            final Bitmap image = BitmapFactory.decodeByteArray(octets, 0, octets.length);
            if (image == null) {
                echouer(listener, "Image recue mais illisible.");
                return;
            }
            main.post(new Runnable() {
                @Override
                public void run() {
                    listener.onImage(image);
                }
            });
            return;
        }
    }

    private void avancer(final Listener listener, final int secondes) {
        main.post(new Runnable() {
            @Override
            public void run() {
                listener.onProgress(secondes);
            }
        });
    }

    private void echouer(final Listener listener, final String message) {
        main.post(new Runnable() {
            @Override
            public void run() {
                listener.onFailure(message);
            }
        });
    }

    private String poster(String adresse, String corps) throws Exception {
        HttpURLConnection connexion = (HttpURLConnection) new URL(adresse).openConnection();
        try {
            connexion.setRequestMethod("POST");
            connexion.setConnectTimeout(6000);
            connexion.setReadTimeout(30000);
            connexion.setDoOutput(true);
            connexion.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            OutputStream out = connexion.getOutputStream();
            try {
                out.write(corps.getBytes(Charset.forName("UTF-8")));
            } finally {
                out.close();
            }
            int code = connexion.getResponseCode();
            InputStream flux = code >= 400 ? connexion.getErrorStream() : connexion.getInputStream();
            return texte(flux);
        } finally {
            connexion.disconnect();
        }
    }

    private String lire(String adresse) throws Exception {
        HttpURLConnection connexion = (HttpURLConnection) new URL(adresse).openConnection();
        try {
            connexion.setConnectTimeout(6000);
            connexion.setReadTimeout(30000);
            int code = connexion.getResponseCode();
            InputStream flux = code >= 400 ? connexion.getErrorStream() : connexion.getInputStream();
            return texte(flux);
        } finally {
            connexion.disconnect();
        }
    }

    private byte[] telecharger(String adresse) throws Exception {
        HttpURLConnection connexion = (HttpURLConnection) new URL(adresse).openConnection();
        try {
            connexion.setConnectTimeout(6000);
            connexion.setReadTimeout(120000);
            InputStream flux = connexion.getInputStream();
            ByteArrayOutputStream tampon = new ByteArrayOutputStream();
            try {
                byte[] morceau = new byte[8192];
                int lu;
                while ((lu = flux.read(morceau)) > 0) {
                    tampon.write(morceau, 0, lu);
                }
            } finally {
                flux.close();
            }
            return tampon.toByteArray();
        } finally {
            connexion.disconnect();
        }
    }

    private String texte(InputStream flux) throws Exception {
        if (flux == null) {
            return "";
        }
        ByteArrayOutputStream tampon = new ByteArrayOutputStream();
        try {
            byte[] morceau = new byte[4096];
            int lu;
            while ((lu = flux.read(morceau)) > 0) {
                tampon.write(morceau, 0, lu);
            }
        } finally {
            flux.close();
        }
        return new String(tampon.toByteArray(), Charset.forName("UTF-8"));
    }
}
