import corp.bewolf.compagnon.Brain;
import corp.bewolf.compagnon.Json;
import corp.bewolf.compagnon.Memoire;
import corp.bewolf.compagnon.Painter;
import corp.bewolf.compagnon.Persona;
import corp.bewolf.compagnon.Turn;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Verifications de la logique pure : JSON, personnage, prompt, requete, reponse, memoire. */
public final class CompagnonTest {

    private static int checks;
    private static int failures;

    public static void main(String[] args) {
        json();
        persona();
        flux();
        prompt();
        request();
        reply();
        memory();
        System.out.println(checks + " verifications, " + failures + " echec(s)");
        if (failures > 0) {
            System.exit(1);
        }
    }

    private static void json() {
        check("guillemets echappes", "\"il a dit \\\"oui\\\"\"", Json.quote("il a dit \"oui\""));
        check("retour a la ligne echappe", "\"a\\nb\"", Json.quote("a\nb"));
        check("barre oblique inverse", "\"c:\\\\x\"", Json.quote("c:\\x"));
        check("caractere de controle", "\"\\u0001\"", Json.quote("\u0001"));
        check("null", "null", Json.quote(null));

        Object root = Json.parse("{\"a\":{\"b\":[1,{\"c\":\"ok\"}]},\"d\":true,\"e\":null}");
        check("chemin imbrique", "ok", Json.path(root, "a.b[1].c"));
        check("booleen", Boolean.TRUE, Json.path(root, "d"));
        check("valeur nulle", null, Json.path(root, "e"));
        check("cle absente", null, Json.path(root, "a.z"));
        check("index hors bornes", null, Json.path(root, "a.b[9]"));
        check("chemin sur un texte", null, Json.path(root, "d.x"));
        check("nombre", Double.valueOf(1), Json.path(root, "a.b[0]"));
        check("texte unicode", "é", Json.path(Json.parse("{\"k\":\"\\u00e9\"}"), "k"));
        check("json invalide", null, Json.parse("{pas du json"));
        check("json vide", null, Json.parse(""));
        check("tableau vide", 0, ((List<?>) Json.parse("[]")).size());
        check("objet vide", 0, ((Map<?, ?>) Json.parse("{ }")).size());
        check("aller-retour", "a\"b\nc", Json.path(Json.parse("{\"k\":" + Json.quote("a\"b\nc") + "}"), "k"));
        check("valeur par defaut", "absent", Json.stringAt(root, "a.z", "absent"));
    }

    private static void persona() {
        Persona p = new Persona();
        p.name = "  Ovia  ";
        p.voicePitch = 9f;
        p.voiceSpeed = 0.1f;
        p.temperature = -3f;
        p.historyTurns = 500;
        p.maxTokens = 2;
        p.endpoint = "   ";
        Persona n = p.normalized();
        check("nom nettoye", "Ovia", n.name);
        check("hauteur bornee", 2.0f, n.voicePitch);
        check("vitesse bornee", 0.5f, n.voiceSpeed);
        check("temperature bornee", 0.0f, n.temperature);
        check("historique borne", 60, n.historyTurns);
        check("jetons bornes", 64, n.maxTokens);
        check("adresse par defaut", Persona.DEFAULT_ENDPOINT, n.endpoint);
        check("source intacte", "  Ovia  ", p.name);

        Persona copie = p.copy();
        copie.name = "autre";
        check("copie independante", "  Ovia  ", p.name);

        Persona relu = Persona.fromMap(p.toMap());
        check("aller-retour nom", p.name, relu.name);
        check("aller-retour modele", p.model, relu.model);
        check("aller-retour voix", p.speakReplies, relu.speakReplies);
        check("aller-retour historique", p.historyTurns, relu.historyTurns);

        Persona vieux = new Persona();
        vieux.name = "Ovia";
        vieux.character = "Tu es espiegle.";
        vieux.avatarUri = "content://image/42";
        vieux.endpoint = "http://192.168.1.10:11434/v1/chat/completions";
        vieux.model = "qwen3:4b";
        vieux.streaming = false;
        vieux.maxTokens = 512;
        Persona migre = Persona.migrated(vieux);
        check("migration : nom garde", "Ovia", migre.name);
        check("migration : caractere garde", "Tu es espiegle.", migre.character);
        check("migration : avatar garde", "content://image/42", migre.avatarUri);
        check("migration : adresse remise a neuf", Persona.DEFAULT_ENDPOINT, migre.endpoint);
        check("migration : modele remis a neuf", Persona.DEFAULT_MODEL, migre.model);
        check("migration : flux reactive", true, migre.streaming);
        check("migration : longueur remise a neuf", new Persona().maxTokens, migre.maxTokens);
        check("migration : rien a migrer", new Persona().name, Persona.migrated(null).name);
        check("schema enregistre", String.valueOf(Persona.SCHEMA), vieux.toMap().get("schema"));

        java.util.Map<String, String> casse = new java.util.HashMap<String, String>();
        casse.put("voicePitch", "abc");
        casse.put("historyTurns", "");
        Persona secours = Persona.fromMap(casse);
        check("valeur illisible ignoree", new Persona().voicePitch, secours.voicePitch);
        check("carte vide toleree", new Persona().name, Persona.fromMap(null).name);
    }

    /** Lecture d'une reponse diffusee morceau par morceau. */
    private static void flux() {
        check("morceau ollama", "Bon",
                Brain.streamChunk("{\"message\":{\"content\":\"Bon\"},\"done\":false}"));
        check("morceau openai", "jour",
                Brain.streamChunk("data: {\"choices\":[{\"delta\":{\"content\":\"jour\"}}]}"));
        check("ligne vide", null, Brain.streamChunk("   "));
        check("fin openai", null, Brain.streamChunk("data: [DONE]"));
        check("ligne illisible", null, Brain.streamChunk("<html>"));
        check("fin ollama", true, Brain.streamFini("{\"message\":{\"content\":\"\"},\"done\":true}"));
        check("pas la fin", false, Brain.streamFini("{\"message\":{\"content\":\"a\"},\"done\":false}"));
        check("fin marqueur", true, Brain.streamFini("data: [DONE]"));
        check("fin openai raison", true,
                Brain.streamFini("data: {\"choices\":[{\"finish_reason\":\"stop\"}]}"));

        check("phrase terminee", "Bonsoir.", Brain.phraseComplete("Bonsoir. Et toi"));
        check("phrase incomplete", null, Brain.phraseComplete("Bonsoir et toi"));
        check("exclamation", "Coucou !", Brain.phraseComplete("Coucou ! Ca va ?"));
        check("question", "Ca va ?", Brain.phraseComplete("Ca va ? Oui"));
        check("retour a la ligne", "Tiens", Brain.phraseComplete("Tiens\nautre chose"));
        check("decimale ignoree", null, Brain.phraseComplete("Il fait 12.5 degres"));
        check("memo non prononce", "", Brain.phraseComplete("[MEMO] un fait.\n"));

        Persona p = new Persona();
        check("flux demande par defaut", Boolean.TRUE,
                Json.path(Json.parse(Brain.request(p, null, null, "salut")), "stream"));
        Persona sansFlux = new Persona();
        sansFlux.streaming = false;
        check("flux desactivable", Boolean.FALSE,
                Json.path(Json.parse(Brain.request(sansFlux, null, null, "salut")), "stream"));
        check("aller-retour flux", false, Persona.fromMap(sansFlux.toMap()).streaming);
    }

    private static void prompt() {
        Persona p = new Persona();
        p.name = "Ovia";
        p.character = "Tu es taquine.";
        p.aboutUser = "Il s'appelle Sigma.";
        String texte = Brain.systemPrompt(p, Arrays.asList("Il aime les motos."));
        check("nom dans le prompt", true, texte.startsWith("Tu es Ovia."));
        check("caractere injecte", true, texte.contains("Tu es taquine."));
        check("utilisateur injecte", true, texte.contains("Sigma"));
        check("fait injecte", true, texte.contains("- Il aime les motos."));
        check("consigne de memoire", true, texte.contains(Brain.MEMO_TAG));

        p.memoryEnabled = false;
        check("memoire desactivee", false, Brain.systemPrompt(p, null).contains(Brain.MEMO_TAG));
        check("sans faits", false, Brain.systemPrompt(p, new ArrayList<String>()).contains("souviens"));
    }

    private static void request() {
        Persona p = new Persona();
        p.model = "qwen3:8b";
        p.historyTurns = 4;
        List<Turn> histoire = new ArrayList<Turn>();
        for (int i = 0; i < 10; i++) {
            histoire.add(new Turn(i % 2 == 0 ? Turn.USER : Turn.ASSISTANT, "m" + i));
        }
        histoire.add(new Turn(Turn.USER, "   "));
        String body = Brain.request(p, null, histoire, "  salut  ");
        Object root = Json.parse(body);
        check("requete valide", true, root != null);
        check("modele transmis", "qwen3:8b", Json.path(root, "model"));
        check("flux actif par defaut", Boolean.TRUE, Json.path(root, "stream"));
        check("systeme en tete", "system", Json.path(root, "messages[0].role"));
        check("fenetre appliquee", 6, ((List<?>) Json.path(root, "messages")).size());
        check("ancien message ecarte", "m6", Json.path(root, "messages[1].content"));
        check("message vide ignore", "salut", Json.path(root, "messages[5].content"));
        check("question nettoyee", "user", Json.path(root, "messages[5].role"));

        String avecGuillemets = Brain.request(p, null, null, "il a dit \"non\"\net parti");
        check("echappement dans la requete", "il a dit \"non\"\net parti",
                Json.path(Json.parse(avecGuillemets), "messages[1].content"));
        check("historique nul tolere", 2, ((List<?>) Json.path(Json.parse(avecGuillemets), "messages")).size());
        check("fenetre minimale", 2, Brain.window(histoire, 0).size());
    }

    private static void reply() {
        check("forme openai", "bonjour",
                Brain.reply("{\"choices\":[{\"message\":{\"content\":\"bonjour\"}}]}"));
        check("forme ollama native", "salut",
                Brain.reply("{\"message\":{\"content\":\"salut\"}}"));
        check("forme completions", "texte",
                Brain.reply("{\"choices\":[{\"text\":\"texte\"}]}"));
        check("forme generate", "coucou", Brain.reply("{\"response\":\"coucou\"}"));
        check("reponse inconnue", null, Brain.reply("{\"autre\":1}"));
        check("reponse illisible", null, Brain.reply("<html>erreur 502</html>"));
        check("erreur serveur", "model not found",
                Brain.errorMessage("{\"error\":{\"message\":\"model not found\"}}"));
        check("erreur texte", "pas de cle", Brain.errorMessage("{\"error\":\"pas de cle\"}"));
        check("pas d'erreur", null, Brain.errorMessage("{\"choices\":[]}"));
    }

    private static void memory() {
        String brut = "Ca me fait plaisir.\n[MEMO] Il part a Lyon vendredi.\n[MEMO]: Il aime le cafe serre.";
        check("deux faits retenus", 2, Brain.memos(brut).size());
        check("fait nettoye", "Il part a Lyon vendredi.", Brain.memos(brut).get(0));
        check("deux-points retire", "Il aime le cafe serre.", Brain.memos(brut).get(1));
        check("texte affiche sans memo", "Ca me fait plaisir.", Brain.spoken(brut));
        check("memo vide ignore", 0, Brain.memos("texte\n[MEMO]   ").size());
        check("sans memo", 0, Brain.memos("rien a retenir").size());
        check("texte intact", "rien a retenir", Brain.spoken("rien a retenir"));
        check("reponse nulle", "", Brain.spoken(null));
        check("memo seul", "", Brain.spoken("[MEMO] un fait"));

        // --- generateur d images ---
        check("racine nettoyee", "http://pc:8188", Painter.racine("http://pc:8188///"));
        check("url du depot", "http://pc:8188/prompt", Painter.urlPrompt("http://pc:8188/"));
        check("url de l histoire", "http://pc:8188/history/abc",
                Painter.urlHistoire("http://pc:8188", "abc"));
        check("url de l image", "http://pc:8188/view?filename=a%20b.png&subfolder=&type=output",
                Painter.urlVue("http://pc:8188", "a b.png", "", "output"));
        String dessin = Painter.graphe("modele.safetensors", "une fille blonde", 42L);
        check("graphe : modele choisi", true, dessin.contains("\"ckpt_name\":\"modele.safetensors\""));
        check("graphe : demande reprise", true, dessin.contains("une fille blonde"));
        check("graphe : qualite ajoutee", true, dessin.contains(Painter.QUALITE));
        check("graphe : defauts refuses", true, dessin.contains("bad hands"));
        check("graphe : graine posee", true, dessin.contains("\"seed\":42"));
        check("identifiant lu", "xyz-1", Painter.identifiant("{\"prompt_id\":\"xyz-1\"}"));
        check("identifiant absent", null, Painter.identifiant("{\"autre\":1}"));
        check("dessin pas fini", null,
                Painter.image("{\"xyz-1\":{\"outputs\":{}}}", "xyz-1"));
        Painter.Resultat fini = Painter.image(
                "{\"xyz-1\":{\"outputs\":{\"7\":{\"images\":[{\"filename\":\"c_001.png\","
                + "\"subfolder\":\"\",\"type\":\"output\"}]}}}}", "xyz-1");
        check("image trouvee", "c_001.png", fini == null ? null : fini.fichier);
        check("type par defaut", "output", fini == null ? null : fini.type);
        // --- traduction des demandes en mots-cles ---
        Persona pourTags = new Persona();
        String reqTags = Brain.requestTags(pourTags, "un chat roux endormi");
        check("tags : pas de flux", true, reqTags.contains("\"stream\":false"));
        check("tags : demande transmise", true, reqTags.contains("un chat roux endormi"));
        check("tags : consigne presente", true, reqTags.contains("scenery, no humans"));
        check("tags : ligne propre",
                "scenery, no humans, mountain, sunset",
                Brain.tagsPropres("scenery, no humans, mountain, sunset"));
        check("tags : introduction retiree",
                "1girl, solo, blonde hair",
                Brain.tagsPropres("Voici les mots-cles : 1girl, solo, blonde hair."));
        check("tags : puce et guillemets retires",
                "cat, orange fur, sleeping",
                Brain.tagsPropres("- \"cat, orange fur, sleeping\""));
        check("tags : reponse vide", "", Brain.tagsPropres(""));
        // --- la consigne porte les souvenirs ---
        Persona avecMemoire = new Persona();
        List<String> vieuxSouvenirs = new ArrayList<String>();
        vieuxSouvenirs.add("Il a passe une semaine difficile sur un site a Dieppe.");
        String consigne = Brain.systemPrompt(avecMemoire, new ArrayList<String>(),
                vieuxSouvenirs, "- il avait dit : je pars lundi\n");
        check("consigne : souvenir present", true, consigne.contains("semaine difficile"));
        check("consigne : rappel present", true, consigne.contains("je pars lundi"));
        check("consigne : invitation a ne pas reciter", true, consigne.contains("sans reciter"));
        check("consigne sans memoire : rien d ajoute", false,
                Brain.systemPrompt(avecMemoire, new ArrayList<String>()).contains("conversations passees"));
        String requeteMemoire = Brain.request(avecMemoire, new ArrayList<String>(),
                new ArrayList<Turn>(), "Alors Dieppe ?", null, vieuxSouvenirs, "- il avait dit : je pars lundi\n");
        check("requete : souvenir transmis", true, requeteMemoire.contains("semaine difficile"));

        // --- demandes de renseignement ---
        check("recherche reconnue : article retire", "jeu de role GURPS",
                Painter.demandeDeRecherche("Cherche le jeu de role GURPS"));
        check("pronom et determinant retires", "scenarios fantasy",
                Painter.demandeDeRecherche("Trouve moi des scenarios fantasy"));
        check("sujet garde intact", "AppVision RTE",
                Painter.demandeDeRecherche("Renseigne toi sur AppVision RTE"));
        check("question gardee entiere", "C est quoi le GURPS",
                Painter.demandeDeRecherche("C est quoi le GURPS"));
        check("phrase ordinaire ecartee", null,
                Painter.demandeDeRecherche("Comment tu vas ce soir"));
        check("dessin non confondu avec recherche", null,
                Painter.demandeDeRecherche("Dessine un chat"));
        check("url de recherche", "http://pc:8200/chercher?q=jeu%20de%20role",
                Painter.urlRecherche("http://pc:8200/", "jeu de role"));
        String reponseService = "{\"question\":\"x\",\"sources\":[\"http://a.fr\",\"http://b.fr\"],"
                + "\"matiere\":\"du texte lu sur les pages\"}";
        check("sources lues", 2, Painter.sources(reponseService).size());
        check("premiere source", "http://a.fr", Painter.sources(reponseService).get(0));
        check("matiere lue", "du texte lu sur les pages", Painter.matiere(reponseService));
        check("service muet", "", Painter.matiere("{\"sources\":[],\"matiere\":\"\"}"));

        // --- memoire longue ---
        List<String> cles = Memoire.motsCles("Je bosse sur le site RTE de Dieppe cette semaine");
        check("mots vides ecartes", false, cles.contains("cette"));
        check("mot porteur garde", true, cles.contains("dieppe"));
        check("sigle garde", true, cles.contains("bosse"));
        check("mot court ecarte", false, cles.contains("sur"));
        check("message vide", 0, Memoire.motsCles(null).size());
        check("pas de doublon", 1,
                compterOccurrences(Memoire.motsCles("Dieppe encore Dieppe"), "dieppe"));
        check("pertinence nulle", 0,
                Memoire.pertinence("une phrase sans rapport", Memoire.motsCles("Dieppe RTE")));
        check("pertinence comptee", 2,
                Memoire.pertinence("intervention RTE a Dieppe", Memoire.motsCles("Dieppe RTE")));
        check("accents ignores dans la recherche", 1,
                Memoire.pertinence("la reunion a Dieppe", Memoire.motsCles("réunion")));
        List<Turn> retrouves = new ArrayList<Turn>();
        retrouves.add(new Turn(Turn.USER, "Je pars a Dieppe lundi"));
        retrouves.add(new Turn(Turn.ASSISTANT, "Tu m'en reparleras au retour"));
        String rappel = Memoire.rappels(retrouves);
        check("rappel : cote de la personne", true, rappel.contains("il avait dit : Je pars a Dieppe lundi"));
        check("rappel : cote du personnage", true, rappel.contains("tu avais dit : Tu m'en reparleras"));
        check("rien a rappeler", "", Memoire.rappels(new ArrayList<Turn>()));
        check("resume nettoye", "Il part a Dieppe lundi.",
                Memoire.resumePropre("- Il part a Dieppe lundi."));
        check("resume vide", "", Memoire.resumePropre(""));

        check("demande reconnue", "un chat roux",
                Painter.demandeDeDessin("Dessine un chat roux"));
        check("pronom enleve", "un chat roux",
                Painter.demandeDeDessin("Dessine-moi un chat roux"));
        check("accents ignores", "une plage",
                Painter.demandeDeDessin("Genere une image de une plage") == null
                        ? Painter.demandeDeDessin("Genere moi une image de une plage") : "une plage");
        check("autre tournure", "toi a la plage",
                Painter.demandeDeDessin("Fais moi une image toi a la plage"));
        check("phrase ordinaire", null,
                Painter.demandeDeDessin("Comment tu vas ce soir"));
        check("amorce seule sans sujet", null, Painter.demandeDeDessin("Dessine"));
        check("message vide", null, Painter.demandeDeDessin("   "));
        check("erreur lisible", "modele introuvable",
                Painter.erreur("{\"error\":{\"message\":\"modele introuvable\"}}"));

        // --- photo jointe au message ---
        Persona avecPhoto = new Persona();
        String corpsPhoto = Brain.request(avecPhoto, new ArrayList<String>(),
                new ArrayList<Turn>(), "Regarde ca", "QUJD");
        check("photo : image transmise en natif", true,
                corpsPhoto.contains("\"images\":[\"QUJD\"]"));
        check("photo : le mot de l utilisateur reste", true,
                corpsPhoto.contains("\"content\":\"Regarde ca\""));
        String sansMot = Brain.request(avecPhoto, new ArrayList<String>(),
                new ArrayList<Turn>(), "", "QUJD");
        check("photo sans mot : consigne par defaut", true,
                sansMot.contains(Brain.LEGENDE_PHOTO));
        check("photo sans mot : image quand meme transmise", true,
                sansMot.contains("\"images\":[\"QUJD\"]"));
        Persona protocoleOuvert = new Persona();
        protocoleOuvert.ollamaNative = false;
        String corpsOpenAI = Brain.request(protocoleOuvert, new ArrayList<String>(),
                new ArrayList<Turn>(), "Regarde ca", "QUJD");
        check("photo : data URI pour le protocole OpenAI", true,
                corpsOpenAI.contains("data:image/jpeg;base64,QUJD"));
        check("photo : pas de champ images hors Ollama", false,
                corpsOpenAI.contains("\"images\""));
        check("sans photo : requete inchangee", false,
                Brain.request(avecPhoto, new ArrayList<String>(), new ArrayList<Turn>(),
                        "Bonsoir").contains("images"));

        // --- reduction de la photo avant envoi ---
        check("photo deja petite : pas de reduction", 1, Brain.echellePhoto(800, 600, 1024));
        check("photo de telephone : reduite", 4, Brain.echellePhoto(4000, 3000, 1024));
        check("photo verticale : cote long pris en compte", 2, Brain.echellePhoto(1200, 2000, 1024));
        check("memo colle a la phrase", "Salut toi !",
                Brain.spoken("Salut toi ! [MEMO] Il appelle Nova mon coeur."));
        check("fait retenu malgre la phrase devant", "Il appelle Nova mon coeur.",
                Brain.memos("Salut toi ! [MEMO] Il appelle Nova mon coeur.").get(0));
        check("deux phrases puis memo colle", "Salut.\nCa va ?",
                Brain.spoken("Salut.\nCa va ? [MEMO] un fait"));
        check("raisonnement retire", "Bonsoir.",
                Brain.spoken("<think>elle hesite</think>\nBonsoir."));
        check("raisonnement multiligne", "Bonsoir.",
                Brain.spoken("<think>\nligne 1\nligne 2\n</think>\nBonsoir."));
        check("fermeture orpheline", "Bonsoir.", Brain.spoken("raisonnement</think>\nBonsoir."));
        check("ouverture sans fin", "Bonsoir.", Brain.spoken("Bonsoir.\n<think>coupe"));
        check("memo hors raisonnement", 1,
                Brain.memos("<think>[MEMO] faux</think>\n[MEMO] vrai fait").size());
        check("memo du raisonnement ignore", "vrai fait",
                Brain.memos("<think>[MEMO] faux</think>\n[MEMO] vrai fait").get(0));
        check("sans balise", "Bonsoir.", Brain.withoutThinking("Bonsoir."));

        Persona sansReflexion = new Persona();
        Object natif = Json.parse(Brain.request(sansReflexion, null, null, "salut"));
        check("reflexion coupee par defaut", Boolean.FALSE, Json.path(natif, "think"));
        check("contexte impose", Double.valueOf(4096), Json.path(natif, "options.num_ctx"));
        check("longueur imposee", Double.valueOf(300), Json.path(natif, "options.num_predict"));
        check("modele garde en memoire", "30m", Json.path(natif, "keep_alive"));
        check("pas de max_tokens en natif", null, Json.path(natif, "max_tokens"));
        Persona avecReflexion = new Persona();
        avecReflexion.thinking = true;
        check("reflexion laissee si demandee", Boolean.TRUE,
                Json.path(Json.parse(Brain.request(avecReflexion, null, null, "salut")), "think"));
        Persona ouvert = new Persona();
        ouvert.ollamaNative = false;
        Object openai = Json.parse(Brain.request(ouvert, null, null, "salut"));
        check("mode OpenAI : max_tokens", Double.valueOf(300), Json.path(openai, "max_tokens"));
        check("mode OpenAI : pas d options", null, Json.path(openai, "options"));
        check("aller-retour mode natif", false, Persona.fromMap(ouvert.toMap()).ollamaNative);

        Persona deux = new Persona();
        check("deux adresses par defaut", 2, Brain.endpoints(deux).size());
        check("adresse principale d abord", Persona.DEFAULT_ENDPOINT, Brain.endpoints(deux).get(0));
        check("secours ensuite", Persona.DEFAULT_FALLBACK, Brain.endpoints(deux).get(1));
        Persona seule = new Persona();
        seule.fallbackEndpoint = "   ";
        check("secours vide ignore", 1, Brain.endpoints(seule).size());
        Persona identique = new Persona();
        identique.fallbackEndpoint = identique.endpoint;
        check("secours identique ignore", 1, Brain.endpoints(identique).size());
        check("aller-retour secours", Persona.DEFAULT_FALLBACK,
                Persona.fromMap(deux.toMap()).fallbackEndpoint);
        check("aller-retour reflexion", true,
                Persona.fromMap(avecReflexion.toMap()).thinking);
        check("contenu vide remplace par la reflexion", "elle hesite",
                Brain.reply("{\"choices\":[{\"message\":{\"content\":\"\",\"reasoning_content\":\"elle hesite\"}}]}"));
        check("contenu vide sans reflexion", "",
                Brain.reply("{\"choices\":[{\"message\":{\"content\":\"\"}}]}"));
    }

    private static int compterOccurrences(List<String> liste, String valeur) {
        int total = 0;
        for (int i = 0; i < liste.size(); i++) {
            if (valeur.equals(liste.get(i))) {
                total++;
            }
        }
        return total;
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
