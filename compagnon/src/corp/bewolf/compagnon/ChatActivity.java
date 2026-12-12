package corp.bewolf.compagnon;

import android.Manifest;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.graphics.drawable.ColorDrawable;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Ecran unique de conversation : l'avatar, les bulles, le clavier et le micro. */
public final class ChatActivity extends Activity {

    private static final int ASK_MIC = 41;
    private static final int CHOISIR_PHOTO = 42;
    /** Cote maximal envoye au modele : au-dela, l'image coute cher sans rien apporter. */
    private static final int COTE_MAX_PHOTO = 1024;

    /** Photo choisie et pas encore partie, en base64 JPEG. */
    private String photoEnAttente;

    private Store store;
    private Voice voice;
    private BrainCall brain;
    private PaintCall painter;
    private Persona persona;

    private ImageView avatar;
    private TextView nameLabel;
    private TextView status;
    private LinearLayout bubbles;
    private ScrollView scroll;
    private EditText input;
    private Button send;
    private ImageButton mic;

    private boolean waiting;
    /** Bulle en cours d'ecriture pendant un flux, et ce qui en a deja ete prononce. */
    private TextView bulleEnCours;
    private int diteJusqua;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // Ceinture et bretelles : le theme declare deja une fenetre opaque, mais un
        // fond non peint laisse voir l'ecran precedent. Ces deux lignes l'imposent au
        // niveau de la fenetre elle-meme, quel que soit le theme effectivement applique.
        getWindow().setBackgroundDrawable(new ColorDrawable(0xFF05050A));
        getWindow().setFormat(PixelFormat.OPAQUE);
        setContentView(R.layout.activity_chat);

        store = new Store(this);
        voice = new Voice(this);
        brain = new BrainCall();
        painter = new PaintCall();
        persona = store.loadPersona();

        avatar = (ImageView) findViewById(R.id.avatar);
        nameLabel = (TextView) findViewById(R.id.name);
        status = (TextView) findViewById(R.id.status);
        bubbles = (LinearLayout) findViewById(R.id.bubbles);
        scroll = (ScrollView) findViewById(R.id.scroll);
        input = (EditText) findViewById(R.id.input);
        send = (Button) findViewById(R.id.send);
        mic = (ImageButton) findViewById(R.id.mic);

        findViewById(R.id.settings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                voice.stopSpeaking();
                startActivity(new Intent(ChatActivity.this, PersonaActivity.class));
            }
        });
        send.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                submit(input.getText().toString());
            }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView view, int actionId, android.view.KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    submit(input.getText().toString());
                    return true;
                }
                return false;
            }
        });
        View boutonPhoto = findViewById(R.id.photo);
        boutonPhoto.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                choisirPhoto();
            }
        });
        findViewById(R.id.dessiner).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                dessiner(input.getText().toString());
            }
        });
        mic.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                startDictation();
            }
        });
        avatar.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                voice.stopSpeaking();
            }
        });

        restoreConversation();
        condenserSiBesoin();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Le personnage a pu etre modifie dans l'autre ecran : nom, avatar et voix suivent.
        persona = store.loadPersona();
        applyPersona();
    }

    @Override
    protected void onPause() {
        super.onPause();
        voice.stopSpeaking();
        voice.cancelListening();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        voice.release();
        brain.shutdown();
        store.close();
    }

    private void applyPersona() {
        Persona p = persona.normalized();
        nameLabel.setText(p.name);
        voice.apply(p);
        if (p.avatarUri.isEmpty()) {
            avatar.setImageResource(R.drawable.avatar_nova);
            return;
        }
        try {
            avatar.setImageURI(Uri.parse(p.avatarUri));
            if (avatar.getDrawable() == null) {
                avatar.setImageResource(R.drawable.avatar_nova);
            }
        } catch (Exception unreadable) {
            avatar.setImageResource(R.drawable.avatar_nova);
        }
    }

    private void restoreConversation() {
        List<Turn> history = store.recentTurns(60);
        for (int i = 0; i < history.size(); i++) {
            addBubble(history.get(i).fromUser(), history.get(i).text);
        }
        if (history.isEmpty()) {
            String greeting = persona.normalized().greeting;
            if (!greeting.isEmpty()) {
                addBubble(false, greeting);
            }
        }
        scrollDown();
    }

    private void submit(String rawText) {
        final String photo = photoEnAttente;
        String saisi = rawText == null ? "" : rawText.trim();
        if ((saisi.isEmpty() && photo == null) || waiting) {
            return;
        }
        // « Dessine-moi un chat » va au generateur, pas au cerveau : sans cela le modele
        // repond par des mots a une demande d'image, ce qui n'aide personne.
        if (photo == null) {
            String dessin = Painter.demandeDeDessin(saisi);
            if (dessin != null) {
                dessiner(dessin);
                return;
            }
            String aChercher = Painter.demandeDeRecherche(saisi);
            if (aChercher != null) {
                seRenseigner(saisi, aChercher);
                return;
            }
        }
        // Une photo seule part quand meme : le modele recoit une consigne par defaut.
        final String text = saisi.isEmpty() ? Brain.LEGENDE_PHOTO : saisi;
        photoEnAttente = null;
        status.setVisibility(View.GONE);
        input.setText("");
        hideKeyboard();
        voice.stopSpeaking();
        addBubble(true, photo == null ? text : text + "\n[photo]");
        store.addTurn(new Turn(Turn.USER, text));
        scrollDown();
        setWaiting(true);

        List<Turn> history = store.recentTurns(persona.normalized().historyTurns + 4);
        // Le tour qui vient d'etre enregistre est deja dans l'historique :
        // il est retire ici pour ne pas etre envoye deux fois.
        List<Turn> previous = new ArrayList<Turn>(history);
        if (!previous.isEmpty()) {
            previous.remove(previous.size() - 1);
        }
        bulleEnCours = null;
        diteJusqua = 0;
        // Ce que le personnage retrouve de loin : les souvenirs de vos conversations,
        // et les echanges anciens qui parlent de ce dont il est question maintenant.
        List<String> cles = Memoire.motsCles(text);
        String rappels = Memoire.rappels(retrouverLoin(cles, previous));
        List<String> faits = store.facts(40);
        for (int i = 0; i < faits.size(); i++) {
            if (Memoire.pertinence(faits.get(i), cles) > 0) {
                store.factUsed(faits.get(i));
            }
        }
        brain.ask(persona, faits, previous, text, photo, store.souvenirs(12), rappels,
                new BrainCall.Listener() {
            @Override
            public void onChunk(String partiel) {
                if (partiel == null || partiel.isEmpty()) {
                    return;
                }
                if (bulleEnCours == null) {
                    bulleEnCours = addBubble(false, partiel);
                    status.setVisibility(View.GONE);
                } else {
                    bulleEnCours.setText(partiel);
                }
                scrollDown();
                if (persona.normalized().speakReplies) {
                    direLesPhrasesPretes(partiel);
                }
            }

            @Override
            public void onReply(String reply, List<String> memos) {
                setWaiting(false);
                if (bulleEnCours != null) {
                    bulleEnCours.setText(reply);
                } else {
                    addBubble(false, reply);
                }
                store.addTurn(new Turn(Turn.ASSISTANT, reply));
                for (int i = 0; i < memos.size(); i++) {
                    store.addFact(memos.get(i));
                }
                scrollDown();
                if (persona.normalized().speakReplies) {
                    if (diteJusqua == 0) {
                        voice.speak(reply);
                    } else if (diteJusqua < reply.length()) {
                        voice.speakMore(reply.substring(diteJusqua));
                    }
                }
                bulleEnCours = null;
                diteJusqua = 0;
            }

            @Override
            public void onFailure(String message) {
                setWaiting(false);
                bulleEnCours = null;
                diteJusqua = 0;
                status.setText(message);
                status.setVisibility(View.VISIBLE);
            }
        });
    }

    /**
     * Dit les phrases terminees des qu'elles arrivent, sans attendre la fin de la reponse.
     * Rien n'est prononce deux fois : seul ce qui suit {@code diteJusqua} part a la voix.
     */
    private void direLesPhrasesPretes(String partiel) {
        while (diteJusqua < partiel.length()) {
            String reste = partiel.substring(diteJusqua);
            String phrase = Brain.phraseComplete(reste);
            if (phrase == null) {
                return;
            }
            int longueur = reste.indexOf(phrase) + phrase.length();
            if (longueur <= 0) {
                return;
            }
            if (!phrase.isEmpty()) {
                if (diteJusqua == 0) {
                    voice.speak(phrase);
                } else {
                    voice.speakMore(phrase);
                }
            }
            diteJusqua += longueur;
        }
    }

    private void startDictation() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, ASK_MIC);
            return;
        }
        if (voice.listening()) {
            voice.cancelListening();
            status.setVisibility(View.GONE);
            return;
        }
        status.setText("J'ecoute...");
        status.setVisibility(View.VISIBLE);
        voice.listen(new Voice.Heard() {
            @Override
            public void onText(String text) {
                status.setVisibility(View.GONE);
                submit(text);
            }

            @Override
            public void onFailure(String message) {
                status.setText(message);
                status.setVisibility(View.VISIBLE);
            }
        });
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != ASK_MIC) {
            return;
        }
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            startDictation();
        } else {
            Toast.makeText(this, "Sans micro, la conversation reste au clavier.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void setWaiting(boolean busy) {
        waiting = busy;
        send.setEnabled(!busy);
        if (busy) {
            status.setText(persona.normalized().name + " reflechit...");
            status.setVisibility(View.VISIBLE);
        } else {
            status.setVisibility(View.GONE);
        }
    }

    /** Ouvre la galerie pour joindre une photo au prochain message. */
    private void choisirPhoto() {
        if (waiting) {
            return;
        }
        Intent choix = new Intent(Intent.ACTION_GET_CONTENT);
        choix.setType("image/*");
        choix.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(choix, CHOISIR_PHOTO);
        } catch (Exception absente) {
            Toast.makeText(this, "Aucune application de photos.", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requete, int resultat, Intent donnees) {
        super.onActivityResult(requete, resultat, donnees);
        if (requete != CHOISIR_PHOTO) {
            return;
        }
        if (resultat != RESULT_OK) {
            // Retour sans choix : rien a dire, mais rien ne doit rester en attente.
            return;
        }
        Uri image = donnees == null ? null : donnees.getData();
        if (image == null && donnees != null && donnees.getClipData() != null
                && donnees.getClipData().getItemCount() > 0) {
            // Certains selecteurs rendent la photo dans le presse-papier de l'intent.
            image = donnees.getClipData().getItemAt(0).getUri();
        }
        if (image == null) {
            dire("Aucune photo n'est revenue du selecteur.");
            return;
        }
        String encodee = lirePhoto(image);
        if (encodee == null) {
            dire("Photo illisible : " + (dernierEchecPhoto == null
                    ? "format non reconnu." : dernierEchecPhoto));
            return;
        }
        photoEnAttente = encodee;
        dire("Photo prete (" + (encodee.length() / 1024) + " ko). Ecris un mot ou appuie sur Envoyer.");
    }

    /**
     * Va se renseigner sur le web, puis repond avec ce qu'elle a lu.
     * La matiere ramenee n'est pas montree : elle sert de contexte au cerveau, qui en
     * fait une reponse dans ses mots. Les adresses lues sont citees discretement.
     */
    private void seRenseigner(final String messageEntier, final String sujet) {
        input.setText("");
        hideKeyboard();
        voice.stopSpeaking();
        addBubble(true, messageEntier);
        store.addTurn(new Turn(Turn.USER, messageEntier));
        scrollDown();
        setWaiting(true);
        status.setText("Elle se renseigne...");
        status.setVisibility(View.VISIBLE);
        painter.search(persona, sujet, new PaintCall.SearchListener() {
            @Override
            public void onMatiere(String matiere, List<String> sources) {
                status.setText("Elle lit ce qu'elle a trouve...");
                repondreAvec(messageEntier, sujet, matiere, sources);
            }

            @Override
            public void onFailure(String message) {
                // Faute de pages, elle repond de sa propre tete plutot que de ne rien dire.
                status.setText(message + " Elle repond de memoire.");
                repondreAvec(messageEntier, sujet, "", new ArrayList<String>());
            }
        });
    }

    /** Pose la question au cerveau, avec ce qui a ete lu sur le web en appui. */
    private void repondreAvec(String question, String sujet, String matiere,
                              final List<String> sources) {
        List<Turn> history = store.recentTurns(persona.normalized().historyTurns + 4);
        List<Turn> previous = new ArrayList<Turn>(history);
        if (!previous.isEmpty()) {
            previous.remove(previous.size() - 1);
        }
        String demande = question;
        if (!matiere.trim().isEmpty()) {
            String extrait = matiere.length() > 4000 ? matiere.substring(0, 4000) : matiere;
            demande = "Voici ce que tu viens de lire sur " + sujet + " :\n" + extrait
                    + "\n\nReponds a « " + question + " » avec ca, dans tes mots, sans citer de site.";
        }
        bulleEnCours = null;
        diteJusqua = 0;
        brain.ask(persona, store.facts(40), previous, demande, null,
                store.souvenirs(12), "", new BrainCall.Listener() {
            @Override
            public void onChunk(String partiel) {
                if (partiel == null || partiel.isEmpty()) {
                    return;
                }
                if (bulleEnCours == null) {
                    bulleEnCours = addBubble(false, partiel);
                    status.setVisibility(View.GONE);
                } else {
                    bulleEnCours.setText(partiel);
                }
                scrollDown();
            }

            @Override
            public void onReply(String reply, List<String> memos) {
                setWaiting(false);
                if (bulleEnCours != null) {
                    bulleEnCours.setText(reply);
                } else {
                    addBubble(false, reply);
                }
                store.addTurn(new Turn(Turn.ASSISTANT, reply));
                for (int i = 0; i < memos.size(); i++) {
                    store.addFact(memos.get(i));
                }
                if (!sources.isEmpty()) {
                    dire("Lu sur " + sources.size() + " page(s) : " + sources.get(0));
                }
                scrollDown();
                bulleEnCours = null;
                if (persona.normalized().speakReplies) {
                    voice.speak(reply);
                }
            }

            @Override
            public void onFailure(String message) {
                setWaiting(false);
                bulleEnCours = null;
                dire(message);
            }
        });
    }

    /** Demande confirmation, puis installe l'image dessinee comme fond du personnage. */
    private void proposerCommeFond(final Uri image) {
        if (image == null) {
            dire("Cette image n'a pas ete rangee : impossible de la garder en fond.");
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle("Mettre en fond ?")
                .setMessage("Cette image remplacera l'arriere-plan de la conversation.")
                .setNegativeButton("Non", null)
                .setPositiveButton("Oui", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialogue, int bouton) {
                        Persona modifie = store.loadPersona().copy();
                        modifie.avatarUri = image.toString();
                        store.savePersona(modifie);
                        persona = modifie;
                        applyPersona();
                        dire("Fond change.");
                    }
                })
                .show();
    }

    /** Au-dela, une tranche de conversation merite d'etre condensee en souvenir. */
    private static final int TOURS_PAR_SOUVENIR = 30;

    /**
     * Condense en souvenir ce qui n'a pas encore ete resume, quand il y en a assez.
     * Se fait en arriere-plan, sans rien montrer : c'est l'affaire du personnage, pas
     * celle de l'utilisateur. Rien n'est tente tant qu'une tranche entiere n'est pas la,
     * pour ne pas resumer trois phrases.
     */
    private void condenserSiBesoin() {
        final long depuis = store.dernierTourResume();
        final List<Turn> tranche = store.turnsApres(depuis, TOURS_PAR_SOUVENIR);
        if (tranche.size() < TOURS_PAR_SOUVENIR) {
            return;
        }
        StringBuilder texte = new StringBuilder();
        final long jusqua = tranche.get(tranche.size() - 1).id;
        for (int i = 0; i < tranche.size(); i++) {
            Turn tour = tranche.get(i);
            if (tour.text == null || tour.text.trim().isEmpty()) {
                continue;
            }
            texte.append(tour.fromUser() ? "Lui : " : "Toi : ")
                 .append(tour.text.trim()).append("\n");
        }
        if (texte.length() == 0) {
            return;
        }
        brain.toSouvenir(persona, texte.toString(), new BrainCall.ResumeListener() {
            @Override
            public void onResume(String souvenir) {
                store.addSouvenir(souvenir, jusqua);
            }

            @Override
            public void onGiveUp() {
                // Tant pis : la tranche restera a resumer, on reessaiera plus tard.
            }
        });
    }

    /**
     * Les echanges anciens qui parlent du sujet, hors de ceux deja envoyes.
     * On en garde peu : trois suffisent a reveiller un souvenir, davantage noierait
     * la consigne et couterait de la fenetre de contexte.
     */
    private List<Turn> retrouverLoin(List<String> cles, List<Turn> dejaEnvoyes) {
        List<Turn> retenus = new ArrayList<Turn>();
        if (cles.isEmpty()) {
            return retenus;
        }
        long plusAncienEnvoye = Long.MAX_VALUE;
        for (int i = 0; i < dejaEnvoyes.size(); i++) {
            plusAncienEnvoye = Math.min(plusAncienEnvoye, dejaEnvoyes.get(i).id);
        }
        List<Turn> candidats = store.turnsLike(cles, 40);
        int meilleurScore = 0;
        for (int i = 0; i < candidats.size(); i++) {
            Turn tour = candidats.get(i);
            if (tour.id >= plusAncienEnvoye) {
                continue;
            }
            int score = Memoire.pertinence(tour.text, cles);
            if (score > meilleurScore) {
                meilleurScore = score;
            }
        }
        if (meilleurScore == 0) {
            return retenus;
        }
        for (int i = 0; i < candidats.size() && retenus.size() < 3; i++) {
            Turn tour = candidats.get(i);
            if (tour.id < plusAncienEnvoye && Memoire.pertinence(tour.text, cles) >= meilleurScore) {
                retenus.add(tour);
            }
        }
        return retenus;
    }

    /** Message visible et qui reste, plutot qu'un Toast qui passe inapercu. */
    private void dire(String message) {
        status.setText(message);
        status.setVisibility(View.VISIBLE);
    }

    /** Raison du dernier echec de lecture de photo, pour pouvoir l'afficher. */
    private String dernierEchecPhoto;

    /**
     * Lit la photo, la reduit sous {@link #COTE_MAX_PHOTO} et la rend en JPEG base64.
     * La reduction se fait en deux temps : d'abord les dimensions seules, pour ne jamais
     * charger en memoire une image de telephone en pleine resolution.
     */
    private String lirePhoto(Uri image) {
        try {
            BitmapFactory.Options mesure = new BitmapFactory.Options();
            mesure.inJustDecodeBounds = true;
            InputStream premier = getContentResolver().openInputStream(image);
            if (premier == null) {
                return null;
            }
            try {
                BitmapFactory.decodeStream(premier, null, mesure);
            } finally {
                premier.close();
            }
            BitmapFactory.Options lecture = new BitmapFactory.Options();
            lecture.inSampleSize = Brain.echellePhoto(mesure.outWidth, mesure.outHeight, COTE_MAX_PHOTO);
            InputStream second = getContentResolver().openInputStream(image);
            if (second == null) {
                return null;
            }
            Bitmap bitmap;
            try {
                bitmap = BitmapFactory.decodeStream(second, null, lecture);
            } finally {
                second.close();
            }
            if (bitmap == null) {
                // Les photos du Pixel sont en HEIC : le decodeur moderne les ouvre quand
                // l'ancien echoue.
                bitmap = lireAutrement(image);
            }
            if (bitmap == null) {
                dernierEchecPhoto = "le telephone n'a pas su ouvrir ce fichier.";
                return null;
            }
            ByteArrayOutputStream tampon = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, tampon);
            bitmap.recycle();
            return Base64.encodeToString(tampon.toByteArray(), Base64.NO_WRAP);
        } catch (Exception echec) {
            String detail = echec.getMessage();
            dernierEchecPhoto = detail == null ? echec.getClass().getSimpleName() : detail;
            return null;
        } catch (OutOfMemoryError plusDePlace) {
            dernierEchecPhoto = "image trop lourde pour la memoire.";
            return null;
        }
    }

    /** Deuxieme chance de lecture, par le decodeur d'images recent d'Android. */
    private Bitmap lireAutrement(Uri image) {
        try {
            android.graphics.ImageDecoder.Source source =
                    android.graphics.ImageDecoder.createSource(getContentResolver(), image);
            return android.graphics.ImageDecoder.decodeBitmap(source,
                    new android.graphics.ImageDecoder.OnHeaderDecodedListener() {
                        @Override
                        public void onHeaderDecoded(android.graphics.ImageDecoder decodeur,
                                android.graphics.ImageDecoder.ImageInfo info,
                                android.graphics.ImageDecoder.Source src) {
                            decodeur.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                            int cote = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                            if (cote > COTE_MAX_PHOTO) {
                                int diviseur = Brain.echellePhoto(info.getSize().getWidth(),
                                        info.getSize().getHeight(), COTE_MAX_PHOTO);
                                decodeur.setTargetSize(
                                        Math.max(1, info.getSize().getWidth() / diviseur),
                                        Math.max(1, info.getSize().getHeight() / diviseur));
                            }
                        }
                    });
        } catch (Exception echec) {
            return null;
        } catch (OutOfMemoryError plusDePlace) {
            return null;
        }
    }

    private TextView addBubble(boolean fromUser, String text) {
        if (TextUtils.isEmpty(text)) {
            return null;
        }
        TextView bubble = new TextView(this);
        bubble.setText(text);
        bubble.setTextSize(16f);
        bubble.setTextColor(0xFFF2F2F7);
        bubble.setBackgroundResource(fromUser ? R.drawable.bulle_moi : R.drawable.bulle_elle);
        bubble.setPadding(dp(14), dp(10), dp(14), dp(10));
        if (!fromUser) {
            bubble.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.gravity = fromUser ? Gravity.END : Gravity.START;
        params.topMargin = dp(6);
        params.leftMargin = fromUser ? dp(48) : 0;
        params.rightMargin = fromUser ? 0 : dp(48);
        bubble.setLayoutParams(params);
        bubbles.addView(bubble);
        return bubble;
    }

    /**
     * Range l'image dans les photos du telephone, pour qu'elle survive a la fermeture de
     * l'application. Rend le nom de l'album, ou null si l'enregistrement n'a pas pu se faire.
     */
    private Uri enregistrerDansLaGalerie(Bitmap image) {
        try {
            android.content.ContentValues champs = new android.content.ContentValues();
            String nom = "compagnon_" + System.currentTimeMillis() + ".jpg";
            champs.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, nom);
            champs.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            champs.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                    android.os.Environment.DIRECTORY_PICTURES + "/Compagnon");
            Uri destination = getContentResolver().insert(
                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, champs);
            if (destination == null) {
                return null;
            }
            java.io.OutputStream sortie = getContentResolver().openOutputStream(destination);
            if (sortie == null) {
                return null;
            }
            try {
                image.compress(Bitmap.CompressFormat.JPEG, 95, sortie);
            } finally {
                sortie.close();
            }
            return destination;
        } catch (Exception echec) {
            return null;
        }
    }

    /** Ajoute une image dans le fil, du cote du personnage, a la largeur d'une bulle. */
    /** Adresse de la derniere image dessinee, pour pouvoir la proposer comme fond. */
    private Uri derniereImage;

    private void addImageBubble(Bitmap image) {
        final Uri source = derniereImage;
        ImageView vue = new ImageView(this);
        vue.setImageBitmap(image);
        vue.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                proposerCommeFond(source);
            }
        });
        vue.setAdjustViewBounds(true);
        vue.setBackgroundResource(R.drawable.bulle_elle);
        vue.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.START;
        params.topMargin = dp(6);
        params.rightMargin = dp(48);
        vue.setLayoutParams(params);
        bubbles.addView(vue);
    }

    /**
     * Demande un dessin au generateur, a partir de ce qui est ecrit dans le champ.
     * Le texte reste visible comme une demande de l'utilisateur, l'image arrive apres.
     */
    private void dessiner(String texte) {
        if (waiting) {
            return;
        }
        final String demandeBrute = texte == null ? "" : texte.trim();
        String demande = demandeBrute;
        if (demande.isEmpty()) {
            Toast.makeText(this, "Ecris d'abord ce qu'elle doit dessiner.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        input.setText("");
        hideKeyboard();
        addBubble(true, "Dessine : " + demande);
        scrollDown();
        waiting = true;
        send.setEnabled(false);
        status.setText("Elle cherche les mots...");
        status.setVisibility(View.VISIBLE);
        // Les modeles de dessin ne comprennent que des mots-cles anglais : le cerveau
        // traduit d'abord. S'il ne repond pas, la demande part telle quelle.
        brain.toTags(persona, demande, new BrainCall.TagsListener() {
            @Override
            public void onTags(String tags) {
                lancerLeDessin(tags);
            }

            @Override
            public void onGiveUp() {
                lancerLeDessin(demandeBrute);
            }
        });
    }

    /** Envoie reellement la demande au generateur, une fois les mots-cles prets. */
    private void lancerLeDessin(String demande) {
        status.setText("Elle dessine...");
        painter.draw(persona, demande, new PaintCall.Listener() {
            @Override
            public void onProgress(int secondes) {
                status.setText("Elle dessine... " + secondes + " s");
            }

            @Override
            public void onImage(Bitmap image) {
                waiting = false;
                send.setEnabled(true);
                addImageBubble(image);
                scrollDown();
                Uri rangee = enregistrerDansLaGalerie(image);
                derniereImage = rangee;
                if (rangee == null) {
                    status.setVisibility(View.GONE);
                } else {
                    dire("Rangee dans Images/Compagnon. Touche l'image pour la mettre en fond.");
                }
            }

            @Override
            public void onFailure(String message) {
                waiting = false;
                send.setEnabled(true);
                status.setText(message);
                status.setVisibility(View.VISIBLE);
            }
        });
    }

    private void scrollDown() {
        scroll.post(new Runnable() {
            @Override
            public void run() {
                scroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private void hideKeyboard() {
        InputMethodManager manager =
                (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(input.getWindowToken(), 0);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
