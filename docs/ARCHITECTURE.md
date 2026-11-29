# Agent local Pixel A — architecture et decisions

## Ce qui existait avant (analyse du 29/11/2026)

Une seule application Android, `corp.bewolf.atlasmobile`, etiquetee « Pilotage Pixel A »,
en version `0.38-live-rotation` sur le Pixel. Sources dans
`D:\BEWOLF_TANIERE\work\atlas-mobile\staging\pilotage-h264-038-fluidity`.

| Composant | Role |
|---|---|
| `GatewayService` | Service de premier plan, boucle de sondage du relais, execution des operations |
| `GatewayActivity` | Ecran principal, activation du pilotage |
| `AtlasAssist` | Service d'accessibilite : gestes, lecture d'ecran, capture |
| `GatewayBootReceiver` + `PersistentAccess` | Reprise apres redemarrage et apres remplacement de l'APK |
| `ScreenStreamService` / `VideoAutomation` | Flux video H.264 |
| `WatchListener` / `WatchStore` / `WatchActivity` | Veille locale des notifications (origine de la tache Hub #154) |

Chaine de construction : pas de Gradle. `javac` + `d8` + `aapt2` + `zipalign` + `apksigner`,
avec un SDK local dans `D:\BEWOLF_TOOLS\atlas-mobile-sdk`.

Cote PC : `gateway_broker.py` (relais), `gateway_cli.py` (operateur local),
`live_control.py`, et cote Hub `D:\BEWOLF_HUB\app\phone_gateway_tools.py`.

## Decision structurante : aucune nouvelle operation de passerelle

`gateway_broker.py` (ligne 16) et `phone_gateway_tools.py` (ligne 12) contiennent chacun une
liste fermee de noms d'operations, et `phone_gateway_tools.py` impose en plus un schema de
charge utile par operation (`network` n'accepte aucun champ). Ajouter `watch_events` ou
`app_open` aurait demande de modifier ces deux modules **et de les redemarrer**, donc
d'interrompre le pilotage 24/24 et de toucher un module partage avec Atlas.

L'agent est donc porte par la **charge utile de l'operation `network` existante** :

- charge vide `{}` : comportement 0.38 inchange, cle `agent` absente — verifie sur l'appareil ;
- `{"watch":"status"|"events"|"apps"|"audit"|"pending"|"resync"}` : lecture du journal et etat ;
- `{"app_open":"<package>"}` : demande d'ouverture d'application.

Consequence : le Hub (qui interdit toute charge sur `network`) continue de recevoir l'etat
enrichi dans `local_watch` sans aucune modification, et les commandes de l'agent passent par
l'operateur local `gateway_cli.py`.

## Modele de confidentialite

| Donnee | Ou elle vit |
|---|---|
| Titres et apercus des mails, SMS, messages | Base SQLite privee du telephone uniquement |
| Contenu des SMS | Idem, jamais transmis |
| Compteurs, types, packages, horodatages, 8 premiers caracteres d'empreinte | Transmis a la passerelle |
| Titres vers le Hub | Seulement si le proprietaire active « Autoriser l'envoi des titres au Hub » (desactive par defaut) |

L'ecran Veille porte `FLAG_SECURE` : ni capture d'ecran ni flux video ne peuvent le montrer.

## Actions sensibles

Aucune capacite d'envoi n'est implementee : pas de permission `SEND_SMS`, aucune action de
redaction ou d'envoi de mail. L'ouverture d'une application est la seule action, et elle
passe par une demande en attente confirmee **sur le telephone** (bouton de la notification
de l'agent, ou ecran Veille). `ConfirmReceiver` n'est pas exporte : une requete distante ne
peut pas se confirmer elle-meme. Une application de messagerie ou de courrier est toujours
traitee comme sensible, meme si la confirmation generale est desactivee.

## Fiabilite

- Redemarrage : `GatewayBootReceiver` sur `BOOT_COMPLETED` et `MY_PACKAGE_REPLACED`, puis
  `PersistentAccess.restore`. Inchange ; verifie reellement lors des deux mises a jour d'APK.
- Perte reseau : la boucle du relais reessaie de 1,5 s a 30 s, et redemande une session quand
  le relais a oublie la sienne. `markDisconnected` arme `resumePending`, et au retour de la
  connexion `WatchAgent.tick(reconnected=true)` relit immediatement le bandeau de
  notifications et le fournisseur SMS, sans attendre le cycle de 60 s.
- 5G : aucune liaison a l'interface Wi-Fi (`Socket` non lie a un `Network`), le routage
  Android/VPN s'applique. Constate sur l'appareil : Wi-Fi et « Orange F, 5G » tous deux actifs.
- `WatchAgent.tick` attrape `Throwable` : la veille ne peut pas casser la boucle du pilotage.
