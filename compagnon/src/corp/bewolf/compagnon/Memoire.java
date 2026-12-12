package corp.bewolf.compagnon;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Ce qui permet au personnage de se souvenir au-dela de la fenetre de conversation.
 *
 * <p>Rien d'Android ici : seulement le choix des mots qui comptent, la mesure de ce qui
 * se rapporte a ce qu'on vient de dire, et la mise en forme des rappels. Le stockage est
 * l'affaire de {@link Store}, l'envoi celle de {@link Brain}.</p>
 */
public final class Memoire {

    /** Mots trop courants pour dire quoi que ce soit d'une conversation. */
    private static final Set<String> VIDES = new HashSet<String>(Arrays.asList(
        "alors", "apres", "aussi", "autre", "avait", "avec", "avoir", "bien", "cela",
        "cette", "comme", "dans", "depuis", "deux", "dire", "donc", "elle", "encore",
        "entre", "etait", "etre", "fait", "faire", "hier", "ici", "jour", "juste",
        "leur", "mais", "meme", "moins", "nous", "parce", "pareil", "peut", "plus",
        "pour", "pourquoi", "quand", "quoi", "sans", "sera", "soir", "sont", "sous",
        "sur", "tous", "tout", "trop", "très", "tres", "une", "vais", "veux", "voir",
        "vous", "oui", "non", "merci", "salut", "bonjour", "bonsoir", "comment", "the",
        "and", "you", "that", "this", "with", "have",
        "car", "ces", "ceux", "des", "ete", "eux", "ils", "les", "lui", "mes", "moi",
        "ont", "ose", "par", "pas", "peu", "que", "qui", "ses", "son", "ton", "tes",
        "toi", "une", "van", "voici", "voila", "etc", "the", "for", "are", "was"
    ));

    /**
     * En dessous, un mot est trop court pour etre discriminant. Trois lettres suffisent :
     * les sigles d'un metier (RTE, SQL, VPN) sont justement les mots qui disent le plus,
     * et les petits mots sans portee sont ecartes par la liste ci-dessus.
     */
    private static final int LONGUEUR_MINIMALE = 3;

    private Memoire() {
    }

    /**
     * Les mots d'un message qui meritent qu'on cherche dessus : assez longs, pas vides
     * de sens, sans doublon, dans l'ordre d'apparition.
     */
    public static List<String> motsCles(String message) {
        List<String> mots = new ArrayList<String>();
        if (message == null) {
            return mots;
        }
        String simple = Painter.sansAccents(message).toLowerCase();
        StringBuilder courant = new StringBuilder();
        for (int i = 0; i <= simple.length(); i++) {
            char c = i < simple.length() ? simple.charAt(i) : ' ';
            if (Character.isLetterOrDigit(c)) {
                courant.append(c);
                continue;
            }
            String mot = courant.toString();
            courant.setLength(0);
            if (mot.length() < LONGUEUR_MINIMALE || VIDES.contains(mot) || mots.contains(mot)) {
                continue;
            }
            mots.add(mot);
        }
        return mots;
    }

    /**
     * Combien un texte se rapporte a ces mots : un point par mot retrouve. Zero quand
     * rien ne correspond, ce qui permet d'ecarter sans autre calcul.
     */
    public static int pertinence(String texte, List<String> motsCles) {
        if (texte == null || motsCles == null || motsCles.isEmpty()) {
            return 0;
        }
        String simple = Painter.sansAccents(texte).toLowerCase();
        int score = 0;
        for (int i = 0; i < motsCles.size(); i++) {
            if (simple.contains(motsCles.get(i))) {
                score++;
            }
        }
        return score;
    }

    /**
     * Met en forme les echanges retrouves pour les glisser sous les yeux du personnage.
     * Vide quand il n'y a rien a rappeler : on n'encombre pas la consigne pour rien.
     */
    public static String rappels(List<Turn> retrouves) {
        if (retrouves == null || retrouves.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < retrouves.size(); i++) {
            Turn tour = retrouves.get(i);
            if (tour == null || tour.text == null || tour.text.trim().isEmpty()) {
                continue;
            }
            String texte = tour.text.trim();
            if (texte.length() > 240) {
                texte = texte.substring(0, 240).trim() + "...";
            }
            out.append("- ").append(tour.fromUser() ? "il avait dit" : "tu avais dit")
               .append(" : ").append(texte).append("\n");
        }
        return out.toString();
    }

    /** Consigne donnee au cerveau pour condenser une tranche de conversation. */
    public static final String CONSIGNE_RESUME =
            "Resume cet echange en trois phrases au maximum, a la troisieme personne.\n"
            + "Garde ce qui compte pour la suite : ce qu'il vit, ce qu'il aime, ce qui a ete decide.\n"
            + "Pas de salutations, pas de details sans lendemain, pas de liste.";

    /** Nettoie le resume rendu par le cerveau : une seule ligne, sans fioriture. */
    public static String resumePropre(String reponse) {
        String texte = Brain.spoken(reponse);
        if (texte.isEmpty()) {
            return "";
        }
        texte = texte.replace("\n", " ").trim();
        while (texte.startsWith("-") || texte.startsWith("*")) {
            texte = texte.substring(1).trim();
        }
        if (texte.length() > 600) {
            texte = texte.substring(0, 600).trim();
        }
        return texte;
    }
}
