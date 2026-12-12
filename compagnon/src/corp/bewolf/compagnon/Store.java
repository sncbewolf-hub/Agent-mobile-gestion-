package corp.bewolf.compagnon;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tout ce que l'application retient, sur le telephone et nulle part ailleurs :
 * le personnage (preferences), la conversation et les faits memorises (SQLite).
 * Aucun envoi vers le Hub ni vers un relais : cette application est une application
 * de loisir, separee de l'agent de gestion.
 */
public final class Store extends SQLiteOpenHelper {

    private static final String DB = "compagnon.db";
    private static final int VERSION = 2;
    private static final String PREFS = "personnage";
    /** Au-dela, les plus anciens tours sont effaces : la base reste petite et rapide. */
    private static final int MAX_TURNS = 600;

    private final Context context;

    public Store(Context context) {
        super(context.getApplicationContext(), DB, null, VERSION);
        this.context = context.getApplicationContext();
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE turns ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "role TEXT NOT NULL,"
                + "text TEXT NOT NULL,"
                + "at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX turns_at ON turns(at)");
        db.execSQL("CREATE TABLE facts ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "text TEXT NOT NULL,"
                + "key TEXT NOT NULL UNIQUE,"
                + "uses INTEGER NOT NULL DEFAULT 0,"
                + "at INTEGER NOT NULL)");
        creerSouvenirs(db);
    }

    /** Les souvenirs : ce qui reste d'une conversation une fois ses tours effaces. */
    private void creerSouvenirs(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS souvenirs ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "text TEXT NOT NULL,"
                + "jusqua INTEGER NOT NULL,"
                + "at INTEGER NOT NULL)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int from, int to) {
        // Les migrations s'ajoutent ici, par paliers, sans jamais detruire la conversation.
        if (from < 2) {
            creerSouvenirs(db);
            try {
                db.execSQL("ALTER TABLE facts ADD COLUMN uses INTEGER NOT NULL DEFAULT 0");
            } catch (Exception dejaLa) {
                // La colonne existe deja : rien a faire.
            }
        }
    }

    // --- personnage -------------------------------------------------------

    public Persona loadPersona() {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Map<String, String> map = new HashMap<String, String>();
        Map<String, ?> all = prefs.getAll();
        for (Map.Entry<String, ?> entry : all.entrySet()) {
            if (entry.getValue() != null) {
                map.put(entry.getKey(), String.valueOf(entry.getValue()));
            }
        }
        Persona lu = Persona.fromMap(map);
        int schema = 0;
        try {
            schema = Integer.parseInt(map.get("schema") == null ? "0" : map.get("schema"));
        } catch (NumberFormatException illisible) {
            schema = 0;
        }
        if (all.isEmpty()) {
            return lu;
        }
        if (schema < Persona.SCHEMA) {
            // Mise a jour depuis une version precedente : les reglages techniques
            // repartent de zero, le personnage est garde.
            Persona neuf = Persona.migrated(lu);
            savePersona(neuf);
            return neuf;
        }
        return lu;
    }

    public void savePersona(Persona persona) {
        SharedPreferences.Editor editor =
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        for (Map.Entry<String, String> entry : persona.toMap().entrySet()) {
            editor.putString(entry.getKey(), entry.getValue() == null ? "" : entry.getValue());
        }
        editor.apply();
    }

    // --- conversation -----------------------------------------------------

    /** Ajoute un tour et renvoie son identifiant. */
    public long addTurn(Turn turn) {
        ContentValues values = new ContentValues();
        values.put("role", turn.role);
        values.put("text", turn.text);
        values.put("at", turn.at);
        SQLiteDatabase db = getWritableDatabase();
        long id = db.insert("turns", null, values);
        db.execSQL("DELETE FROM turns WHERE id NOT IN "
                + "(SELECT id FROM turns ORDER BY id DESC LIMIT " + MAX_TURNS + ")");
        return id;
    }

    /** Les {@code limit} derniers tours, du plus ancien au plus recent. */
    public List<Turn> recentTurns(int limit) {
        List<Turn> out = new ArrayList<Turn>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT id, role, text, at FROM turns ORDER BY id DESC LIMIT ?",
                new String[]{String.valueOf(Math.max(1, limit))});
        try {
            while (cursor.moveToNext()) {
                out.add(new Turn(cursor.getLong(0), cursor.getString(1),
                        cursor.getString(2), cursor.getLong(3)));
            }
        } finally {
            cursor.close();
        }
        Collections.reverse(out);
        return out;
    }

    public void clearConversation() {
        getWritableDatabase().execSQL("DELETE FROM turns");
    }

    // --- memoire ----------------------------------------------------------

    /** Retient un fait. Un fait deja connu, a la casse et aux espaces pres, n'est pas duplique. */
    public void addFact(String fact) {
        if (fact == null || fact.trim().isEmpty()) {
            return;
        }
        String text = fact.trim();
        ContentValues values = new ContentValues();
        values.put("text", text);
        values.put("key", text.toLowerCase().replaceAll("\\s+", " "));
        values.put("uses", Integer.valueOf(0));
        values.put("at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("facts", null, values,
                SQLiteDatabase.CONFLICT_IGNORE);
    }

    /** Les faits les plus recents, du plus ancien au plus recent. */
    /**
     * Les echanges passes qui parlent de ces mots, les plus recents d'abord.
     * Sert a remettre sous les yeux du personnage ce qui a ete dit il y a longtemps,
     * bien au-dela de la fenetre de conversation.
     */
    public List<Turn> turnsLike(List<String> motsCles, int limite) {
        List<Turn> out = new ArrayList<Turn>();
        if (motsCles == null || motsCles.isEmpty()) {
            return out;
        }
        StringBuilder ou = new StringBuilder();
        List<String> valeurs = new ArrayList<String>();
        int combien = Math.min(motsCles.size(), 6);
        for (int i = 0; i < combien; i++) {
            if (ou.length() > 0) {
                ou.append(" OR ");
            }
            ou.append("text LIKE ?");
            valeurs.add("%" + motsCles.get(i) + "%");
        }
        valeurs.add(String.valueOf(Math.max(1, limite)));
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT id, role, text, at FROM turns WHERE " + ou
                        + " ORDER BY id DESC LIMIT ?",
                valeurs.toArray(new String[valeurs.size()]));
        try {
            while (cursor.moveToNext()) {
                out.add(new Turn(cursor.getLong(0), cursor.getString(1),
                        cursor.getString(2), cursor.getLong(3)));
            }
        } finally {
            cursor.close();
        }
        Collections.reverse(out);
        return out;
    }

    /** Range un souvenir : ce qui reste d'une tranche de conversation. */
    public void addSouvenir(String texte, long jusqua) {
        if (texte == null || texte.trim().isEmpty()) {
            return;
        }
        ContentValues valeurs = new ContentValues();
        valeurs.put("text", texte.trim());
        valeurs.put("jusqua", Long.valueOf(jusqua));
        valeurs.put("at", Long.valueOf(System.currentTimeMillis()));
        getWritableDatabase().insert("souvenirs", null, valeurs);
    }

    /** Les derniers souvenirs, du plus ancien au plus recent. */
    public List<String> souvenirs(int limite) {
        List<String> out = new ArrayList<String>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT text FROM souvenirs ORDER BY id DESC LIMIT ?",
                new String[]{String.valueOf(Math.max(1, limite))});
        try {
            while (cursor.moveToNext()) {
                out.add(cursor.getString(0));
            }
        } finally {
            cursor.close();
        }
        Collections.reverse(out);
        return out;
    }

    /** Identifiant du dernier tour deja resume, 0 si aucun resume n'a ete fait. */
    public long dernierTourResume() {
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT MAX(jusqua) FROM souvenirs", null);
        try {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0L;
        } finally {
            cursor.close();
        }
    }

    /** Les tours compris entre deux identifiants, pour en tirer un souvenir. */
    public List<Turn> turnsApres(long apresId, int limite) {
        List<Turn> out = new ArrayList<Turn>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT id, role, text, at FROM turns WHERE id > ? ORDER BY id ASC LIMIT ?",
                new String[]{String.valueOf(apresId), String.valueOf(Math.max(1, limite))});
        try {
            while (cursor.moveToNext()) {
                out.add(new Turn(cursor.getLong(0), cursor.getString(1),
                        cursor.getString(2), cursor.getLong(3)));
            }
        } finally {
            cursor.close();
        }
        return out;
    }

    /** Marque un fait comme utile : il remontera devant les autres. */
    public void factUsed(String texte) {
        if (texte == null || texte.trim().isEmpty()) {
            return;
        }
        getWritableDatabase().execSQL(
                "UPDATE facts SET uses = uses + 1 WHERE key = ?",
                new Object[]{texte.trim().toLowerCase().replaceAll("\\s+", " ")});
    }

    public List<String> facts(int limit) {
        List<String> out = new ArrayList<String>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT text FROM facts ORDER BY uses DESC, id DESC LIMIT ?",
                new String[]{String.valueOf(Math.max(1, limit))});
        try {
            while (cursor.moveToNext()) {
                out.add(cursor.getString(0));
            }
        } finally {
            cursor.close();
        }
        Collections.reverse(out);
        return out;
    }

    public int factCount() {
        Cursor cursor = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM facts", null);
        try {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } finally {
            cursor.close();
        }
    }

    public void clearFacts() {
        getWritableDatabase().execSQL("DELETE FROM facts");
    }
}
