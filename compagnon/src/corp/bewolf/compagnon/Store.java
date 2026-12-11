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
    private static final int VERSION = 1;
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
                + "at INTEGER NOT NULL)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int from, int to) {
        // Une seule version a ce jour. Les migrations futures s'ajoutent ici, par paliers,
        // sans jamais detruire la conversation existante.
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
        values.put("at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("facts", null, values,
                SQLiteDatabase.CONFLICT_IGNORE);
    }

    /** Les faits les plus recents, du plus ancien au plus recent. */
    public List<String> facts(int limit) {
        List<String> out = new ArrayList<String>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT text FROM facts ORDER BY id DESC LIMIT ?",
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
