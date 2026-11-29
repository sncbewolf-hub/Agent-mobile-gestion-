import corp.bewolf.atlasmobile.WatchLogic;

/**
 * Desktop JVM test of the detection logic. Run before every build: it needs no Android,
 * no device and no network. Failure stops the build.
 */
public final class WatchLogicTest {
    static int checks = 0, failures = 0;

    static void check(String name, boolean condition) {
        checks++;
        if (!condition) { failures++; System.out.println("FAIL  " + name); }
        else System.out.println("ok    " + name);
    }
    static void equal(String name, Object expected, Object actual) {
        check(name + " [attendu=" + expected + " obtenu=" + actual + "]",
            expected == null ? actual == null : expected.equals(actual));
    }

    public static void main(String[] args) {
        // 1. Classification: the package family wins, the missing Android category no longer hides a mail.
        equal("gmail sans categorie => email", WatchLogic.EMAIL,
            WatchLogic.kind("com.google.android.gm", null, false));
        equal("gmail categorie absurde => email", WatchLogic.EMAIL,
            WatchLogic.kind("com.google.android.gm", "promo", false));
        equal("outlook => email", WatchLogic.EMAIL,
            WatchLogic.kind("com.microsoft.office.outlook", null, false));
        equal("messages => sms", WatchLogic.SMS,
            WatchLogic.kind("com.google.android.apps.messaging", "msg", false));
        equal("whatsapp => message", WatchLogic.MESSAGE,
            WatchLogic.kind("com.whatsapp", null, false));
        equal("linkedin => notification", WatchLogic.NOTIFICATION,
            WatchLogic.kind("com.linkedin.android", "social", false));
        equal("inconnu + categorie msg => message", WatchLogic.MESSAGE,
            WatchLogic.kind("com.exemple.chat", "msg", false));
        equal("inconnu + categorie email => email", WatchLogic.EMAIL,
            WatchLogic.kind("com.exemple.mail", "email", false));
        equal("inconnu sans categorie => notification", WatchLogic.NOTIFICATION,
            WatchLogic.kind("com.exemple.jeu", null, false));
        equal("test local => test_notification", WatchLogic.TEST,
            WatchLogic.kind("corp.bewolf.atlasmobile", "msg", true));
        check("email/sms/message sont entrants", WatchLogic.incoming(WatchLogic.EMAIL)
            && WatchLogic.incoming(WatchLogic.SMS) && WatchLogic.incoming(WatchLogic.MESSAGE));
        check("notification et app ne sont pas entrants",
            !WatchLogic.incoming(WatchLogic.NOTIFICATION) && !WatchLogic.incoming(WatchLogic.APP));

        // 2. fingerprint: idempotent across repeated sweeps, distinct for a real new message.
        String first = WatchLogic.fingerprint(WatchLogic.EMAIL, "com.google.android.gm",
            "Devis", 1764500000000L, "Client", "Bonjour");
        String replay = WatchLogic.fingerprint(WatchLogic.EMAIL, "com.google.android.gm",
            "Devis", 1764500000000L, "Client", "Bonjour");
        String nextMail = WatchLogic.fingerprint(WatchLogic.EMAIL, "com.google.android.gm",
            "Devis", 1764500060000L, "Client", "Relance");
        equal("relecture du bandeau => meme empreinte", first, replay);
        check("nouveau mail => empreinte differente", !first.equals(nextMail));
        equal("empreinte = 64 hex", 64, first.length());
        check("empreinte hexadecimale", first.matches("[0-9a-f]{64}"));
        check("empreinte sensible a la conversation",
            !first.equals(WatchLogic.fingerprint(WatchLogic.EMAIL, "com.google.android.gm",
                "Facture", 1764500000000L, "Client", "Bonjour")));
        check("empreinte tolere les valeurs nulles",
            WatchLogic.fingerprint(WatchLogic.SMS, null, null, 0L, null, null).length() == 64);

        // 3. digest: one SMS seen by the broadcast and by the notification is one event.
        String broadcast = WatchLogic.digest(WatchLogic.SMS, "android", "+33612345678", "+33612345678", "Code 4821");
        String notification = WatchLogic.digest(WatchLogic.SMS, "com.google.android.apps.messaging", "Jean", "Jean", "Code 4821");
        equal("SMS diffusion et notification => meme empreinte de contenu", broadcast, notification);
        check("SMS de contenu different => empreinte differente", !broadcast.equals(
            WatchLogic.digest(WatchLogic.SMS, "android", "+33612345678", "+33612345678", "Code 4822")));
        equal("espaces et casse ignores", broadcast,
            WatchLogic.digest(WatchLogic.SMS, "android", "+33612345678", "+33612345678", "  code   4821 "));
        check("deux mails identiques d'applications differentes restent distincts",
            !WatchLogic.digest(WatchLogic.EMAIL, "com.google.android.gm", "a@b.c", "Objet", "Corps")
                .equals(WatchLogic.digest(WatchLogic.EMAIL, "com.microsoft.office.outlook", "a@b.c", "Objet", "Corps")));
        equal("re-publication du meme mail => meme empreinte de contenu",
            WatchLogic.digest(WatchLogic.EMAIL, "com.google.android.gm", "a@b.c", "Objet", "Corps"),
            WatchLogic.digest(WatchLogic.EMAIL, "com.google.android.gm", "a@b.c", "Objet", "Corps"));

        // 4. Window of the cross-source deduplication.
        check("meme evenement a 119 s => fenetre ouverte", WatchLogic.withinWindow(1000L, 1000L + 119000L));
        check("meme contenu a 121 s => evenement distinct", !WatchLogic.withinWindow(1000L, 1000L + 121000L));
        check("horodatage inverse refuse", !WatchLogic.withinWindow(5000L, 4000L));

        // 5. Sender normalisation and preview clipping.
        equal("numero international normalise", "612345678", WatchLogic.normalizeSender("+33 612 345 678"));
        equal("numero avec separateurs normalise", "612345678", WatchLogic.normalizeSender("06.12.34.56.78"));
        equal("nom de contact en minuscules", "jean dupont", WatchLogic.normalizeSender(" Jean Dupont "));
        equal("expediteur nul tolere", "", WatchLogic.normalizeSender(null));
        equal("apercu tronque", 10, WatchLogic.clip("0123456789abcdef", 10).length());
        equal("apercu court conserve", "abc", WatchLogic.clip("abc", 10));
        equal("apercu nul tolere", "", WatchLogic.clip(null, 10));

        // 6. Source list.
        equal("premiere source", "broadcast", WatchLogic.addSource("", "broadcast"));
        equal("deuxieme source ajoutee", "broadcast,notification",
            WatchLogic.addSource("broadcast", "notification"));
        equal("source deja presente non dupliquee", "broadcast,notification",
            WatchLogic.addSource("broadcast,notification", "broadcast"));
        equal("source vide ignoree", "broadcast", WatchLogic.addSource("broadcast", ""));

        // 7. Catalogue.
        check("Gmail connu", WatchLogic.known("com.google.android.gm"));
        check("application quelconque inconnue du catalogue", !WatchLogic.known("com.exemple.jeu"));
        equal("libelle connu", "Messages (SMS)", WatchLogic.label("com.google.android.apps.messaging"));
        equal("libelle inconnu = package", "com.exemple.jeu", WatchLogic.label("com.exemple.jeu"));
        check("LinkedIn surveille par defaut", WatchLogic.defaultSelected("com.linkedin.android"));
        check("WhatsApp non surveille par defaut", !WatchLogic.defaultSelected("com.whatsapp"));

        // 8. Bruit du premier plan et sonde de reception.
        check("clavier exclu du premier plan", WatchLogic.foregroundNoise("com.google.android.inputmethod.latin"));
        check("lanceur exclu du premier plan", WatchLogic.foregroundNoise("com.google.android.apps.nexuslauncher"));
        check("interface systeme exclue", WatchLogic.foregroundNoise("com.android.systemui"));
        check("paquet android exclu", WatchLogic.foregroundNoise("android"));
        check("paquet vide exclu", WatchLogic.foregroundNoise(""));
        check("Outlook garde son activite", !WatchLogic.foregroundNoise("com.microsoft.office.outlook"));
        check("Gmail garde son activite", !WatchLogic.foregroundNoise("com.google.android.gm"));
        check("sonde trop courte refusee", !WatchLogic.validNeedle("abc"));
        check("sonde nulle refusee", !WatchLogic.validNeedle(null));
        check("sonde valide acceptee", WatchLogic.validNeedle("T154B-OUTLOOK-7F3A"));
        check("sonde trop longue refusee", !WatchLogic.validNeedle(new String(new char[65]).replace('\0', 'x')));

        System.out.println("\n" + (checks - failures) + "/" + checks + " verifications reussies");
        if (failures > 0) { System.out.println("ECHEC: " + failures); System.exit(1); }
        System.out.println("WatchLogicTest OK");
    }
}
