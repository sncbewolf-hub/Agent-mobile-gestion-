import corp.bewolf.compagnon.BrainCall;
import corp.bewolf.compagnon.Persona;
import corp.bewolf.compagnon.Turn;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Verifie le comportement reseau reel de BrainCall contre de vrais serveurs HTTP :
 * bascule sur l'adresse de secours quand la premiere est injoignable, et absence de
 * bascule quand le cerveau lui-meme refuse la requete.
 */
public final class BasculeTest {

    private static int checks;
    private static int failures;

    public static void main(String[] args) throws Exception {
        basculeQuandInjoignable();
        pasDeBasculeSurErreurServeur();
        requeteRecueConforme();
        fluxAffichageProgressif();
        System.out.println(checks + " verifications reseau, " + failures + " echec(s)");
        if (failures > 0) {
            System.exit(1);
        }
    }

    /** Adresse principale morte, secours vivant : la reponse doit arriver. */
    private static void basculeQuandInjoignable() throws Exception {
        AtomicInteger appels = new AtomicInteger();
        HttpServer secours = serveur(200, "{\"message\":{\"content\":\"Bonsoir toi.\"}}", appels, null);
        try {
            Persona p = new Persona();
            p.streaming = false;
            p.endpoint = "http://127.0.0.1:1/api/chat";
            p.fallbackEndpoint = url(secours);
            Resultat r = appeler(p);
            check("bascule : reponse recue", "Bonsoir toi.", r.texte);
            check("bascule : pas d erreur", null, r.erreur);
            check("bascule : secours appele une fois", 1, appels.get());
        } finally {
            secours.stop(0);
        }
    }

    /** Le cerveau repond 404 : inutile de rejouer la requete ailleurs. */
    private static void pasDeBasculeSurErreurServeur() throws Exception {
        AtomicInteger premier = new AtomicInteger();
        AtomicInteger second = new AtomicInteger();
        HttpServer refus = serveur(404, "{\"error\":\"model 'absent' not found\"}", premier, null);
        HttpServer jamais = serveur(200, "{\"message\":{\"content\":\"je ne dois pas parler\"}}", second, null);
        try {
            Persona p = new Persona();
            p.streaming = false;
            p.endpoint = url(refus);
            p.fallbackEndpoint = url(jamais);
            Resultat r = appeler(p);
            check("refus : pas de reponse", null, r.texte);
            check("refus : message du serveur", true,
                    r.erreur != null && r.erreur.contains("model 'absent' not found"));
            check("refus : adresse principale appelee", 1, premier.get());
            check("refus : secours non appele", 0, second.get());
        } finally {
            refus.stop(0);
            jamais.stop(0);
        }
    }

    /** Le corps recu par le serveur est bien celui attendu par Ollama. */
    private static void requeteRecueConforme() throws Exception {
        AtomicReference<String> recu = new AtomicReference<String>();
        AtomicInteger appels = new AtomicInteger();
        HttpServer serveur = serveur(200, "{\"message\":{\"content\":\"ok\"}}", appels, recu);
        try {
            Persona p = new Persona();
            p.streaming = false;
            p.endpoint = url(serveur);
            p.fallbackEndpoint = "";
            Resultat r = appeler(p);
            check("corps : reponse lue", "ok", r.texte);
            String corps = recu.get();
            check("corps : modele", true,
                    corps.contains("\"model\":\"" + Persona.DEFAULT_MODEL + "\""));
            check("corps : reflexion coupee", true, corps.contains("\"think\":false"));
            check("corps : flux desactivable", true, corps.contains("\"stream\":false"));
            check("corps : contexte", true, corps.contains("\"num_ctx\":4096"));
            check("corps : message utilisateur", true, corps.contains("\"content\":\"Bonjour\""));
            check("corps : accents preserves", true, corps.contains("compagne"));
        } finally {
            serveur.stop(0);
        }
    }

    /** Une reponse diffusee doit remonter morceau par morceau, puis complete. */
    private static void fluxAffichageProgressif() throws Exception {
        final String[] lignes = {
            "{\"message\":{\"content\":\"Coucou\"},\"done\":false}",
            "{\"message\":{\"content\":\" toi\"},\"done\":false}",
            "{\"message\":{\"content\":\" !\"},\"done\":false}",
            "{\"message\":{\"content\":\"\"},\"done\":true}",
        };
        HttpServer serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serveur.createContext("/api/chat", new HttpHandler() {
            @Override
            public void handle(HttpExchange echange) throws java.io.IOException {
                lire(echange);
                echange.sendResponseHeaders(200, 0);
                OutputStream out = echange.getResponseBody();
                for (int i = 0; i < lignes.length; i++) {
                    out.write((lignes[i] + "\n").getBytes(Charset.forName("UTF-8")));
                    out.flush();
                }
                out.close();
            }
        });
        serveur.start();
        try {
            Persona p = new Persona();
            p.endpoint = url(serveur);
            p.fallbackEndpoint = "";
            p.streaming = true;
            final List<String> morceaux = new ArrayList<String>();
            final CountDownLatch fini = new CountDownLatch(1);
            final AtomicReference<String> finale = new AtomicReference<String>();
            BrainCall call = new BrainCall();
            call.ask(p, new ArrayList<String>(), new ArrayList<Turn>(), "Bonjour",
                    new BrainCall.Listener() {
                        @Override
                        public void onChunk(String partiel) {
                            morceaux.add(partiel);
                        }

                        @Override
                        public void onReply(String text, List<String> memos) {
                            finale.set(text);
                            fini.countDown();
                        }

                        @Override
                        public void onFailure(String message) {
                            finale.set("ECHEC " + message);
                            fini.countDown();
                        }
                    });
            if (!fini.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("flux sans fin");
            }
            call.shutdown();
            check("flux : trois etapes affichees", 3, morceaux.size());
            check("flux : premier mot seul", "Coucou", morceaux.get(0));
            check("flux : texte qui s allonge", "Coucou toi", morceaux.get(1));
            check("flux : texte final", "Coucou toi !", finale.get());
        } finally {
            serveur.stop(0);
        }
    }

    // --- echafaudage ---------------------------------------------------

    private static final class Resultat {
        String texte;
        String erreur;
    }

    private static Resultat appeler(Persona p) throws Exception {
        final Resultat resultat = new Resultat();
        final CountDownLatch fini = new CountDownLatch(1);
        BrainCall call = new BrainCall();
        call.ask(p, new ArrayList<String>(), new ArrayList<Turn>(), "Bonjour",
                new BrainCall.Listener() {
                    @Override
                    public void onChunk(String partiel) {
                    }

                    @Override
                    public void onReply(String text, List<String> memos) {
                        resultat.texte = text;
                        fini.countDown();
                    }

                    @Override
                    public void onFailure(String message) {
                        resultat.erreur = message;
                        fini.countDown();
                    }
                });
        if (!fini.await(30, TimeUnit.SECONDS)) {
            throw new IllegalStateException("aucune reponse en 30 s");
        }
        call.shutdown();
        return resultat;
    }

    private static HttpServer serveur(final int code, final String corps,
                                      final AtomicInteger compteur,
                                      final AtomicReference<String> recu) throws Exception {
        HttpServer serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serveur.createContext("/api/chat", new HttpHandler() {
            @Override
            public void handle(HttpExchange echange) throws java.io.IOException {
                compteur.incrementAndGet();
                byte[] entree = lire(echange);
                if (recu != null) {
                    recu.set(new String(entree, Charset.forName("UTF-8")));
                }
                byte[] sortie = corps.getBytes(Charset.forName("UTF-8"));
                echange.sendResponseHeaders(code, sortie.length);
                OutputStream out = echange.getResponseBody();
                out.write(sortie);
                out.close();
            }
        });
        serveur.start();
        return serveur;
    }

    private static byte[] lire(HttpExchange echange) throws java.io.IOException {
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int lu;
        while ((lu = echange.getRequestBody().read(chunk)) > 0) {
            buffer.write(chunk, 0, lu);
        }
        return buffer.toByteArray();
    }

    private static String url(HttpServer serveur) {
        return "http://127.0.0.1:" + serveur.getAddress().getPort() + "/api/chat";
    }

    private static void check(String label, Object expected, Object actual) {
        checks++;
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        if (!ok) {
            failures++;
            System.out.println("ECHEC  " + label + " : attendu <" + expected + ">, obtenu <" + actual + ">");
        }
    }
}
