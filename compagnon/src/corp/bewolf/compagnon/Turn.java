package corp.bewolf.compagnon;

/** Un tour de conversation. {@code role} vaut "user" ou "assistant". */
public final class Turn {

    public static final String USER = "user";
    public static final String ASSISTANT = "assistant";

    public final long id;
    public final String role;
    public final String text;
    public final long at;

    public Turn(long id, String role, String text, long at) {
        this.id = id;
        this.role = ASSISTANT.equals(role) ? ASSISTANT : USER;
        this.text = text == null ? "" : text;
        this.at = at;
    }

    public Turn(String role, String text) {
        this(0L, role, text, System.currentTimeMillis());
    }

    public boolean fromUser() {
        return USER.equals(role);
    }
}
