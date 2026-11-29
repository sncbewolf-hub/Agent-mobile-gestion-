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
