package corp.bewolf.compagnon;

import java.util.ArrayList;
import java.util.List;

/**
 * Construction des echanges avec ComfyUI. Rien d'Android ici : seulement le texte des
 * requetes et la lecture des reponses, pour que tout soit verifiable hors telephone.
 *
 * <p>Le dessin se fait en trois temps : on depose un graphe sur {@code /prompt}, on
 * interroge {@code /history/{id}} jusqu'a ce que l'image soit la, puis on la recupere
 * sur {@code /view}.</p>
 */
public final class Painter {


    /** Ce qu'on ajoute devant la demande, pour tirer le rendu vers le haut. */
    public static final String QUALITE =
            "masterpiece, best quality, amazing quality, very aesthetic, detailed face";

    /** Ce qu'on refuse systematiquement : les defauts classiques du modele. */
    public static final String DEFAUTS =
            "bad quality, worst quality, worst detail, sketch, censored, jpeg artifacts, "
            + "bad hands, bad anatomy, extra digits, fewer digits, watermark, signature, text";

    private Painter() {
    }

    /** Tournures qui annoncent une demande de dessin plutot qu'une phrase a dire. */
    private static final String[] AMORCES = {
        "dessine", "dessin de", "dessin d'", "fais moi une image", "fais-moi une image",
        "fais moi un dessin", "fais-moi un dessin", "montre moi une image",
        "montre-moi une image", "genere une image", "genere moi une image",
        "une image de", "une photo de toi en", "image de"
    };

    /**
     * La demande a dessiner contenue dans un message, ou null si le message n'en est pas une.
     * Les accents et la casse sont ignores : on compare sur une forme simplifiee.
     */
    public static String demandeDeDessin(String message) {
        if (message == null) {
            return null;
        }
        String brut = message.trim();
        if (brut.isEmpty()) {
            return null;
        }
        String simple = sansAccents(brut).toLowerCase();
        for (int i = 0; i < AMORCES.length; i++) {
            String amorce = AMORCES[i];
            if (!simple.startsWith(amorce)) {
                continue;
            }
            String reste = brut.substring(amorce.length()).trim();
            while (reste.startsWith(":") || reste.startsWith("-") || reste.startsWith(",")) {
                reste = reste.substring(1).trim();
            }
            // « dessine-moi un chat » : on enleve aussi le pronom colle a l'amorce.
            String resteSimple = sansAccents(reste).toLowerCase();
            for (String pronom : new String[] {"moi", "nous", "lui"}) {
                if (resteSimple.startsWith(pronom + " ")) {
                    reste = reste.substring(pronom.length()).trim();
                    break;
                }
            }
            return reste.isEmpty() ? null : reste;
        }
        return null;
    }

    /** Forme comparable d'un texte : sans accents, pour que « génère » vaille « genere ». */
    static String sansAccents(String texte) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < texte.length(); i++) {
            char c = texte.charAt(i);
            switch (c) {
                case '\u00e0': case '\u00e2': case '\u00e4': out.append('a'); break;
                case '\u00e9': case '\u00e8': case '\u00ea': case '\u00eb': out.append('e'); break;
                case '\u00ee': case '\u00ef': out.append('i'); break;
                case '\u00f4': case '\u00f6': out.append('o'); break;
                case '\u00f9': case '\u00fb': case '\u00fc': out.append('u'); break;
                case '\u00e7': out.append('c'); break;
                default: out.append(c);
            }
        }
        return out.toString();
    }

    /** Tournures qui annoncent qu'on veut qu'elle aille se renseigner. */
    private static final String[] AMORCES_RECHERCHE = {
        "cherche", "recherche", "renseigne toi sur", "renseigne-toi sur",
        "va voir sur internet", "trouve moi", "trouve-moi", "documente toi sur",
        "documente-toi sur", "c est quoi", "qu est ce que"
    };

    /**
     * Ce qu'il faut aller chercher sur le web, ou null si le message n'est pas une
     * demande de renseignement. Les amorces interrogatives gardent leur question
     * entiere : « c'est quoi le GURPS » se cherche tel quel.
     */
    public static String demandeDeRecherche(String message) {
        if (message == null) {
            return null;
        }
        String brut = message.trim();
        if (brut.isEmpty()) {
            return null;
        }
        String simple = sansAccents(brut).replace("'", " ").toLowerCase();
        for (int i = 0; i < AMORCES_RECHERCHE.length; i++) {
            String amorce = AMORCES_RECHERCHE[i];
            if (!simple.startsWith(amorce)) {
                continue;
            }
            boolean question = amorce.startsWith("c est") || amorce.startsWith("qu est");
            if (question) {
                return brut;
            }
            String reste = brut.substring(Math.min(amorce.length(), brut.length())).trim();
            while (reste.startsWith(":") || reste.startsWith("-") || reste.startsWith(",")) {
                reste = reste.substring(1).trim();
            }
            String resteSimple = sansAccents(reste).toLowerCase();
            for (String mot : new String[] {"moi", "nous", "sur", "des", "un", "une", "le", "la", "les"}) {
                if (resteSimple.startsWith(mot + " ")) {
                    reste = reste.substring(mot.length()).trim();
                    resteSimple = sansAccents(reste).toLowerCase();
                }
            }
            return reste.isEmpty() ? null : reste;
        }
        return null;
    }

    /** Adresse du service de recherche, a cote du generateur d'images. */
    public static String urlRecherche(String serveur, String question) {
        return racine(serveur) + "/chercher?q=" + encode(question == null ? "" : question.trim());
    }

    /** Les sources rendues par le service, pour les citer au personnage. */
    public static List<String> sources(String json) {
        List<String> out = new ArrayList<String>();
        Object root = Json.parse(json);
        if (root == null) {
            return out;
        }
        for (int i = 0; i < 6; i++) {
            Object valeur = Json.path(root, "sources[" + i + "]");
            if (!(valeur instanceof String)) {
                break;
            }
            out.add((String) valeur);
        }
        return out;
    }

    /** Le texte ramene par le service, vide s'il n'a rien trouve. */
    public static String matiere(String json) {
        Object root = Json.parse(json);
        if (root == null) {
            return "";
        }
        Object valeur = Json.path(root, "matiere");
        return valeur instanceof String ? (String) valeur : "";
    }

    /** Racine du serveur, sans barre oblique finale. */
    public static String racine(String serveur) {
        String net = serveur == null ? "" : serveur.trim();
        while (net.endsWith("/")) {
            net = net.substring(0, net.length() - 1);
        }
        return net;
    }

    public static String urlPrompt(String serveur) {
        return racine(serveur) + "/prompt";
    }

    public static String urlHistoire(String serveur, String id) {
        return racine(serveur) + "/history/" + id;
    }

    public static String urlVue(String serveur, String fichier, String sousDossier, String type) {
        return racine(serveur) + "/view?filename=" + encode(fichier)
                + "&subfolder=" + encode(sousDossier)
                + "&type=" + encode(type);
    }

    /** Encodage minimal pour une valeur de parametre d'URL. */
    static String encode(String valeur) {
        if (valeur == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < valeur.length(); i++) {
            char c = valeur.charAt(i);
            boolean sur = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '_' || c == '~';
            if (sur) {
                out.append(c);
            } else if (c == ' ') {
                out.append("%20");
            } else {
                out.append(String.format("%%%02X", (int) c & 0xFF));
            }
        }
        return out.toString();
    }

    /**
     * Graphe de generation : chargement du modele, deux encodages de texte, une image
     * latente vide, l'echantillonneur, le decodage et l'enregistrement.
     */
    public static String graphe(String modele, String demande, long graine) {
        String positif = QUALITE + ", " + (demande == null ? "" : demande.trim());
        StringBuilder g = new StringBuilder();
        g.append("{\"prompt\":{");
        g.append("\"1\":{\"class_type\":\"CheckpointLoaderSimple\",\"inputs\":{\"ckpt_name\":")
         .append(Json.quote(modele)).append("}},");
        g.append("\"2\":{\"class_type\":\"CLIPTextEncode\",\"inputs\":{\"text\":")
         .append(Json.quote(positif)).append(",\"clip\":[\"1\",1]}},");
        g.append("\"3\":{\"class_type\":\"CLIPTextEncode\",\"inputs\":{\"text\":")
         .append(Json.quote(DEFAUTS)).append(",\"clip\":[\"1\",1]}},");
        g.append("\"4\":{\"class_type\":\"EmptyLatentImage\",\"inputs\":")
         .append("{\"width\":832,\"height\":1216,\"batch_size\":1}},");
        g.append("\"5\":{\"class_type\":\"KSampler\",\"inputs\":{\"seed\":").append(graine)
         .append(",\"steps\":26,\"cfg\":5,\"sampler_name\":\"euler_ancestral\"")
         .append(",\"scheduler\":\"normal\",\"denoise\":1,\"model\":[\"1\",0]")
         .append(",\"positive\":[\"2\",0],\"negative\":[\"3\",0],\"latent_image\":[\"4\",0]}},");
        g.append("\"6\":{\"class_type\":\"VAEDecode\",\"inputs\":{\"samples\":[\"5\",0],\"vae\":[\"1\",2]}},");
        g.append("\"7\":{\"class_type\":\"SaveImage\",\"inputs\":")
         .append("{\"filename_prefix\":\"compagnon\",\"images\":[\"6\",0]}}");
        g.append("}}");
        return g.toString();
    }

    /** Identifiant rendu par /prompt, ou null si la reponse n'en contient pas. */
    public static String identifiant(String json) {
        Object root = Json.parse(json);
        if (root == null) {
            return null;
        }
        Object valeur = Json.path(root, "prompt_id");
        return valeur instanceof String ? (String) valeur : null;
    }

    /** Ce que /history rend quand l'image est prete : de quoi construire l'URL de /view. */
    public static final class Resultat {
        public final String fichier;
        public final String sousDossier;
        public final String type;

        public Resultat(String fichier, String sousDossier, String type) {
            this.fichier = fichier;
            this.sousDossier = sousDossier == null ? "" : sousDossier;
            this.type = type == null || type.isEmpty() ? "output" : type;
        }
    }

    /**
     * Cherche la premiere image dans la reponse de /history. Rend null tant que le dessin
     * n'est pas fini : c'est la facon normale de savoir qu'il faut rappeler.
     */
    public static Resultat image(String json, String id) {
        Object root = Json.parse(json);
        if (root == null || id == null) {
            return null;
        }
        // L'identifiant est un UUID : il ne contient ni point ni crochet, on le suit en
        // deux temps pour ne rien supposer de sa forme.
        Object tache = Json.path(root, id);
        Object sorties = tache == null ? null : Json.path(tache, "outputs");
        if (sorties == null) {
            return null;
        }
        // Le noeud d'enregistrement est le 7 dans notre graphe, mais on reste tolerant.
        for (int noeud = 1; noeud <= 12; noeud++) {
            Object image = Json.path(sorties, noeud + ".images[0]");
            if (image == null) {
                continue;
            }
            Object fichier = Json.path(image, "filename");
            if (!(fichier instanceof String)) {
                continue;
            }
            Object sous = Json.path(image, "subfolder");
            Object type = Json.path(image, "type");
            return new Resultat((String) fichier,
                    sous instanceof String ? (String) sous : "",
                    type instanceof String ? (String) type : "output");
        }
        return null;
    }

    /** Message d'echec lisible rendu par ComfyUI, ou null. */
    public static String erreur(String json) {
        Object root = Json.parse(json);
        if (root == null) {
            return null;
        }
        Object valeur = Json.path(root, "error.message");
        if (!(valeur instanceof String)) {
            valeur = Json.path(root, "error");
        }
        return valeur instanceof String ? (String) valeur : null;
    }
}
