package corp.bewolf.compagnon;

import java.util.ArrayList;
import java.util.List;

/**
 * Le cerveau, cote logique : prompt systeme, fenetre d'historique, requete et reponse.
 * Rien ici ne touche au reseau ni a Android, pour que tout soit verifie par les tests JVM.
 *
 * Le dialogue passe par le protocole « chat completions » compatible OpenAI, celui que
 * servent Ollama, llama.cpp, vLLM, LM Studio, DashScope et OpenRouter : un modele Qwen
 * se change donc en modifiant l'adresse et le nom du modele, sans toucher au code.
 */
public final class Brain {

    /** Marqueur que le modele peut emettre pour retenir un fait durable. */
    public static final String MEMO_TAG = "[MEMO]";

    /** Ce que l'on dit au modele quand une photo part sans un mot pour l'accompagner. */
    public static final String LEGENDE_PHOTO = "Regarde cette photo et reagis.";

    private Brain() {
    }

    /**
     * Prompt systeme : identite du personnage, ce qu'il sait de l'utilisateur,
     * les faits retenus, et la consigne de memorisation.
     */
    public static String systemPrompt(Persona persona, List<String> facts) {
        return systemPrompt(persona, facts, null, null);
    }

    /**
     * Meme consigne, enrichie de ce que le personnage retrouve de loin : les souvenirs
     * des conversations passees, et les echanges anciens qui parlent du sujet du jour.
     */
    public static String systemPrompt(Persona persona, List<String> facts,
                                      List<String> souvenirs, String rappels) {
        Persona p = persona.normalized();
        StringBuilder out = new StringBuilder();
        out.append("Tu es ").append(p.name).append(".\n");
        out.append(p.character).append("\n");
        out.append("Reste toujours dans ce personnage. Ne dis jamais que tu es un modele de langage, ")
           .append("une intelligence artificielle ou un assistant.\n");
        out.append("Reponds en 1 a 4 phrases, sauf si on te demande de developper. ")
           .append("Pas de listes a puces ni de titres : c'est une conversation parlee.\n");
        if (!p.aboutUser.isEmpty()) {
            out.append("Ce que tu sais de la personne a qui tu parles : ").append(p.aboutUser).append("\n");
        }
        if (facts != null && !facts.isEmpty()) {
            out.append("Ce dont tu te souviens de vos echanges :\n");
            for (int i = 0; i < facts.size(); i++) {
                out.append("- ").append(facts.get(i)).append("\n");
            }
        }
        if (souvenirs != null && !souvenirs.isEmpty()) {
            out.append("Ce que tu gardes de vos conversations passees :\n");
            for (int i = 0; i < souvenirs.size(); i++) {
                out.append("- ").append(souvenirs.get(i)).append("\n");
            }
        }
        if (rappels != null && !rappels.trim().isEmpty()) {
            out.append("Vous aviez deja parle de cela :\n").append(rappels.trim()).append("\n")
               .append("Sers-t'en si c'est utile, sans reciter : parle comme quelqu'un qui s'en souvient.\n");
        }
        if (p.memoryEnabled) {
            out.append("Quand la personne te confie un fait durable (prenom, gout, projet, date, habitude), ")
               .append("termine ta reponse par une ligne ").append(MEMO_TAG)
               .append(" suivie du fait, en une phrase. Sinon, n'ecris pas cette ligne.\n");
        }
        return out.toString();
    }

    /**
     * Les derniers tours, dans l'ordre, limites par {@code historyTurns}.
     * Les tours vides sont ecartes avant le decoupage : un message sans texte ne doit pas
     * consommer une place de la fenetre au detriment d'un vrai echange.
     */
    public static List<Turn> window(List<Turn> history, int historyTurns) {
        List<Turn> kept = new ArrayList<Turn>();
        if (history == null) {
            return kept;
        }
        for (int i = 0; i < history.size(); i++) {
            Turn turn = history.get(i);
            if (turn != null && !turn.text.trim().isEmpty()) {
                kept.add(turn);
            }
        }
        int keep = Math.max(2, historyTurns);
        if (kept.size() <= keep) {
            return kept;
        }
        return new ArrayList<Turn>(kept.subList(kept.size() - keep, kept.size()));
    }

    /**
     * Corps JSON de la requete.
     *
     * Deux protocoles, selon le serveur :
     *  - Ollama natif (/api/chat) : seul chemin ou « think » est respecte et ou la taille
     *    de contexte se demande par requete, ce qui garde le modele entier en VRAM ;
     *  - compatible OpenAI (/v1/chat/completions) : pour vLLM, DashScope, OpenRouter.
     */
    public static String request(Persona persona, List<String> facts, List<Turn> history, String userText) {
        return request(persona, facts, history, userText, null);
    }

    /**
     * Meme requete, avec une photo jointe au dernier message. L'image est passee en base64
     * sans en-tete : sous Ollama elle va dans {@code images}, sous le protocole OpenAI dans
     * un contenu en deux morceaux, texte puis {@code image_url} en data URI.
     */
    public static String request(Persona persona, List<String> facts, List<Turn> history,
                                 String userText, String imageBase64) {
        return request(persona, facts, history, userText, imageBase64, null, null);
    }

    /** Meme requete, avec les souvenirs lointains et les echanges retrouves. */
    public static String request(Persona persona, List<String> facts, List<Turn> history,
                                 String userText, String imageBase64,
                                 List<String> souvenirs, String rappels) {
        Persona p = persona.normalized();
        StringBuilder body = new StringBuilder();
        body.append("{\"model\":").append(Json.quote(p.model));
        if (p.ollamaNative) {
            body.append(",\"stream\":").append(p.streaming);
            body.append(",\"think\":").append(p.thinking);
            body.append(",\"keep_alive\":\"30m\"");
            body.append(",\"options\":{\"temperature\":").append(p.temperature)
                .append(",\"num_predict\":").append(p.maxTokens)
                .append(",\"num_ctx\":").append(p.contextSize)
                .append("}");
        } else {
            body.append(",\"temperature\":").append(p.temperature);
            body.append(",\"max_tokens\":").append(p.maxTokens);
            body.append(",\"stream\":").append(p.streaming);
            if (!p.thinking) {
                body.append(",\"think\":false");
            }
        }
        body.append(",\"messages\":[");
        body.append("{\"role\":\"system\",\"content\":")
            .append(Json.quote(systemPrompt(p, facts, souvenirs, rappels))).append("}");
        List<Turn> turns = window(history, p.historyTurns);
        for (int i = 0; i < turns.size(); i++) {
            Turn turn = turns.get(i);
            body.append(",{\"role\":").append(Json.quote(turn.role))
                .append(",\"content\":").append(Json.quote(turn.text)).append("}");
        }
        boolean photo = imageBase64 != null && !imageBase64.trim().isEmpty();
        String dit = userText == null ? "" : userText.trim();
        if (photo && dit.isEmpty()) {
            dit = LEGENDE_PHOTO;
        }
        if (!dit.isEmpty()) {
            if (!photo) {
                body.append(",{\"role\":\"user\",\"content\":").append(Json.quote(dit)).append("}");
            } else if (p.ollamaNative) {
                body.append(",{\"role\":\"user\",\"content\":").append(Json.quote(dit))
                    .append(",\"images\":[").append(Json.quote(imageBase64.trim())).append("]}");
            } else {
                body.append(",{\"role\":\"user\",\"content\":[")
                    .append("{\"type\":\"text\",\"text\":").append(Json.quote(dit)).append("},")
                    .append("{\"type\":\"image_url\",\"image_url\":{\"url\":")
                    .append(Json.quote("data:image/jpeg;base64," + imageBase64.trim()))
                    .append("}}]}");
            }
        }
        body.append("]}");
        return body.toString();
    }

    /**
     * Texte de la reponse. Couvre la forme OpenAI ({@code choices[0].message.content}),
     * la forme native d'Ollama ({@code message.content}) et la forme « completions »
     * ({@code choices[0].text}). Retourne null si aucune ne correspond.
     */
    public static String reply(String json) {
        Object root = Json.parse(json);
        if (root == null) {
            return null;
        }
        Object value = Json.path(root, "choices[0].message.content");
        if (!(value instanceof String)) {
            value = Json.path(root, "message.content");
        }
        if (!(value instanceof String)) {
            value = Json.path(root, "choices[0].text");
        }
        if (!(value instanceof String)) {
            value = Json.path(root, "response");
        }
        if (value instanceof String && ((String) value).trim().isEmpty()) {
            // Reponse entierement partie en raisonnement : mieux vaut le montrer que rien.
            Object pensee = Json.path(root, "choices[0].message.reasoning_content");
            if (!(pensee instanceof String)) {
                pensee = Json.path(root, "choices[0].message.thinking");
            }
            if (pensee instanceof String && !((String) pensee).trim().isEmpty()) {
                return (String) pensee;
            }
        }
        return value instanceof String ? (String) value : null;
    }

    /** Message d'erreur renvoye par le serveur, s'il en donne un. */
    public static String errorMessage(String json) {
        Object root = Json.parse(json);
        if (root == null) {
            return null;
        }
        Object value = Json.path(root, "error.message");
        if (!(value instanceof String)) {
            value = Json.path(root, "error");
        }
        return value instanceof String ? (String) value : null;
    }

    /**
     * Le morceau de texte porte par une ligne de flux, ou null si la ligne n'en contient
     * pas. Couvre le NDJSON d'Ollama ({@code {"message":{"content":"..."}}}) et le SSE
     * compatible OpenAI ({@code data: {"choices":[{"delta":{"content":"..."}}]}}).
     */
    public static String streamChunk(String ligne) {
        if (ligne == null) {
            return null;
        }
        String texte = ligne.trim();
        if (texte.isEmpty()) {
            return null;
        }
        if (texte.startsWith("data:")) {
            texte = texte.substring(5).trim();
            if (texte.equals("[DONE]")) {
                return null;
            }
        }
        Object root = Json.parse(texte);
        if (root == null) {
            return null;
        }
        Object valeur = Json.path(root, "message.content");
        if (!(valeur instanceof String)) {
            valeur = Json.path(root, "choices[0].delta.content");
        }
        if (!(valeur instanceof String)) {
            valeur = Json.path(root, "response");
        }
        return valeur instanceof String ? (String) valeur : null;
    }

    /** Vrai quand la ligne annonce la fin du flux. */
    public static boolean streamFini(String ligne) {
        if (ligne == null) {
            return false;
        }
        String texte = ligne.trim();
        if (texte.startsWith("data:")) {
            texte = texte.substring(5).trim();
        }
        if (texte.equals("[DONE]")) {
            return true;
        }
        Object root = Json.parse(texte);
        if (root == null) {
            return false;
        }
        return Boolean.TRUE.equals(Json.path(root, "done"))
                || Json.path(root, "choices[0].finish_reason") instanceof String;
    }

    /**
     * La premiere phrase complete contenue dans {@code tampon}, pour la dire a voix haute
     * sans attendre la fin de la reponse ; null tant qu'aucune phrase n'est terminee.
     * Une ligne de memorisation n'est jamais prononcee.
     */
    public static String phraseComplete(String tampon) {
        if (tampon == null) {
            return null;
        }
        int coupe = -1;
        for (int i = 0; i < tampon.length(); i++) {
            char c = tampon.charAt(i);
            if (c == '.' || c == '!' || c == '?' || c == '\n') {
                // Un point suivi d'un chiffre ou colle a une abreviation n'est pas une fin.
                if (c != '\n' && i + 1 < tampon.length() && !estSeparateur(tampon.charAt(i + 1))) {
                    continue;
                }
                coupe = i;
                break;
            }
        }
        if (coupe < 0) {
            return null;
        }
        String phrase = tampon.substring(0, coupe + 1).trim();
        if (phrase.isEmpty() || phrase.contains(MEMO_TAG)) {
            return "";
        }
        return phrase;
    }

    private static boolean estSeparateur(char c) {
        return c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '"';
    }

    /**
     * Les adresses a essayer, dans l'ordre : la principale, puis celle de secours si elle
     * est renseignee et differente. Le telephone change de reseau sans prevenir.
     */
    public static List<String> endpoints(Persona persona) {
        Persona p = persona.normalized();
        List<String> out = new ArrayList<String>();
        out.add(p.endpoint);
        if (!p.fallbackEndpoint.isEmpty() && !p.fallbackEndpoint.equals(p.endpoint)) {
            out.add(p.fallbackEndpoint);
        }
        return out;
    }

    /** Les faits que le modele demande de retenir, un par ligne {@code [MEMO]}. */
    public static List<String> memos(String reply) {
        List<String> memos = new ArrayList<String>();
        if (reply == null) {
            return memos;
        }
        String[] lines = withoutThinking(reply).split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            int tag = line.indexOf(MEMO_TAG);
            if (tag < 0) {
                continue;
            }
            String fact = line.substring(tag + MEMO_TAG.length()).trim();
            while (fact.startsWith(":") || fact.startsWith("-")) {
                fact = fact.substring(1).trim();
            }
            if (!fact.isEmpty()) {
                memos.add(fact);
            }
        }
        return memos;
    }

    /**
     * Retire le raisonnement des modeles « thinking » (qwen3, gpt-oss...), qui le rendent
     * parfois dans le contenu au lieu d'un champ separe. Un bloc non ferme est coupe jusqu'a
     * la fin, et une fermeture orpheline fait tomber tout ce qui la precede.
     */
    public static String withoutThinking(String reply) {
        if (reply == null) {
            return "";
        }
        String text = reply.replaceAll("(?s)<think>.*?</think>", "");
        int close = text.indexOf("</think>");
        if (close >= 0) {
            text = text.substring(close + "</think>".length());
        }
        int open = text.indexOf("<think>");
        if (open >= 0) {
            text = text.substring(0, open);
        }
        return text.trim();
    }

    /**
     * Consigne donnee au cerveau pour transformer une demande en francais en mots-cles
     * anglais, la seule forme que les modeles de dessin comprennent vraiment.
     */
    private static final String CONSIGNE_TAGS =
            "Tu convertis une demande d'image en mots-cles anglais pour un modele de dessin.\n"
            + "Reponds uniquement par des mots-cles anglais separes par des virgules.\n"
            + "Pas de phrase, pas d'explication, pas de ponctuation finale.\n"
            + "Si la scene ne contient aucune personne, commence par: scenery, no humans.\n"
            + "Si elle contient une personne seule, commence par: 1girl, solo. ou 1boy, solo.\n"
            + "Garde tels quels les mots-cles deja en anglais.";

    /** Requete de traduction d'une demande de dessin en mots-cles. */
    public static String requestTags(Persona persona, String demande) {
        Persona p = persona.normalized();
        StringBuilder body = new StringBuilder();
        body.append("{\"model\":").append(Json.quote(p.model));
        body.append(",\"stream\":false");
        body.append(",\"think\":false");
        body.append(",\"keep_alive\":\"30m\"");
        body.append(",\"options\":{\"temperature\":0.2,\"num_predict\":120,\"num_ctx\":")
            .append(p.contextSize).append("}");
        body.append(",\"messages\":[");
        body.append("{\"role\":\"system\",\"content\":").append(Json.quote(CONSIGNE_TAGS)).append("},");
        body.append("{\"role\":\"user\",\"content\":")
            .append(Json.quote(demande == null ? "" : demande.trim())).append("}]}");
        return body.toString();
    }

    /**
     * Nettoie ce que le cerveau rend : on ne garde que la ligne de mots-cles, debarrassee
     * des guillemets, des puces et d'une eventuelle phrase d'introduction.
     */
    public static String tagsPropres(String reponse) {
        String texte = spoken(reponse);
        if (texte.isEmpty()) {
            return "";
        }
        String[] lignes = texte.split("\\r?\\n");
        String choisie = "";
        for (int i = 0; i < lignes.length; i++) {
            String ligne = lignes[i].trim();
            while (ligne.startsWith("-") || ligne.startsWith("*") || ligne.startsWith("\u2022")) {
                ligne = ligne.substring(1).trim();
            }
            // La bonne ligne est celle qui ressemble a une liste : elle a des virgules.
            if (ligne.indexOf(',') >= 0 && ligne.length() > choisie.length()) {
                choisie = ligne;
            }
        }
        if (choisie.isEmpty()) {
            choisie = lignes[lignes.length - 1].trim();
        }
        choisie = choisie.replace("\"", "").replace("`", "").trim();
        // Une introduction du type « Voici les mots-cles : a, b » perd sa partie gauche.
        int deuxPoints = choisie.indexOf(':');
        if (deuxPoints >= 0 && deuxPoints < choisie.length() - 1
                && choisie.indexOf(',') > deuxPoints) {
            choisie = choisie.substring(deuxPoints + 1).trim();
        }
        while (choisie.endsWith(".") || choisie.endsWith(",")) {
            choisie = choisie.substring(0, choisie.length() - 1).trim();
        }
        return choisie;
    }

    /**
     * Diviseur de taille a appliquer a une photo pour que son plus grand cote passe sous
     * {@code coteMax}. Android ne sait sous-echantillonner que par puissances de deux.
     */
    public static int echellePhoto(int largeur, int hauteur, int coteMax) {
        int cote = Math.max(largeur, hauteur);
        int facteur = 1;
        if (coteMax <= 0) {
            return facteur;
        }
        while (cote / facteur > coteMax) {
            facteur *= 2;
        }
        return facteur;
    }

    /** La reponse telle qu'elle doit etre affichee et prononcee : sans raisonnement ni memos. */
    public static String spoken(String reply) {
        if (reply == null) {
            return "";
        }
        String base = withoutThinking(reply);
        String[] lines = base.split("\\r?\\n");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            String ligne = lines[i];
            int tag = ligne.indexOf(MEMO_TAG);
            if (tag >= 0) {
                // Le modele colle parfois le memo a la suite de sa phrase : on ne jette
                // que le memo, jamais la phrase qui le precede sur la meme ligne.
                ligne = ligne.substring(0, tag);
            }
            if (ligne.trim().isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(ligne);
        }
        return out.toString().trim();
    }
}
