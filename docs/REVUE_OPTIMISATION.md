# Revue d'optimisation — pilotage et video Atlas Mobile

Revue en lecture seule du 29/11/2026, version installee `0.41-agent-local`. Aucun fichier
modifie. Code lu : `GatewayService`, `AtlasAssist`, `ScreenStreamService`, `VideoAutomation`,
`VideoActivity`, `ControlGeometry`, `NetworkWork`, `RelayConfig` cote telephone ;
`gateway_broker.py`, `gateway_reactive.py`, `gateway_cli.py`, `live_control.py`,
`control_video.py`, `h264_relay.py`, `live_frames.py`, `h264_viewer.html` cote PC.

## Mesures faites sur l'appareil

| Mesure | Resultat |
|---|---|
| Commande `network`, 40 echantillons en rafale | remise au telephone : mediane 0 ms, 1 sur 40 au-dessus de 200 ms (265 ms) ; total : mediane 163 ms, p90 383 ms, max 648 ms |
| Commande `screen`, 5 echantillons | 166 a 197 ms, 18 Ko de JSON a chaque lecture |
| Chemin reseau | controle et video passent tous deux par `desktop-bewolf.tailc4a658.ts.net:10000` (Funnel public) |

La video n'a pas ete mesuree : elle etait a l'arret et son demarrage demande un consentement
sur le telephone. Les constats video ci-dessous viennent de la lecture du code.

Conclusion des mesures : **la latence des commandes est deja bonne**. Les gains sont ailleurs :
nombre d'allers-retours par action, fiabilite de la lecture d'ecran, chaine video, batterie.

## Constats, par ordre de rapport gain / risque

### 1. Veille : ecritures SQLite inutiles a chaque cycle (code de l'agent 0.41)

- `WatchAgent.tick` relit toutes les 60 s l'ensemble du bandeau (une quarantaine de
  notifications). Chaque notification deja connue ouvre quand meme une transaction, met a jour
  la table `apps` et la colonne `sources`. Mesure : `duplicates_exact` est passe de 0 a 776 en
  une heure trente ; le compteur `notifications` de Gmail affiche 87 pour 4 mails.
- `WatchStore.status()` lance trois `DELETE` de purge a chaque appel, et `network` appelle
  `status()` a chaque commande.
- `SmsWatcher.resync` interroge le fournisseur SMS toutes les 60 s alors que la diffusion
  systeme est active.

Correction : memoire courte des notifications deja vues dans le processus, pour sortir avant
SQLite ; compter une notification seulement quand elle est nouvelle ; purge au plus toutes les
dix minutes ; resynchronisation SMS au demarrage, au retour reseau et toutes les quinze minutes.
Effet attendu : d'une quarantaine de transactions par minute a zero au repos.

### 2. Pilotage : arbre d'accessibilite perime

`atlas_accessibility.xml` n'abonne le service qu'a `typeWindowStateChanged`, sans
`flagRetrieveInteractiveWindows`. Le cache d'accessibilite n'est donc pas invalide quand le
contenu change, et les fenetres secondaires ne sont pas vues. Observe le 29/11 : l'ecran
d'options « De » d'Outlook etait affiche (capture a l'appui) alors que `screen` renvoyait
encore l'ecran precedent, puis une liste vide.

Correction : ajouter `typeWindowContentChanged` et `typeWindowsChanged`, le drapeau
`flagRetrieveInteractiveWindows`, parcourir `getWindows()`, et rafraichir la racine avant le
parcours. Cout : davantage d'evenements recus par le service, bornes par `notificationTimeout`.

Dans `AtlasAssist.walk`, `String.valueOf(null)` produit des chaines `"null"` pour chaque champ
absent : les omettre reduirait les 18 Ko par lecture.

### 3. Pilotage : deux allers-retours par action

`live_control.command_and_frame` fait une lecture `screen` complete avant chaque action, pour
la geometrie et pour resoudre la cible, puis l'action. `wait_for_screen` relit ensuite l'ecran
complet toutes les 40 ms depuis le PC.

Correction : resoudre la cible (`text`, `id`, `package`) directement dans `AtlasAssist`, de
facon atomique ; renvoyer la geometrie dans chaque resultat d'action ; faire l'attente d'un
element cote telephone. Gain : environ 180 ms et 18 Ko par action, et la fin de la fenetre entre
lecture et geste.

### 4. Video : chaine d'encodage et d'envoi (`ScreenStreamService`)

- **Image cle toutes les secondes** (`KEY_I_FRAME_INTERVAL = 1`) a 2,5 Mbit/s : pics de debit
  permanents, y compris ecran fixe. Un intervalle de 5 a 10 s avec image cle a la demande
  (`PARAMETER_KEY_REQUEST_SYNC_FRAME`, deja utilise a la reconnexion) lisserait le debit.
- **Aucune regulation** : si le lien ralentit, `packet()` bloque la boucle d'encodage jusqu'a
  12 s et les images s'accumulent, d'ou du retard. Mesurer la duree d'ecriture, sauter a la
  prochaine image cle quand le lien est en retard, et baisser le debit par
  `PARAMETER_KEY_VIDEO_BITRATE`.
- **Boucle a 66 reveils par seconde** : `dequeueOutputBuffer(info, 15000)`. Un delai de 100 ms
  n'ajoute aucune latence, l'appel rendant la main des qu'une image est prete.
- **Reglages faible latence absents** : `KEY_LOW_LATENCY`, `KEY_PRIORITY = 0`,
  `KEY_OPERATING_RATE`, mode de debit explicite.
- `pinnedTls()` reconstruit le magasin de confiance a chaque connexion ; mineur.

### 5. Video : relais et visualiseur

- `h264_relay.publish` saute des images quand le tampon du visualiseur depasse 2 Mo puis
  reprend au milieu d'un groupe d'images ; `h264_viewer.html` fait de meme quand
  `decodeQueueSize > 3`. Apres une image sautee, il faut attendre la prochaine image cle, sinon
  l'image est corrompue jusqu'a celle-ci.
- `h264_viewer.html` code en dur `1080/2424` pour convertir les clics : faux en paysage. Sujet
  deja couvert par la tache T155.

### 6. Reseau : chemin et connexions

- `RelayConfig.videoBase` renvoie l'acces public des que le controle l'utilise. A domicile, la
  video sort donc par Internet et le Funnel Tailscale pour revenir sur le PC du meme reseau.
  Preferer `192.168.1.5:8794` quand il repond, sinon l'acces public. Non mesure.
- `GatewayService.relay()` appelle `disconnect()` apres chaque requete : nouvelle connexion TLS
  a chaque sondage, toutes les sept secondes environ, 24 h sur 24. Fermer le flux sans
  `disconnect()` permet la reutilisation de connexion.
- `Thread.sleep(1000)` apres un sondage long vide : inutile puisque le relais a deja attendu
  6 s. Effet reel faible, mesure a l'appui ; a retirer en meme temps que le point precedent.
- `gateway_broker` relit `gateway-identities.json` sur disque a chaque requete, sondages
  compris : le mettre en cache sur la date de modification.

### 7. Batterie

Le verrou `PARTIAL_WAKE_LOCK` est tenu en permanence : le processeur ne dort jamais. C'est le
prix du pilotage 24 h sur 24 par sondage. La seule vraie alternative est un reveil par
notification poussee, qui demande un service tiers ; a decider, pas a optimiser.

## Ce qui est bien fait et a conserver

- Aucune commande rejouee apres une reponse ambigue, a tous les niveaux.
- Consentement de capture d'ecran jamais reutilise entre deux sessions.
- Sondage long cote relais, qui explique la remise en 0 ms.
- Controle de geometrie avant chaque geste.

## Perimetre

Les points 1 a 3 touchent le code de l'agent et du pilotage. Les points 4 a 6 touchent la video
et le relais, que la tache Hub T155 reserve a Atlas.
