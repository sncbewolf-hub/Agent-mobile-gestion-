package corp.bewolf.compagnon;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lecture et ecriture JSON minimales, sans dependance Android ni bibliotheque externe.
 * La chaine de construction de l'application n'utilise ni Gradle ni AndroidX : tout ce qui
 * doit etre teste sur un JVM de bureau reste ici, en Java pur.
 *
 * Objet JSON  -> LinkedHashMap<String,Object>
 * Tableau     -> ArrayList<Object>
 * Nombre      -> Double
 * Texte       -> String
 * true/false  -> Boolean
 * null        -> null
 */
public final class Json {

    private Json() {
    }

    /** Echappe une chaine et l'entoure de guillemets. */
    public static String quote(String raw) {
        if (raw == null) {
            return "null";
        }
        StringBuilder out = new StringBuilder(raw.length() + 16);
        out.append('"');
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '"':
                    out.append("\\\"");
                    break;
                case '\\':
                    out.append("\\\\");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                case '\b':
                    out.append("\\b");
                    break;
                case '\f':
                    out.append("\\f");
                    break;
                default:
                    if (c < 0x20 || c == 0x2028 || c == 0x2029) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
            }
        }
        out.append('"');
        return out.toString();
    }

    /** Analyse un document JSON complet. Retourne null si le texte est vide ou invalide. */
    public static Object parse(String text) {
        if (text == null) {
            return null;
        }
        try {
            Cursor cursor = new Cursor(text);
            cursor.skipSpace();
            Object value = cursor.value();
            cursor.skipSpace();
            return value;
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    /**
     * Suit un chemin du type {@code choices[0].message.content}.
     * Retourne null des qu'un maillon manque : aucune exception n'est levee sur une
     * reponse de serveur inattendue.
     */
    public static Object path(Object root, String path) {
        Object current = root;
        int i = 0;
        StringBuilder name = new StringBuilder();
        while (i <= path.length()) {
            char c = i < path.length() ? path.charAt(i) : '.';
            if (c == '.' || c == '[') {
                if (name.length() > 0) {
                    current = field(current, name.toString());
                    name.setLength(0);
                }
                if (c == '[') {
                    int close = path.indexOf(']', i);
                    if (close < 0) {
                        return null;
                    }
                    int index;
                    try {
                        index = Integer.parseInt(path.substring(i + 1, close).trim());
                    } catch (NumberFormatException bad) {
                        return null;
                    }
                    current = element(current, index);
                    i = close + 1;
                    continue;
                }
            } else {
                name.append(c);
            }
            i++;
        }
        return current;
    }

    /** Valeur de chemin convertie en texte, ou {@code fallback} si absente. */
    public static String stringAt(Object root, String path, String fallback) {
        Object value = path(root, path);
        if (value instanceof String) {
            return (String) value;
        }
        return value == null ? fallback : String.valueOf(value);
    }

    private static Object field(Object holder, String name) {
        if (holder instanceof Map) {
            return ((Map<?, ?>) holder).get(name);
        }
        return null;
    }

    private static Object element(Object holder, int index) {
        if (holder instanceof List) {
            List<?> list = (List<?>) holder;
            if (index >= 0 && index < list.size()) {
                return list.get(index);
            }
        }
        return null;
    }

    private static final class Cursor {
        private final String text;
        private int at;

        Cursor(String text) {
            this.text = text;
        }

        void skipSpace() {
            while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
                at++;
            }
        }

        Object value() {
            skipSpace();
            if (at >= text.length()) {
                throw new IllegalStateException("fin prematuree");
            }
            char c = text.charAt(at);
            switch (c) {
                case '{':
                    return object();
                case '[':
                    return array();
                case '"':
                    return string();
                case 't':
                    expect("true");
                    return Boolean.TRUE;
                case 'f':
                    expect("false");
                    return Boolean.FALSE;
                case 'n':
                    expect("null");
                    return null;
                default:
                    return number();
            }
        }

        private Map<String, Object> object() {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            at++;
            skipSpace();
            if (at < text.length() && text.charAt(at) == '}') {
                at++;
                return map;
            }
            while (true) {
                skipSpace();
                String key = string();
                skipSpace();
                require(':');
                map.put(key, value());
                skipSpace();
                char c = next();
                if (c == '}') {
                    return map;
                }
                if (c != ',') {
                    throw new IllegalStateException("virgule attendue");
                }
            }
        }

        private List<Object> array() {
            List<Object> list = new ArrayList<Object>();
            at++;
            skipSpace();
            if (at < text.length() && text.charAt(at) == ']') {
                at++;
                return list;
            }
            while (true) {
                list.add(value());
                skipSpace();
                char c = next();
                if (c == ']') {
                    return list;
                }
                if (c != ',') {
                    throw new IllegalStateException("virgule attendue");
                }
            }
        }

        private String string() {
            require('"');
            StringBuilder out = new StringBuilder();
            while (true) {
                char c = next();
                if (c == '"') {
                    return out.toString();
                }
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                char escaped = next();
                switch (escaped) {
                    case '"':
                        out.append('"');
                        break;
                    case '\\':
                        out.append('\\');
                        break;
                    case '/':
                        out.append('/');
                        break;
                    case 'b':
                        out.append('\b');
                        break;
                    case 'f':
                        out.append('\f');
                        break;
                    case 'n':
                        out.append('\n');
                        break;
                    case 'r':
                        out.append('\r');
                        break;
                    case 't':
                        out.append('\t');
                        break;
                    case 'u':
                        if (at + 4 > text.length()) {
                            throw new IllegalStateException("sequence unicode tronquee");
                        }
                        out.append((char) Integer.parseInt(text.substring(at, at + 4), 16));
                        at += 4;
                        break;
                    default:
                        throw new IllegalStateException("echappement inconnu");
                }
            }
        }

        private Double number() {
            int start = at;
            while (at < text.length() && "+-0123456789.eE".indexOf(text.charAt(at)) >= 0) {
                at++;
            }
            if (start == at) {
                throw new IllegalStateException("nombre attendu");
            }
            return Double.valueOf(Double.parseDouble(text.substring(start, at)));
        }

        private void expect(String word) {
            if (!text.startsWith(word, at)) {
                throw new IllegalStateException("litteral attendu : " + word);
            }
            at += word.length();
        }

        private void require(char expected) {
            if (next() != expected) {
                throw new IllegalStateException("caractere attendu : " + expected);
            }
        }

        private char next() {
            if (at >= text.length()) {
                throw new IllegalStateException("fin prematuree");
            }
            return text.charAt(at++);
        }
    }
}
