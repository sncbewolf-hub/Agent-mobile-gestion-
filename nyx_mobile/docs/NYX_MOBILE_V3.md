# NYX Mobile V3 — application noire et blanche, avatar animé, mode vocal continu

Version `3.0.0`. Remplace l'interface V2 de la PWA NYX servie au Pixel A.
Le moteur NYX, sa mémoire, Jarvis, Commander, les agents et les outils ne sont pas modifiés :
V3 ne touche que la passerelle mobile et la coquille applicative.

## 1. Chaîne réelle (inchangée)

```
Pixel A (Chrome / PWA installée)
  └─ Tailscale, tailnet uniquement, jamais Funnel
      └─ tailscale serve  https://desktop-bewolf.tailc4a658.ts.net:7443
          └─ nyx_mobile_gateway.py   127.0.0.1:18797   (boucle locale seulement)
              ├─ nyx_jarvis_agent_bridge.py  127.0.0.1:18794  → moteur NYX + outils
              └─ edge-tts (voix féminines françaises)
```

Protections conservées telles quelles :

* écoute sur la boucle locale seulement ; seul `tailscaled` l'atteint ;
* identité = en-tête `Tailscale-User-Login` posé par `tailscale serve`, vérifié contre
  `D:\BEWOLF\config\nyx-mobile\allowed_logins.txt` ; sans lui, 401 ;
* le jeton du pont reste sur le PC, le téléphone ne voit aucun secret ;
* liste fixe de fichiers servis (pas de traversée de chemin), corps bornés, journal d'accès
  sans contenu de message ;
* `/api/feedback` continue d'alimenter l'apprentissage, toujours avec `validated: false`.

## 2. Ce que V3 ajoute

### Interface
* Noir, blanc et gris uniquement. Aucune couleur dans les sources (audit automatique, contrôle 36).
* Avatar féminin monochrome vectoriel : clignement, respiration, micro-saccades du regard,
  bouche pilotée par l'amplitude réelle de la voix (Web Audio `AnalyserNode`), anneaux réactifs.
* Menu latéral : recherche, nouvelle discussion, projets, historique groupé par date,
  renommage, déplacement vers un projet, copie, suppression, paramètres.
* Composeur : pièce jointe texte, catalogue des outils de l'agent, dictée, envoi / arrêt.
* Affichage progressif des réponses, puis rendu Markdown final ; copie, régénération,
  lecture audio, 👍/👎 sous chaque réponse.
* Plein écran : `display: standalone`, thème noir. `name`, `short_name`, `start_url` et `scope`
  sont inchangés, donc le raccourci NYX du Pixel A est conservé.

### Mode vocal continu
* Reconnaissance `continuous` + `interimResults`, relance automatique à chaque fin de segment ;
  pas d'appui sur le micro entre deux phrases, une pause de 850 ms vaut fin de tour.
* Interruption : la parole de NYX est coupée dès que Sigma parle (deux mots au moins, après
  650 ms de lecture, et seulement si le texte entendu n'est pas l'écho de ce que NYX dit),
  ou par le bouton « Interrompre », ou en touchant l'avatar.
* Garde anti-écho : comparaison normalisée du texte entendu avec le segment en cours de lecture.
* Micro coupable à tout moment ; micro ouvert pendant la réponse réglable dans les paramètres.

### Latence
* Synthèse découpée en phrases (≤ 190 caractères) : la voix démarre sur la première phrase
  pendant que les suivantes sont déjà en cours de synthèse (deux segments d'avance).
* Cache mémoire des synthèses (48 entrées, 8 Mio) : réécouter une réponse est instantané.
* Compteurs de débit séparés par usage : le mode vocal émet une requête de voix par phrase et
  ne consomme plus le budget de conversation.
* gzip sur les ressources texte : la coquille passe de 74 595 à ~22 900 octets sur le fil.
* Tout l'état conversationnel est local (`localStorage`) : aucun aller-retour réseau pour
  ouvrir, chercher, renommer ou supprimer une discussion.

## 3. Limite connue, dite franchement

Le pont `nyx_jarvis_agent_bridge.py` accepte `stream: true` mais ne produit pas de flux
incrémental : il attend la réponse complète puis l'envoie en un seul morceau (keepalives
toutes les 8 s). **L'affichage progressif de V3 est donc un rendu progressif côté téléphone,
pas un streaming jeton par jeton depuis le modèle.** Le temps avant le premier mot dépend du
moteur, pas de l'interface. Rendre le flux réellement incrémental demande une évolution du
pont et du fournisseur, hors périmètre de cette mission.

## 4. Fichiers

| Chemin sur DESKTOP-BEWOLF | Rôle |
|---|---|
| `D:\BEWOLF\app\nyx_mobile\nyx_mobile_gateway.py` | passerelle V3 |
| `D:\BEWOLF\app\nyx_mobile\static\index.html` | coquille complète (interface, avatar, voix) |
| `D:\BEWOLF\app\nyx_mobile\static\sw.js` | service worker, cache `nyx-shell-3.0.0` |
| `D:\BEWOLF\app\nyx_mobile\static\manifest.json` | manifeste PWA noir |
| `D:\BEWOLF\app\nyx_mobile\static\icon.svg` / `icon-192.png` / `icon-512.png` | icônes monochromes |
| `D:\BEWOLF\app\nyx_mobile\tools.json` | catalogue lisible des outils (affichage seul) |
| `D:\BEWOLF\app\nyx_mobile\make_icons.py` | générateur d'icônes, sans dépendance |

Service Windows : tâche planifiée `NYX-Mobile-Gateway`
(`D:\BEWOLF\runtime\.venv\Scripts\pythonw.exe -u nyx_mobile_gateway.py`, dossier `D:\BEWOLF\app\nyx_mobile`).

## 5. Rafraîchissement automatique du cache PWA

Trois mécanismes se complètent :

1. le service worker porte le numéro de version dans le nom du cache, appelle `skipWaiting()`
   à l'installation et `clients.claim()` à l'activation, et supprime les caches précédents ;
2. la page enregistre le worker, demande `reg.update()` au chargement puis toutes les 15 min,
   et se recharge une fois sur `controllerchange` ;
3. `/api/whoami` renvoie la version du serveur ; si elle diffère de celle de la page chargée,
   la page se recharge d'elle-même.

Aucune action manuelle de Sigma n'est nécessaire. Si le Pixel affichait encore l'ancienne
interface, fermer puis rouvrir l'application suffit.

## 6. Retour arrière

```powershell
$B = 'D:\BEWOLF\backup\nyx-mobile-v3-pre-20261201_064540'
Copy-Item "$B\static\*" 'D:\BEWOLF\app\nyx_mobile\static' -Force
Copy-Item "$B\nyx_mobile_gateway.py","$B\make_icons.py" 'D:\BEWOLF\app\nyx_mobile' -Force
Stop-ScheduledTask -TaskName 'NYX-Mobile-Gateway'; Start-ScheduledTask -TaskName 'NYX-Mobile-Gateway'
```

La sauvegarde contient aussi `nyx_jarvis_agent_bridge.py` tel qu'il était avant la mission
(il n'a pas été modifié). Empreintes SHA256 dans la note Hub de livraison.

## 7. Recette

`node tests/recette_v3.mjs` lance Chromium au format Pixel contre une passerelle bouchonnée
et exécute 38 contrôles : rendu, absence totale de couleur (audit pixel et audit des sources),
affichage progressif, actions de message, menu latéral complet, pièces jointes, outils,
overlay vocal, animation de l'avatar, garde anti-écho, interruption, persistance,
service worker, manifeste, fluidité.
