# Agent local Pixel A — Atlas Mobile 0.41

Agent Android natif tournant sur le Pixel A (Pixel 10a, Android 17) pour la veille des
mails, SMS, messages et notifications, l'activite des applications et les commandes Atlas.
Il etend l'application existante `corp.bewolf.atlasmobile` (« Pilotage Pixel A ») sans
remplacer le pilotage 24/24 ni modifier le relais ou le Hub.

- Architecture, decisions et modele de confidentialite : [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)
- Procedure de deploiement : [`docs/DEPLOIEMENT.md`](docs/DEPLOIEMENT.md)
- Resultats de test et limites : [`docs/TESTS.md`](docs/TESTS.md)

## Contenu

| Chemin | Role |
|---|---|
| `app/src/corp/bewolf/atlasmobile/WatchLogic.java` | Logique de detection pure : classification, empreintes, normalisation. Sans dependance Android, donc testable sur un JVM de bureau |
| `app/src/corp/bewolf/atlasmobile/WatchStore.java` | Journal SQLite local borne, migration de schema, deduplication a deux niveaux, audit, demandes en attente |
| `app/src/corp/bewolf/atlasmobile/WatchListener.java` | Observateur de notifications : reprise du bandeau, MessagingStyle, resumes groupes |
| `app/src/corp/bewolf/atlasmobile/SmsWatcher.java` | Detection SMS : diffusion systeme et resynchronisation depuis le fournisseur |
| `app/src/corp/bewolf/atlasmobile/WatchAgent.java` | Agent : cycle de recuperation, requetes du journal, ouverture d'application sous confirmation |
| `app/src/corp/bewolf/atlasmobile/ConfirmReceiver.java` | Confirmation donnee sur le telephone (non exporte) |
| `app/src/corp/bewolf/atlasmobile/WatchActivity.java` | Ecran Veille : reglages, permissions, demandes a confirmer, journal lisible |
| `app/AndroidManifest.xml` | Permissions, services et visibilite de paquets |
| `app/build.ps1` | Chaine de construction, tests JVM inclus |
| `tests/WatchLogicTest.java` | 43 verifications de la logique de detection |
| `tools/apply_039.ps1` | Recuperation des sources et correctifs cibles sur `GatewayService.java` |
| `tools/deploy_apk.ps1`, `tools/serve_apk.py`, `tools/install_apk.py` | Deploiement sans ADB |
| `tools/test_ui.py` | Tests passant par l'ecran du telephone |
| `compagnon/` | **Compagnon 1.0**, application de loisir separee : un personnage unique et modifiable, cerveau Qwen compatible OpenAI. Voir [`compagnon/README.md`](compagnon/README.md) |

Les fichiers de l'application non modifies (`GatewayService`, `AtlasAssist`,
`ScreenStreamService`, `VideoAutomation`, `GatewayIdentity`, `RelayConfig`,
`NetworkWork`, `NetworkDestination`, `ControlGeometry`, `PersistentAccess`,
`GatewayBootReceiver`, `GatewayActivity`, `VideoActivity`, les ressources et le certificat)
restent dans le staging du PC : `D:\BEWOLF_TANIERE\work\atlas-mobile\staging\agent-local-039`.
`tools/apply_039.ps1` reconstitue l'arbre complet a partir de la copie 0.38 et de ce depot.

## Ce qui a change dans la detection

| Defaut de la 0.38 | Correction |
|---|---|
| `onListenerConnected` ne faisait que lever un drapeau : tout ce qui etait deja dans le bandeau apres un redemarrage, une mise a jour ou une reliaison Android etait perdu | Relecture du bandeau a chaque connexion, puis toutes les 60 s et immediatement au retour du reseau |
| Tout resume de groupe etait ignore ; Gmail n'en publie parfois qu'un, porteur de plusieurs lignes | Le resume est exploite quand aucun de ses enfants n'est present, une ligne de `EXTRA_TEXT_LINES` par evenement |
| Seule la derniere ligne d'une conversation etait retenue : trois SMS arrives ensemble donnaient un seul evenement | Chaque message de `EXTRA_MESSAGES` est journalise avec son propre horodatage |
| Le type venait de la categorie Android, souvent absente : un mail Gmail devenait une simple `notification` | Le type vient du paquet (famille mail / SMS / message), la categorie n'est plus qu'un recours |
| Aucune permission SMS : un SMS n'etait vu que par la notification de Messages | Diffusion systeme `SMS_RECEIVED` et resynchronisation du fournisseur, les deux dedupliquees entre elles |
| `selected()` refusait toute application hors d'une liste de sept | Mode « toutes les applications », liste dynamique des applications reellement vues |
| `onUpgrade` levait `IllegalStateException` : toute evolution de schema rendait l'application inutilisable | Migration reelle 1 vers 2, lignes existantes conservees, puis reconciliation unique |
| Deduplication par cle de notification et heure de publication : une re-publication identique creait un doublon | Deux niveaux : empreinte exacte d'observation (UNIQUE) et empreinte de contenu comparee sur l'heure de l'evenement |

## Commandes de l'agent

Depuis le PC, avec l'operateur local :

```powershell
cd D:\BEWOLF_TANIERE\work\atlas-mobile
$py = 'C:\Users\Bewolf\AppData\Local\Programs\Python\Python312\python.exe'
& $py gateway_cli.py command network --payload '{\"watch\":\"status\"}'
& $py gateway_cli.py command network --payload '{\"watch\":\"events\",\"limit\":20}'
& $py gateway_cli.py command network --payload '{\"watch\":\"resync\"}'
& $py gateway_cli.py command network --payload '{\"watch\":\"audit\"}'
& $py gateway_cli.py command network --payload '{\"app_open\":\"com.google.android.deskclock\"}'
```

Diagnostic et sonde ajoutes en 0.41 :

```powershell
& $py gateway_cli.py command network --payload '{\"watch\":\"active\"}'
& $py gateway_cli.py command network --payload '{\"watch\":\"events\",\"kind\":\"email\",\"limit\":20}'
& $py gateway_cli.py command network --payload '{\"watch\":\"match\",\"needle\":\"MON-MARQUEUR\"}'
```

`watch=active` liste les notifications reellement affichees avec la raison pour laquelle
chacune est retenue ou ecartee, `watch=match` prouve qu'un message est arrive sans renvoyer
son contenu, et `watch=events` filtre par type et pagine. Aucun titre ni contenu ne sort du
telephone : la passerelle annonce `content_export: "jamais"`.

`network` avec une charge vide garde exactement le comportement 0.38. Depuis le Hub, l'outil
`phone_command` interdit toute charge sur `network` : l'etat enrichi y arrive dans `local_watch`.
