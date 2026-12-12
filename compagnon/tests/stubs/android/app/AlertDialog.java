package android.app;

/** Stub de compilation : juste ce que Compagnon utilise. */
public class AlertDialog {
    public static class Builder {
        public Builder(android.content.Context contexte) { }
        public Builder setTitle(CharSequence titre) { return this; }
        public Builder setMessage(CharSequence message) { return this; }
        public Builder setPositiveButton(CharSequence texte,
                android.content.DialogInterface.OnClickListener ecouteur) { return this; }
        public Builder setNegativeButton(CharSequence texte,
                android.content.DialogInterface.OnClickListener ecouteur) { return this; }
        public AlertDialog show() { return null; }
    }
}
