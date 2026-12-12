package corp.bewolf.compagnon;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Le personnage unique de l'application : identite, caractere, voix et cerveau.
 * Tout est modifiable depuis l'ecran Personnage ; rien n'est code en dur ailleurs.
 * Classe sans dependance Android pour rester testable sur un JVM de bureau.
 */
public final class Persona {

    /**
     * Version des reglages enregistres. Quand elle augmente, les reglages techniques
     * d'une installation precedente sont remis a neuf au premier demarrage : sans cela,
     * une adresse ou un modele perimes survivent a la mise a jour et l'application se
     * tait sans que rien ne l'explique. Ce qui fait le personnage, lui, est conserve.
     */
    public static final int SCHEMA = 4;

    /** Valeurs par defaut d'un cerveau Qwen servi en local (Ollama, llama.cpp, vLLM, LM Studio). */
    /** Adresse du PC sur le reseau de la maison : la plus rapide quand le Wi-Fi est la. */
    public static final String DEFAULT_ENDPOINT = "http://192.168.1.5:11434/api/chat";
    /** Generateur d'images par defaut : ComfyUI sur le meme poste que le cerveau. */
    public static final String DEFAULT_IMAGE_SERVER = "http://192.168.1.5:8188";
    /** Modele de dessin installe par defaut ; tout autre fichier de models/checkpoints convient. */
    public static final String DEFAULT_IMAGE_MODEL = "Illustrious-XL-v0.1.safetensors";
    /** Service de recherche par defaut : sur le meme poste que le cerveau. */
    public static final String DEFAULT_SEARCH_SERVER = "http://192.168.1.5:8200";
    /** Adresse Tailscale du meme PC : utilisee des que la premiere ne repond pas. */
    public static final String DEFAULT_FALLBACK = "http://100.96.75.126:11434/api/chat";
    /**
     * Qwen3.5-9B Uncensored « Aggressive », prepare sur le lab avec un contexte de 4096 :
     * 5,21 Go entierement en VRAM sur les deux T600, 18,7 jetons/s, et une langue
     * nettement plus riche que le modele de 4 milliards qu'il remplace. Le flux rend
     * ce debit imperceptible : les premiers mots arrivent avant la fin de la phrase.
     */
    public static final String DEFAULT_MODEL = "nova";

    public String name = "Nova";
    /** URI persistante de l'image d'avatar choisie par l'utilisateur ; vide = avatar par defaut. */
    public String avatarUri = "";
    /** Caractere, maniere de parler, histoire : texte libre injecte dans le prompt systeme. */
    public String character =
            "Tu es une compagne numerique chaleureuse, taquine et curieuse. "
            + "Tu parles francais, en phrases courtes et vivantes, comme dans une vraie conversation. "
            + "Tu as ta propre humeur et tes propres gouts, tu poses des questions, "
            + "tu te souviens de ce qui compte pour la personne a qui tu parles.";
    /** Ce que le personnage sait de l'utilisateur, ecrit par l'utilisateur lui-meme. */
    public String aboutUser = "";
    /** Premiere phrase affichee quand la conversation est vide. */
    public String greeting = "Te revoila. J'attendais que tu te montres.";

    public String voiceLanguage = "fr-FR";
    /** 0.5 a 2.0 */
    public float voicePitch = 1.05f;
    /** 0.5 a 2.0 */
    public float voiceSpeed = 1.0f;
    public boolean speakReplies = true;

    public String endpoint = DEFAULT_ENDPOINT;
    /**
     * Adresse essayee quand la premiere ne repond pas : le telephone passe du Wi-Fi a la
     * 5G sans prevenir, et une compagne qui se tait parce qu'on a change de reseau n'est
     * pas acceptable. Vide pour n'en essayer qu'une.
     */
    public String fallbackEndpoint = DEFAULT_FALLBACK;
    public String model = DEFAULT_MODEL;
    /** Vide pour un serveur local ; renseignee pour DashScope, OpenRouter ou une passerelle. */
    public String apiKey = "";
    public float temperature = 0.8f;
    public int maxTokens = 300;
    /** Nombre de messages d'historique renvoyes au modele a chaque tour. */
    public int historyTurns = 16;
    /** Le modele peut ecrire [MEMO] ... pour retenir un fait durable. */
    public boolean memoryEnabled = true;
    /**
     * Laisse le modele reflechir avant de repondre. Decoche par defaut : qwen3 et gpt-oss
     * depensent alors leurs jetons en raisonnement et rendent un contenu vide ou tronque,
     * ce qui ne convient pas a une conversation. Le champ envoye (think) est compris par
     * Ollama ; avec un autre serveur, laisser cette case cochee.
     */
    public boolean thinking = false;
    /**
     * Parler a Ollama dans son propre protocole (/api/chat) plutot qu'en compatible OpenAI.
     * Mesure sur le lab : c'est le seul chemin ou « think: false » est respecte, et le seul
     * qui permette d'imposer la taille de contexte, donc de garder le modele entier en VRAM.
     * Memes questions : 1,9 s de moyenne ici, contre 12 s et des reponses vides par /v1.
     * A decocher pour un serveur qui n'est pas Ollama (vLLM, DashScope, OpenRouter).
     */
    public boolean ollamaNative = true;
    /**
     * Afficher et dire la reponse au fur et a mesure qu'elle arrive, au lieu d'attendre
     * qu'elle soit finie. C'est ce qui fait la difference entre une compagne qui repond
     * et une conversation : les premiers mots arrivent en une seconde meme si la phrase
     * complete en demande quatre.
     */
    public boolean streaming = true;
    /** Fenetre de contexte demandee au serveur Ollama. Trop grande, elle chasse le modele de la VRAM. */
    public int contextSize = 4096;

    /**
     * Adresse du generateur d'images ComfyUI, vide si le personnage ne dessine pas.
     * C'est la racine du serveur : l'application y ajoute /prompt, /history et /view.
     */
    public String imageServer = DEFAULT_IMAGE_SERVER;
    /** Nom du fichier de modele a charger pour dessiner, tel qu'il est dans models/checkpoints. */
    public String imageModel = DEFAULT_IMAGE_MODEL;
    /** Adresse du service de recherche, vide si le personnage ne se renseigne pas. */
    public String searchServer = DEFAULT_SEARCH_SERVER;

    public Persona() {
    }

    /** Copie defensive : l'ecran Personnage modifie une copie, et ne l'enregistre qu'a la validation. */
    public Persona copy() {
        Persona other = new Persona();
        other.name = name;
        other.avatarUri = avatarUri;
        other.character = character;
        other.aboutUser = aboutUser;
        other.greeting = greeting;
        other.voiceLanguage = voiceLanguage;
        other.voicePitch = voicePitch;
        other.voiceSpeed = voiceSpeed;
        other.speakReplies = speakReplies;
        other.endpoint = endpoint;
        other.fallbackEndpoint = fallbackEndpoint;
        other.model = model;
        other.apiKey = apiKey;
        other.temperature = temperature;
        other.maxTokens = maxTokens;
        other.historyTurns = historyTurns;
        other.memoryEnabled = memoryEnabled;
        other.thinking = thinking;
        other.ollamaNative = ollamaNative;
        other.streaming = streaming;
        other.contextSize = contextSize;
        other.imageServer = imageServer;
        other.imageModel = imageModel;
        other.searchServer = searchServer;
        return other;
    }

    /**
     * Ramene chaque champ dans un domaine utilisable, sans jamais rejeter une saisie :
     * un reglage absurde degrade l'experience, il ne doit pas empecher l'application de repondre.
     */
    public Persona normalized() {
        Persona out = copy();
        out.name = trimOr(out.name, "Compagnon");
        out.avatarUri = out.avatarUri == null ? "" : out.avatarUri.trim();
        out.character = trimOr(out.character, "Tu es une compagne numerique bienveillante.");
        out.aboutUser = out.aboutUser == null ? "" : out.aboutUser.trim();
        out.greeting = out.greeting == null ? "" : out.greeting.trim();
        out.voiceLanguage = trimOr(out.voiceLanguage, "fr-FR");
        out.voicePitch = clamp(out.voicePitch, 0.5f, 2.0f);
        out.voiceSpeed = clamp(out.voiceSpeed, 0.5f, 2.0f);
        out.endpoint = trimOr(out.endpoint, DEFAULT_ENDPOINT);
        out.fallbackEndpoint = out.fallbackEndpoint == null ? "" : out.fallbackEndpoint.trim();
        out.model = trimOr(out.model, DEFAULT_MODEL);
        out.apiKey = out.apiKey == null ? "" : out.apiKey.trim();
        out.temperature = clamp(out.temperature, 0.0f, 2.0f);
        out.maxTokens = (int) clamp(out.maxTokens, 64, 4096);
        out.contextSize = (int) clamp(out.contextSize, 512, 131072);
        out.historyTurns = (int) clamp(out.historyTurns, 2, 60);
        return out;
    }

    /**
     * Reprend l'identite du personnage et remet les reglages techniques a leurs valeurs
     * du jour : adresse, secours, modele, contexte, longueur, protocole, flux, reflexion.
     */
    public static Persona migrated(Persona ancien) {
        Persona neuf = new Persona();
        if (ancien == null) {
            return neuf;
        }
        neuf.name = ancien.name;
        neuf.avatarUri = ancien.avatarUri;
        neuf.character = ancien.character;
        neuf.aboutUser = ancien.aboutUser;
        neuf.greeting = ancien.greeting;
        neuf.voiceLanguage = ancien.voiceLanguage;
        neuf.voicePitch = ancien.voicePitch;
        neuf.voiceSpeed = ancien.voiceSpeed;
        neuf.speakReplies = ancien.speakReplies;
        neuf.memoryEnabled = ancien.memoryEnabled;
        neuf.apiKey = ancien.apiKey;
        return neuf;
    }

    /** Representation plate pour SharedPreferences, et pour l'export ou l'import d'un personnage. */
    public Map<String, String> toMap() {
        Map<String, String> map = new LinkedHashMap<String, String>();
        map.put("name", name);
        map.put("avatarUri", avatarUri);
        map.put("character", character);
        map.put("aboutUser", aboutUser);
        map.put("greeting", greeting);
        map.put("voiceLanguage", voiceLanguage);
        map.put("voicePitch", String.valueOf(voicePitch));
        map.put("voiceSpeed", String.valueOf(voiceSpeed));
        map.put("speakReplies", String.valueOf(speakReplies));
        map.put("endpoint", endpoint);
        map.put("fallbackEndpoint", fallbackEndpoint);
        map.put("model", model);
        map.put("apiKey", apiKey);
        map.put("temperature", String.valueOf(temperature));
        map.put("maxTokens", String.valueOf(maxTokens));
        map.put("historyTurns", String.valueOf(historyTurns));
        map.put("memoryEnabled", String.valueOf(memoryEnabled));
        map.put("schema", String.valueOf(SCHEMA));
        map.put("thinking", String.valueOf(thinking));
        map.put("ollamaNative", String.valueOf(ollamaNative));
        map.put("streaming", String.valueOf(streaming));
        map.put("contextSize", String.valueOf(contextSize));
        map.put("imageServer", imageServer);
        map.put("imageModel", imageModel);
        map.put("searchServer", searchServer);
        return map;
    }

    /** Relecture tolerante : une cle absente ou illisible garde la valeur par defaut. */
    public static Persona fromMap(Map<String, String> map) {
        Persona p = new Persona();
        if (map == null) {
            return p;
        }
        p.name = text(map, "name", p.name);
        p.avatarUri = text(map, "avatarUri", p.avatarUri);
        p.character = text(map, "character", p.character);
        p.aboutUser = text(map, "aboutUser", p.aboutUser);
        p.greeting = text(map, "greeting", p.greeting);
        p.voiceLanguage = text(map, "voiceLanguage", p.voiceLanguage);
        p.voicePitch = decimal(map, "voicePitch", p.voicePitch);
        p.voiceSpeed = decimal(map, "voiceSpeed", p.voiceSpeed);
        p.speakReplies = flag(map, "speakReplies", p.speakReplies);
        p.endpoint = text(map, "endpoint", p.endpoint);
        p.fallbackEndpoint = text(map, "fallbackEndpoint", p.fallbackEndpoint);
        p.model = text(map, "model", p.model);
        p.apiKey = text(map, "apiKey", p.apiKey);
        p.temperature = decimal(map, "temperature", p.temperature);
        p.maxTokens = (int) decimal(map, "maxTokens", p.maxTokens);
        p.historyTurns = (int) decimal(map, "historyTurns", p.historyTurns);
        p.memoryEnabled = flag(map, "memoryEnabled", p.memoryEnabled);
        p.thinking = flag(map, "thinking", p.thinking);
        p.ollamaNative = flag(map, "ollamaNative", p.ollamaNative);
        p.streaming = flag(map, "streaming", p.streaming);
        p.contextSize = (int) decimal(map, "contextSize", p.contextSize);
        p.imageServer = text(map, "imageServer", p.imageServer);
        p.imageModel = text(map, "imageModel", p.imageModel);
        p.searchServer = text(map, "searchServer", p.searchServer);
        return p;
    }

    private static String text(Map<String, String> map, String key, String fallback) {
        String value = map.get(key);
        return value == null ? fallback : value;
    }

    private static float decimal(Map<String, String> map, String key, float fallback) {
        String value = map.get(key);
        if (value == null) {
            return fallback;
        }
        try {
            return Float.parseFloat(value.trim().replace(',', '.'));
        } catch (NumberFormatException bad) {
            return fallback;
        }
    }

    private static boolean flag(Map<String, String> map, String key, boolean fallback) {
        String value = map.get(key);
        if (value == null) {
            return fallback;
        }
        return "true".equalsIgnoreCase(value.trim()) || "1".equals(value.trim());
    }

    private static String trimOr(String value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? fallback : trimmed;
    }

    private static float clamp(float value, float low, float high) {
        if (Float.isNaN(value)) {
            return low;
        }
        return Math.max(low, Math.min(high, value));
    }
}
