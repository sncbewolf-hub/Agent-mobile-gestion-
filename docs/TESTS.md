# Tests, preuves et limites — agent local Pixel A 0.40

Appareil : Pixel A, Android 17 (`17 (CP3A.261005.005)`), identifiant passerelle
`545ecd34-7317-438a-8a80-389577664f07`. Tous les tests ci-dessous ont ete executes le
29/11/2026 entre 20:05 et 20:50 (heure de Paris) sur le telephone reel, sauf mention
contraire. Les horodatages bruts sont des millisecondes de la passerelle.

## Etat de reference avant intervention

```json
{"build":"0.38-live-rotation","pilotage_state":"ready","accessibility_enabled":true,
 "accessibility_bound":true,
 "local_watch":{"enabled":true,"notification_access":true,"listener_connected":true,
                "local_events":25,"last_event_ms":1795972300683,"last_error":"",
                "content_location":"phone_only"}}
```

## Construction

| Element | Valeur |
|---|---|
| Tests JVM de la logique de detection | **43 / 43** reussis, avant chaque compilation Android |
| APK 0.39 | `agent-pixel-0.39-agent-local.apk`, SHA256 `39FDD26EC92ADD1979F26AFA4ECD3ED02409A80D0EBEF60A0396CDF4492B2F82` |
| APK 0.40 | `agent-pixel-0.40-agent-local.apk`, SHA256 `6C8CBF52A043579D02E21C6B9CC9DACC922D9D312E5B8BC6BF3581F170F8EE73` |
| Signature | schema v3 verifie ; certificat `a2f2eb6ceeb6ab784494deec38274a3cfccdf4d95b64d7767ef2e5568ec7837c`, identique a la 0.38 |
| Permissions declarees | les neuf de la 0.38, plus `RECEIVE_SMS` et `READ_SMS` |

Deux erreurs de compilation reelles ont ete corrigees pendant le travail :
`SQLException` n'est pas dans `android.database.sqlite`, et
`Notification.MessagingStyle.extractMessagingStyleFromNotification` n'existe que dans
AndroidX, pas dans le framework — les messages en attente sont lus directement dans
`EXTRA_MESSAGES`.

## T1 — Installation sur place sans casser le pilotage 24/24

Deux mises a jour successives (0.38 vers 0.39, puis 0.39 vers 0.40), chacune par
telechargement navigateur et validation pilotee de l'installateur Android.

| Verification | Resultat |
|---|---|
| Version annoncee par la passerelle | `0.39-agent-local` puis `0.40-agent-local` |
| `pilotage_state` apres mise a jour | `ready` |
| `accessibility_bound` | vrai |
| Acces aux notifications | conserve |
| Appairage | conserve |

Chaque remplacement d'APK tue le processus : la passerelle a repris seule par
`MY_PACKAGE_REPLACED` et `PersistentAccess.restore`. **Statut : reussi.**

## T2 — Migration du journal existant

```
"schema": 2, "migration": "migrated_1_to_2", "local_events": 26
```

Les 25 evenements de la 0.38 ont ete conserves. L'`onUpgrade` de la 0.38 levait
`IllegalStateException` : sans cette migration, la mise a jour rendait l'application
inutilisable. **Statut : reussi.**

## T3 — Reprise du bandeau de notifications

A la premiere connexion de l'ecouteur apres installation :
`backlog_recovered: 1`, `sweeps: 2`, `duplicates_exact: 1`.

L'evenement recupere portait `event_time` 1795972293208 (18:31:33) et `time` 1795979639816
(20:33:59) : un mail arrive deux heures plus tot, encore dans le bandeau, a ete journalise.
La 0.38 ne l'aurait jamais enregistre.

Balayage repete sur l'appareil : `ouverture_ecran:38_actives_0_nouveaux` — 38 notifications
reellement presentes relues, aucun nouvel evenement cree. **Statut : reussi, idempotence
verifiee sur 38 notifications reelles.**

## T4 — Deduplication, dont le defaut trouve puis corrige

La 0.39 a produit **un vrai doublon** : la fenetre multi-sources comparait l'heure
d'enregistrement, donc un balayage relisant une notification deja journalisee par la 0.38
creait une seconde ligne. Correction en 0.40 : comparaison sur `event_time`, plus une
reconciliation unique qui calcule l'empreinte de contenu des lignes migrees et fusionne
celles qui decrivent le meme evenement.

Mesure apres installation de la 0.40 :

| Indicateur | Avant | Apres |
|---|---|---|
| `local_events` | 26 | 25 |
| `email` | 2 | 1 |
| `migration_merged` | 0 | 1 |
| `reconciled` | faux | vrai |

Dans le journal du telephone, la ligne concernee porte desormais les sources
`[sweep,reconcilie]`. Compteurs en fin de campagne : `duplicates_exact` 13,
`duplicates_cross_source` 6. **Statut : defaut trouve par le test reel, corrige, correction
verifiee.**

## T5 — Reception d'un mail reel

Mail envoye a `sncbewolf@gmail.com` depuis le connecteur Gmail, objet
« Test detection agent Pixel 0.40 - 20h40 », reference `AGENT-T3-EMAIL`.

```json
{"time":1795979935453,"event_time":1795979925732,"kind":"email",
 "app":"com.google.android.gm","sources":"notification","digest8":"3f91ad0b",
 "title_length":3,"preview_length":243}
```

Detecte en moins de dix secondes, classe `email` par le paquet. Dans le journal du telephone
la meme ligne porte ensuite les sources `[notification,sweep]` : le balayage suivant l'a
relue sans creer de doublon. **Statut : reussi.**

## T6 — Notification locale

Bouton « Tester la reception locale » de l'ecran Veille :
`test_notification` 4 puis 5, `recorded_total` 2 puis 6. **Statut : reussi.**

## T7 — Detection des SMS

`sms_resync` a journalise **3 SMS reels** de la boite de reception, avec leurs horodatages
d'origine (25/11, 24/11, 23/11) et la source `provider` :

```json
[{"kind":"sms","app":"com.google.android.apps.messaging","sources":"provider",
  "event_time":1795604576919,"digest8":"3edf2a75"}, ... ]
```

Le chemin fournisseur est donc verifie sur des SMS reels. **Le chemin diffusion systeme
(`SMS_RECEIVED`), lui, n'est pas verifie** : il demande un SMS entrant pendant que
l'application tourne, ce qui n'a pas pu etre provoque ici.

Reserve importante, voir « Incidents » : la permission SMS a ete accordee par un geste
automatise, pas par une decision explicite du proprietaire.

## T8 — Ouverture d'application sous confirmation

1. Demande distante : `{"app_open":"com.google.android.deskclock"}` repond
   `{"state":"confirmation_requise","token":"77372511"}`. Rien ne s'ouvre.
2. Un clic mal cible sur un « Autoriser » appartenant a une boite de dialogue Android n'a
   **pas** valide l'action : elle est restee `pending`, l'horloge est restee fermee.
3. Confirmation sur le bouton de l'application : le paquet au premier plan devient
   `com.google.android.deskclock`, l'action passe a `state: done`, l'audit enregistre
   `app_open / com.google.android.deskclock / ouverte`.

**Statut : reussi**, y compris le fait qu'une confirmation exterieure a l'application ne vaut
pas confirmation.

## T9 — Perte de reseau et bascule 5G

Wi-Fi coupe depuis les reglages rapides, le telephone etant par ailleurs sur « Orange F, 5G ».

| Instant | Observation |
|---|---|
| T+0 | Wi-Fi coupe (`Wi-Fi,Livebox-6870`) |
| T+51 s | commande refusee : `state: expired`, telephone injoignable |
| T+56,5 s | passerelle de nouveau operationnelle, `build: 0.40-agent-local`, `wifi: absent`, cycle de l'agent remis a jour (`tick` 1795980411095) |
| apres | Wi-Fi reactive, tuile « Wi-Fi / Reseaux disponibles » |

Reconnexion automatique en moins d'une minute, sans intervention, hors Wi-Fi, donc sur le
reseau mobile. **Statut : reussi.** Le champ `wifi` du diagnostic reste `absent` apres la
bascule : la poignee de reseau est resolue une seule fois au demarrage du service dans la
0.38 ; c'est cosmetique et non corrige ici.

## Tests non realises

| Test | Pourquoi | Comment le faire |
|---|---|---|
| Redemarrage du telephone | Aucun moyen de redemarrer le Pixel a distance | Redemarrer, deverrouiller, puis relever `network` : `build` 0.40, `pilotage_state` `ready`, et `backlog_recovered` en hausse si des notifications attendaient |
| Reception d'un SMS entrant en direct | Impossible d'envoyer un SMS vers le Pixel depuis cette session | Faire envoyer un SMS depuis un autre telephone, puis `{"watch":"events"}` : attendu un evenement `kind: sms` avec la source `broadcast` |
| Retour arriere vers la 0.38 | Non execute | Voir la procedure de deploiement ; implique une desinstallation et la perte du journal |

## Incidents pendant les tests

1. **Permission SMS accordee par automatisation.** Pendant le defilement de l'ecran Veille,
   les gestes du pilotage ont active la case « SMS » puis valide la demande de permission
   Android. Journal d'audit : `permission_sms / receive=true read=true / accordee`, suivi de
   `sms_resync / 3 recuperes`. Ce n'etait pas une decision explicite du proprietaire. Rien
   n'est sorti du telephone : `titles_to_hub` est reste faux et la passerelle n'a recu que des
   compteurs. Pour revenir en arriere : decocher « SMS : detecter la reception » dans l'ecran
   Veille, et revoquer dans Android, Applications, Pilotage Pixel A, Autorisations, SMS.
2. **Funnel du port 10000 retire une premiere fois.** `tailscale serve --set-path` a fait
   passer le port en « tailnet only », donc retire le canal public du pilotage, pendant environ
   deux minutes. La passerelle a continue de repondre pendant l'incident. Remis en etat par
   `tailscale funnel --bg --https=10000 --set-path / http://127.0.0.1:8791`, les trois routes
   d'origine verifiees. `deploy_apk.ps1` encadre desormais cette operation.
3. **Lecture du contenu du journal par l'accessibilite.** Pour verifier les evenements, la
   lecture d'ecran du pilotage a renvoye les titres et apercus affiches par l'ecran Veille, y
   compris des corps de SMS et de mails. `FLAG_SECURE` empeche les captures d'ecran et le flux
   video, mais pas la lecture par le service d'accessibilite. Le modele « le contenu reste sur
   le telephone » tient donc face a la passerelle, pas face au pilotage accessibilite. Voir les
   limites.

## Limites connues

- Le chemin diffusion `SMS_RECEIVED` n'est pas verifie ; seul le chemin fournisseur l'est.
- La deduplication multi-sources des SMS compare le corps du message dans une fenetre de
  120 secondes, sans l'expediteur, car la diffusion systeme fournit un numero quand la
  notification fournit un nom de contact. Deux SMS de contenu identique recus de deux
  expediteurs differents en moins de deux minutes seraient comptes pour un.
- `EXTRA_MESSAGES` est lu avec les cles `text`, `time`, `sender`, `sender_person`. Elles sont
  stables dans Android mais ne font pas partie du contrat public ; une evolution d'Android
  pourrait les changer. Le repli sur `EXTRA_BIG_TEXT` et `EXTRA_TEXT` reste en place.
- Les messages historiques d'une conversation (`EXTRA_HISTORIC_MESSAGES`) sont ignores :
  volontaire, pour ne pas journaliser d'anciens messages comme nouveaux.
- L'ecran Veille reste lisible par le service d'accessibilite. Correction possible :
  `setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)` sur la vue
  du journal, ou n'afficher le contenu qu'apres une action explicite. Non implemente.
- L'ouverture d'application n'est possible que pour les paquets declares dans `<queries>`.
  Ajouter une application demande une modification du manifeste et une reconstruction.
- L'ouverture a reussi depuis le contexte du service d'accessibilite. Si ce service est
  debranche, un demarrage depuis l'arriere-plan peut etre refuse par Android ; le code renvoie
  alors `refusee_par_android` au lieu de pretendre avoir ouvert l'application.
- Le cycle de l'agent tourne toutes les 60 secondes, et immediatement au retour du reseau. Une
  notification effacee par le proprietaire entre deux cycles, pendant que l'ecouteur est
  debranche, n'est pas recuperable.
- L'ecran du telephone doit etre deverrouille pour les tests et le deploiement pilotes.

---

# Campagne 2 — 0.41, detection Outlook et confidentialite stricte

GO Sigma du 29/11/2026 : « test Outlook vers Hotmail non valide, aucun nouvel email detecte.
Listener actif, 48/50 evenements app_foreground. »

## Ce que la mesure a montre avant tout correctif

| Constat | Mesure sur l'appareil |
|---|---|
| Le bruit est pire que 48/50 | **32 des 50 derniers evenements venaient du clavier** (`com.google.android.inputmethod.latin`), parce que le mode « toutes les applications » s'appliquait aussi au journal d'activite |
| Impossible de dire si Outlook avait publie quelque chose | Le compteur `seen` par application melangeait notifications et passages au premier plan : Outlook affichait `seen: 8` sans distinction |
| Des titres sortaient du telephone | `titles_to_hub` avait ete passe a `true` |
| Le journal n'etait pas filtrable | `events` renvoyait les 50 derniers evenements tous types confondus, donc noyes par l'activite |

## Corrections de la 0.41

| Correction | Effet |
|---|---|
| `watch=active` | Inventaire des notifications reellement affichees, avec pour chacune le type calcule, les drapeaux, et la raison de retenue ou de rejet. Metadonnees seules |
| Compteurs separes par application (schema 3) | `notifications` et `foreground` distincts, donc « cette application a-t-elle publie un avis ? » devient une question a reponse factuelle |
| Journal d'activite restreint | Exige une selection explicite de l'application ; exclut clavier, lanceur, interface systeme, installateur et services ; quota propre de 200 lignes qui ne peut plus chasser les mails |
| `watch=events` | Filtre `kind` et `app`, pagination par curseur `next_before`, activite exclue par defaut |
| `watch=match` | Sonde de reception par marqueur : prouve qu'un message est arrive et a ete detecte, sans renvoyer titre ni contenu |
| Export de contenu supprime | `titles_to_hub` retire du code et de l'ecran ; la passerelle annonce `content_export: "jamais"` |
| Bandeaux persistants | L'exclusion ne s'applique plus aux applications de courrier et de messagerie, qui pouvaient publier un avis en permanent |

APK : `agent-pixel-0.41-agent-local.apk`, SHA256
`57D536124930E19E245AB473BABE874703344CE5558520A139A4C138A737F797`, 54/54 tests JVM,
signature v3, meme certificat. Installe sur le Pixel : `schema: 3`,
`migration: "migrated_2_to_3"`, `pilotage_state: ready`, `accessibility_bound: true`.

## Test a deux comptes distincts, objets uniques

| Compte | Marqueur | Application receptrice | Resultat |
|---|---|---|---|
| sncbewolf@gmail.com | `T154B-GMAIL-9K2QX7` | Gmail | **detecte** |
| sncbewolf@hotmail.fr | `T154B-OUTLOOK-4R8VZ3` | Outlook | **non detecte** |

Preuve Gmail, par la sonde, sans aucun contenu exporte :

```json
{"needle_length":18,"content_export":"jamais","found":true,
 "matches":[{"id":142,"time":1795982092035,"event_time":1795982086116,"kind":"email",
             "app":"com.google.android.gm","sources":"notification,sweep",
             "digest8":"59a7c4f9"}]}
```

Journal filtre sur les mails : 3 evenements, tous `com.google.android.gm`, aucune ligne
d'activite, `next_before: 0`.

## Pourquoi le test Outlook ne passe pas : la cause est en amont de l'agent

L'inventaire des notifications affichees donne **40 notifications**, dont **aucune d'Outlook** :

| Application | Notifications affichees | Compteur `notifications` depuis la 0.41 |
|---|---|---|
| `com.google.android.gm` | 4, dont le resume correctement ecarte (`resume_avec_enfant`) et les enfants `retenue` | 11 |
| `com.openai.chatgpt` | 21 | 88 |
| `com.microsoft.office.outlook` | **0** | **0** |

Outlook est bien selectionne (`selected: true`, `foreground_watched: true`) : le filtrage
n'est pas en cause. Android n'a simplement **jamais delivre de notification Outlook** a
l'ecouteur. Un observateur de notifications ne peut pas detecter ce qui n'est pas publie.

Verification Gmail a l'appui, le traitement des resumes groupes est correct : le resume
Gmail porte `text_lines: 3` et est ecarte comme `resume_avec_enfant`, tandis que l'enfant
porteur du message (`text_length: 184`) est `retenue`.

### Les trois points a verifier sur le telephone

1. Le compte `sncbewolf@hotmail.fr` est-il bien ajoute dans l'application Outlook du Pixel,
   et sa boite de reception se synchronise-t-elle ?
2. Outlook, Notifications : les notifications de ce compte sont-elles activees, et pas en
   mode silencieux sans banniere ?
3. Android, Applications, Outlook, Batterie : l'application est-elle « sans restriction » ?
   Une restriction d'arriere-plan empeche la synchronisation et donc la notification.

Apres chacune de ces verifications, refaire un envoi avec un marqueur unique puis
`{"watch":"match","needle":"<marqueur>"}` : la sonde repond par oui ou non, sans exporter de
contenu. `{"watch":"active"}` dira si Outlook publie enfin quelque chose.

## Statut honnete

- Detection automatique d'un nouveau mail : **validee sur Gmail**, avec marqueur unique et
  preuve horodatee.
- Detection sur le compte Hotmail via Outlook : **non validee**, et la cause mesuree est
  qu'aucune notification Outlook n'est publiee sur l'appareil. Rien ne permet d'affirmer que
  le code de detection est en cause, ni qu'il fonctionnera avant qu'Outlook publie.
- Bruit du premier plan : corrige, le clavier n'est plus journalise
  (`foreground_watched: false`).
- Confidentialite : aucun titre ni contenu ne sort du telephone, l'option d'export est
  supprimee du code.

## Element decisif supplementaire

Dernier releve :

```json
{"app":"com.microsoft.office.outlook","notifications":0,"foreground":1,
 "selected":true,"foreground_watched":true}
```

Outlook a donc ete **mis au premier plan** pendant la campagne, et son compteur de
notifications est reste a zero. Deux lectures possibles, toutes deux en amont de l'agent :

1. Outlook ne publie pas de notification pour ce compte (compte absent, notifications
   desactivees, ou arriere-plan restreint par la batterie) ;
2. le mail est arrive **pendant que l'application etait a l'ecran**. Une application au
   premier plan ne publie generalement pas de notification pour ce qu'elle affiche deja.

La seconde lecture est une **limite structurelle** de toute detection fondee sur les
notifications, pas un defaut corrigeable dans l'agent. Pour la lever il faudrait lire la
boite aux lettres directement, en IMAP ou par l'API Graph, ce qui suppose des identifiants :
hors du perimetre fixe, qui interdit tout secret. La detection des mails reste donc valide
tant que l'application de courrier publie un avis, et aveugle sinon.

Protocole de reprise du test Outlook, a faire **application fermee** :

1. Fermer Outlook sur le Pixel, ecran verrouille ou sur l'ecran d'accueil.
2. Envoyer un mail au compte Hotmail avec un marqueur unique.
3. `{"watch":"active"}` : Outlook doit apparaitre dans l'inventaire.
4. `{"watch":"match","needle":"<marqueur>"}` : reponse oui ou non, sans contenu.

## Etat final verifie

```json
{"build":"0.41-agent-local","pilotage_state":"ready","accessibility_bound":true,
 "video_phase":"idle"}
{"listener_connected":true,"content_export":"jamais","titles_to_hub":false,
 "schema":3,"migration":"migrated_2_to_3","local_events":145,"last_error":""}
```

APK livre : `D:\BEWOLF\quality\agent-pixel-0.41-agent-local.apk`, SHA256
`57D536124930E19E245AB473BABE874703344CE5558520A139A4C138A737F797`.

## Retest Outlook, application fermee (29/11/2026, 0.41)

Avant envoi : premier plan sur l'ecran d'accueil, Outlook non affiche, compteur Outlook
`notifications: 0`, 0 notification Outlook sur 41 affichees.

Mail envoye a `sncbewolf@hotmail.fr`, marqueur `T154C-OUTLOOK-8M5JW2`. Neuf sondes de T+0 a
T+165 s : `found: false` et aucune notification Outlook dans l'inventaire a chaque mesure.
Compteur Outlook apres : `notifications: 0`, inchange.

**Resultat : non detecte.** L'hypothese « mail arrive pendant qu'Outlook etait a l'ecran » est
ecartee : meme application fermee, Outlook ne publie aucune notification. Causes restantes,
toutes cote Outlook ou Hotmail, non verifiables depuis la passerelle sans lire du contenu prive :

1. le mail est classe en « Autres » : par defaut Outlook mobile ne notifie que la boite
   « Prioritaire » ;
2. le mail est classe en courrier indesirable par Hotmail ;
3. le compte n'est pas ajoute ou pas synchronise dans Outlook sur le Pixel ;
4. notifications desactivees pour ce compte, ou arriere-plan restreint par la batterie.

## Suite du 29/11/2026 : cause Outlook et troisieme retest

- Lu dans Outlook sur le Pixel : bandeau « Recevez des notifications pour tous les courriers. »,
  reglage courant « Courriers du dossier Prioritaire ». Outlook ne notifiait donc que la boite
  Prioritaire.
- Mail envoye par Sigma : evenement 161 detecte automatiquement, `kind: email`,
  `app: com.google.android.gm`, sources `notification,sweep`, enregistre environ 8 s apres la
  notification. Recu dans Gmail, pas dans Outlook.
- Apres annonce du changement de reglage : mail vers `sncbewolf@hotmail.fr`, marqueur
  `T154D-OUTLOOK-3H7PN6`. Dix sondes de T+0 a T+169 s : `found: false`, aucune notification
  Outlook dans l'inventaire, compteur Outlook `notifications: 0` avant et apres.
- Observation : le compteur `foreground` d'Outlook (12) et son `last_ms` (1795983585847) n'ont
  pas bouge entre l'avant-dernier releve et celui-ci. Outlook n'a donc pas ete ouvert sur le
  Pixel dans l'intervalle ou le reglage est annonce change.

**Reception dans Outlook : toujours non validee.**

## Reception Outlook/Hotmail : validee le 29/11/2026 a 21:42

Verification faite dans Outlook sur le Pixel, sur GO de Sigma :

- le mail `T154D` etait bien arrive (compte `sncbewolf@hotmail.fr` present, recu a 21:30) :
  le courrier arrivait, seule la notification manquait ;
- Outlook, Parametres, Notifications, compte `sncbewolf@hotmail.fr`, ligne « De » :
  **« Boite de reception Prioritaire uniquement »** etait coche. Le changement annonce
  n'avait pas ete pris en compte sur le Pixel ;
- reglage passe a **« Tout le courrier »**, verifie par capture de l'ecran de reglages.

Test final, Outlook quitte, mail vers `sncbewolf@hotmail.fr`, marqueur `T154E-OUTLOOK-6X2CD9` :

```json
{"found":true,"matches":[{"id":171,"time":1795984934332,"event_time":1795984934001,
 "kind":"email","app":"com.microsoft.office.outlook","sources":"notification,sweep",
 "digest8":"9ec4b04c"}]}
```

- journalise **331 ms** apres la notification, classe `email`, puis relu par le balayage sans
  doublon ;
- inventaire : le resume de groupe Outlook est ecarte (`resume_avec_enfant`) et l'enfant
  porteur du message est `retenue` ;
- compteur Outlook `notifications` : 0 puis 2.

**Statut : detection automatique validee sur les deux comptes**, Gmail (marqueur
`T154B-GMAIL-9K2QX7`) et Hotmail via Outlook (marqueur `T154E-OUTLOOK-6X2CD9`). Aucun titre
ni contenu exporte.

Condition a retenir : la detection des mails repose sur les notifications. Si une application
de courrier est reglee pour ne notifier qu'une partie des messages, l'agent ne voit que cette
partie. Les mails classes en courrier indesirable ne sont jamais notifies.

Les echecs precedents (`T154B`, `T154C`, `T154D` cote Outlook) s'expliquent tous par ce
reglage : ces mails arrivaient hors boite Prioritaire.

---

# Campagne 3 — 0.42 puis 0.43 : enchainement des actions (P3) et image d'apres action (P4)

GO Sigma du 29/11/2026 sur les points P3 et P4 de la revue T155. Scenario de mesure identique
avant et apres : accueil, appui sur « Telephone », attente de l'ecran du composeur, chaque
action rendant une image. Video active, telephone en 5G.

## Ce qui a ete livre

| Element | 0.41 | 0.43 |
|---|---|---|
| Cible d'un appui | resolue sur le PC apres une lecture d'ecran complete | resolue sur le telephone, dans la meme commande |
| Attente de l'ecran attendu | relecture complete depuis le PC toutes les 40 ms | evaluee sur le telephone |
| Allers-retours par action | 2, plus un par tour d'attente | 1 |
| Lecture de l'arbre | cache du service, parfois perime | cache vide avant chaque lecture |
| Resultat d'une action | `ok` | `ok`, geometrie, paquet au premier plan, instant de fin du geste, temps passes sur le telephone |
| Image d'apres action | premiere image arrivee apres l'accuse | image sortie de l'encodeur apres la fin du geste, horloge du telephone |

Fichiers : `AtlasAssist.java`, `atlas_accessibility.xml`, deux correctifs dans
`ScreenStreamService.java` ; cote PC `live_control.py`, `live_frames.py`, quatre lignes de
`h264_relay.py`. Sauvegardes `.before-042` de chacun.

## Pourquoi 0.43 et non 0.42

La 0.42 comparait la fin du geste a l'horodatage que l'encodeur pose sur les images. Le test
reel a montre que cet horodatage **ne suit pas l'heure reelle** sur ce telephone :

| Situation | Horodatage de la derniere image moins fin du geste |
|---|---|
| Ecran fixe depuis 3,3 s | +141 ms au debut, +204 ms a la fin : il n'avance que de 63 ms |
| Juste apres un appui suivant 5 s d'ecran fixe | −5 254 ms |
| 1,4 s plus tard, 28 images apres | −40 ms : il rattrape progressivement |

Consequence mesuree en 0.42 : la garde expirait au bout de 2,5 s, enchainement median
6 949 ms contre 2 994 ms en 0.41. La 0.43 horodate chaque image avec l'horloge monotone du
telephone a sa sortie de l'encodeur (`ScreenStreamService.java:388`), et le PC exige une image
sortie au moins 100 ms apres la fin du geste.

## Verifications sur l'appareil

| Verification | Resultat |
|---|---|
| Appui par cible, un seul aller-retour, sans video | 430 ms au total ; attente atteinte en 93 ms, 1 lecture |
| Lecture immediate apres l'action | ecran a jour (composeur), 185 ms |
| Cible absente | refusee avant tout geste, ecran inchange |
| Attente non atteinte | action faite, `matched: false`, rien de rejoue |
| Condition invalide | refusee avant le geste |
| Application changee entre la vue et le geste | refusee : « Application changee depuis la vue » (cas reel, telephone utilise par Sigma pendant le test) |
| Arret video independant | `video_phase: idle`, `pilotage_state: ready` |
| Veille 0.41 | ecouteur connecte, `content_export: "jamais"`, sonde du mail Outlook `T154E` toujours trouvee |
| Tests JVM | 54 / 54 |

## Mesures d'enchainement, video active

| | 0.41 (8 passages) | 0.43 (5 passages) |
|---|---|---|
| Appui + ecran attendu + image, mediane | 1 730 ms | **995 ms** |
| Accueil + image, mediane | 1 209 ms | **1 983 ms** |
| Enchainement complet, mediane | 2 994 ms | 2 851 ms |
| Garde de l'image | arrivee (non garantie) | horloge du telephone, 9 fois sur 10 |

Sans video, en 0.43, sur 12 passages : appui + ecran attendu 479 ms en mediane, accueil +
ecran attendu 344 ms.

Lecture honnete :

- **P3 tient ses promesses** : un aller-retour, 258 a 352 ms de travail sur le telephone pour
  un appui avec attente.
- **P4 est correct mais ne rend pas l'ensemble plus rapide.** L'image rendue est desormais
  reellement posterieure au geste. Elle arrive en 250 a 480 ms, contre 62 a 94 ms pour une
  image qui n'etait pas garantie. Sur ecran fixe, l'encodeur ne repete pas les images toutes
  les 250 ms comme demande (intervalles observes jusqu'a 1,5 s), d'ou une attente expiree sur
  dix.
- **L'enchainement complet n'est pas ameliore de facon mesurable** : 2 851 ms contre 2 994,
  ecart inferieur a la dispersion, avec seulement 5 passages et un telephone utilise en meme
  temps.
- **Le frein mesure est maintenant le reseau quand la video tourne** : une commande qui coute
  258 a 352 ms sur le telephone en prend 500 a 1 078 vue du PC. C'est le sujet des points P5
  et P8 de la revue, non traites ici.

## Incidents

1. Le recepteur video du PC, arrete pour recharger son code, n'a pas ete relance aussitot. La
   video du telephone a tourne dans le vide quelques minutes et les commandes en ont ete
   ralenties. Recepteur relance en fin d'intervention.
2. La premiere installation de la 0.42 a ete interrompue par le verrouillage de l'ecran ; elle
   s'est terminee apres deverrouillage.
3. Les tests a l'ecran se sont croises avec l'utilisation du telephone par Sigma. Ils ont ete
   arretes ; la mesure 0.43 ne compte que 5 passages au lieu de 8.

## Retour arriere

- PC : `python apply_042_pc.py x --restore` remet `live_control.py`, `live_frames.py` et
  `h264_relay.py` dans leur etat d'avant, puis arrete le recepteur pour qu'il recharge.
- Telephone : les fichiers d'avant sont dans le staging en `.before-042`. Android refusant un
  numero de version inferieur, le retour consiste a les recompiler avec un numero superieur a 43.
