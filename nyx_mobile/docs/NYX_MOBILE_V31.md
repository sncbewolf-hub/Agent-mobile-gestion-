# NYX Mobile V3.1 — hologramme, chaîne vocale locale, routage corrigé

Version `3.1.0`, en service depuis le 01/12/2026. Corrige les deux défauts constatés sur V3.0.0 :
l'avatar humain est remplacé par un hologramme abstrait, et le mode vocal fonctionne réellement
de bout en bout.

## 1. L'avatar humain a disparu

Plus aucun visage, aucune silhouette, aucune paupière, aucune bouche : la recette vérifie
l'absence des marqueurs `AVATAR_SVG`, `nyxav`, `faceClip`, `mouthg`, `eyeL`, `eyeR`, `class="lid"`
et `nyxblink` dans la coquille servie (contrôle 2).

À la place, une **sphère lumineuse blanche sur fond noir**, dessinée dans un `<canvas>` :

| état | ce que l'on voit |
|---|---|
| repos | noyau qui respire lentement, anneaux qui dérivent |
| écoute | ondes concentriques qui partent du centre, cadencées par le niveau réel du micro |
| réflexion | anneaux accélérés et arc de balayage, noyau qui pulse |
| parole | forme d'onde réelle issue de l'`AnalyserNode` branché sur la voix de NYX |

Quatre anneaux déformés par sommes de sinus, 44 particules en orbite, halo et noyau en
dégradés de gris. Blanc et gris uniquement : audit pixel des captures (écart R/G/B maximal
= 0) et audit des valeurs de couleur des sources. Les icônes PWA reprennent le même motif.

## 2. La chaîne vocale, refaite

### Pourquoi V3.0 ne répondait pas
V3.0 reposait sur l'API `SpeechRecognition` de Chrome Android avec `continuous = true`. Ce
mode est capricieux sur Android : il rend souvent des résultats intermédiaires sans jamais
émettre de résultat final, et il entre en conflit avec la lecture audio en cours. Sans
résultat final, rien n'était jamais envoyé à NYX. Impossible à qualifier sérieusement
depuis ce conteneur : aucun moteur de reconnaissance Google n'est disponible pour un test
automatisé.

### Ce que fait V3.1
Une chaîne entièrement maîtrisée, locale, et testable :

```
micro -> getUserMedia (annulation d'écho, réduction de bruit)
      -> AudioWorklet : sous-échantillonnage 16 kHz, PCM 16 bits, trames toutes les ~21 ms
      -> détecteur d'activité vocale local (seuil adaptatif sur le bruit de fond)
      -> fin de phrase détectée après 0,9 s de silence (réglable 0,6 / 0,9 / 1,3 s)
      -> POST /api/stt : PCM brut, avec 110 ms de contexte avant le début de parole
      -> passerelle -> service NYX-STT (faster-whisper small, int8, 6 fils, boucle locale)
      -> texte -> /api/chat -> réponse -> /api/tts phrase par phrase -> reprise de l'écoute
```

Rien ne sort du tailnet : l'audio est transcrit sur le PC de Sigma et n'est jamais écrit
sur disque. Seules la durée et la longueur du texte entrent dans le journal.

**Interruption** : le micro reste ouvert pendant la réponse. Au-delà d'un seuil plus élevé
(6,5 fois le bruit de fond) tenu 220 ms, après 400 ms de lecture, la parole de NYX est coupée
net. Le bouton « Interrompre » et un appui sur l'hologramme font la même chose.

**Pas de double envoi, pas de blocage** : une phrase prononcée pendant que NYX réfléchit est
mise en attente et envoyée après le tour en cours. La fermeture du panneau libère le micro,
arrête la lecture et vide la file ; la réouverture reconstruit tout.

**Erreurs visibles** : micro refusé, aucun micro, transcription indisponible, rien compris —
chaque cas affiche une phrase claire sous l'hologramme, avec la marche à suivre.

**Test de la chaîne vocale** (menu latéral) : contrôle le contexte sécurisé, l'AudioWorklet,
l'ouverture du micro, capture 2,2 s, mesure le niveau crête, transcrit, interroge la
passerelle, synthétise une phrase, affiche les cinq derniers échanges avec leurs temps, et
copie le rapport. C'est la preuve que Sigma peut produire lui-même sur le Pixel.

## 3. Routage corrigé

Diagnostic mesuré avec `diag_route.py` avant correctif :

| question | routage | outils | résultat rendu |
|---|---|---|---|
| « Bonjour Nyx, présente-toi… » | `native` | `memory_search` | « Vérification non validée : aucun outil… » |
| « Fais le point sur l'état de santé » | `catalog` | aucun | « Diagnostic non valide : aucun outil… » |
| « Merci, c'est tout » | `conversation` | aucun | correct |

Deux corrections dans `nyx_jarvis_agent_bridge.py`, côté pont uniquement, jamais dans le moteur :

1. **routage hors périmètre ou sans outil → conversation simple.** Avant, un refus sec
   (« Cette action n'est pas raccordée au profil Jarvis de consultation »). Après,
   `nyx.answer(use_tools=False)` : aucune exécution, mais une vraie réponse.
2. **avis de vérification vide → conversation simple.** Si des outils ont été tentés et que la
   réponse se réduit à « aucun outil n'a fourni de résultat », NYX reformule en mots.
3. **les messages `system` sont transmis** à `nyx.answer(system_prompt=…)` au lieu d'être
   ignorés. La consigne de brièveté du mode vocal part désormais en message système et n'est
   plus collée à la question de Sigma : elle ne fausse plus la décision de routage.

Aucune permission n'est élargie : `use_tools=False` n'appelle aucun outil.

Résultat mesuré après correctif :

| question | avant | après |
|---|---|---|
| « Bonjour Nyx, qu'est-ce que tu es ? » | avis de vérification vide | « Je suis NYX, le cerveau local principal du système BEWOLF de Sigma, fonctionnant sur PVE2 CT234. » |
| « Fais le point sur l'état de santé » | avis de vérification vide | « Mode sans outil actif. Aucune mesure système récente n'a été exécutée… » |
| « Merci, c'est tout » | correct | « Avec plaisir. N'hésitez pas si vous avez d'autres questions plus tard. » |

## 4. Latence

Mesures réelles sur DESKTOP-BEWOLF, 01/12/2026 :

| étape | V3.0 | V3.1 |
|---|---|---|
| transcription d'une phrase de 3,4 s | — (aucune) | **1,5 à 1,8 s**, en local |
| tour de conversation vocal | 18 à 19 s | **2,7 à 2,9 s** |
| première phrase prononcée | 3,2 à 4,4 s après la réponse | **24 ms** (préchauffage) |
| coquille sur le fil | 22,9 ko | 25,5 ko (gzip, hologramme compris) |

Le gain sur le tour de conversation vient de la consigne de brièveté en message système et du
routage en conversation : NYX ne lance plus une chaîne d'outils pour une question parlée.

Le gain sur la voix vient de deux mécanismes : la passerelle synthétise les deux premières
phrases pendant que le téléphone reçoit encore la réponse, et un **registre des synthèses en
cours** fait que le téléphone *attend* la synthèse déjà lancée au lieu d'en démarrer une
seconde identique. Sans ce registre, la mesure donnait 4 150 ms ; avec, 24 ms.

Bout en bout, de la fin de la phrase de Sigma au premier son de NYX :
0,9 s de silence + 1,6 s de transcription + 2,8 s de réponse + 0,03 s de voix ≈ **5,3 s**.

## 5. Ce qui est en service

| chemin | rôle | SHA256 (début) |
|---|---|---|
| `D:\BEWOLF\app\nyx_mobile\static\index.html` | coquille V3.1 | `5D7A35A7…` |
| `D:\BEWOLF\app\nyx_mobile\nyx_mobile_gateway.py` | passerelle | `39756C37…` |
| `D:\BEWOLF\app\nyx_stt\nyx_stt_service.py` | transcription locale | `C3E002F2…` |
| `D:\BEWOLF\app\nyx_jarvis_agent_bridge.py` | pont, après correctifs | `1468011A…` |

Tâches planifiées : `NYX-Mobile-Gateway`, `NYX-Mobile-STT` (nouvelle), `NYX-Jarvis-Bridge`,
`NYX-Doc-Api`, `NYX-Jarvis-Tunnel` — toutes en marche.

Environnement de transcription : `D:\BEWOLF\runtime\stt-venv` (faster-whisper 1.2.1,
ctranslate2 4.9.1), modèle `small` int8 dans `D:\BEWOLF\runtime\stt-models`. Jeton local
`D:\BEWOLF\config\nyx-mobile\stt.token`, jamais transmis au téléphone ni au Hub.

Les empreintes des quatre fichiers versionnés ici sont identiques à celles des fichiers en
service : ce qui tourne est exactement ce qui est dans le dépôt.

## 6. Retour arrière

```powershell
$B = 'D:\BEWOLF\backup\nyx-mobile-v31-pre-20261201_101005'
Copy-Item "$B\static\*" 'D:\BEWOLF\app\nyx_mobile\static' -Force
Copy-Item "$B\nyx_mobile_gateway.py","$B\make_icons.py" 'D:\BEWOLF\app\nyx_mobile' -Force
Copy-Item "$B\nyx_jarvis_agent_bridge.py" 'D:\BEWOLF\app' -Force
Disable-ScheduledTask -TaskName 'NYX-Mobile-STT'; Stop-ScheduledTask -TaskName 'NYX-Mobile-STT'
Stop-ScheduledTask -TaskName 'NYX-Mobile-Gateway'; Start-ScheduledTask -TaskName 'NYX-Mobile-Gateway'
Stop-ScheduledTask -TaskName 'NYX-Jarvis-Bridge';  Start-ScheduledTask -TaskName 'NYX-Jarvis-Bridge'
```

La sauvegarde contient le pont tel qu'il était avant les correctifs. Les scripts de correctif
restent lisibles dans `D:\BEWOLF\quality\nyx_mobile\v31_transfer\` : `patch_bridge_route.py`,
`patch_bridge_route2.py`, `patch_gateway_brief.py`, `patch_gateway_tts_wait.py`. Tous sont
idempotents et refusent d'agir s'ils ne retrouvent pas le motif exact.

## 7. Recette

`node tests/recette_v31.mjs` — 33 contrôles, tous verts. Un Chromium au format Pixel reçoit un
faux micro alimenté par un fichier WAV contenant six prises de parole séparées par des
silences ; tout le reste est réel : détection de fin de phrase, envoi PCM, tour de
conversation, synthèse, reprise de l'écoute, interruption, fermeture et réouverture.

Contrôles notables : **cinq échanges vocaux consécutifs sans aucune intervention** (contrôle 9),
une transcription par prise de parole sans double envoi (10), PCM 16 bits de la bonne taille
(11), reprise automatique de l'écoute (14), aucune capture résiduelle après fermeture (23),
réouverture fiable (24), hologramme réellement animé (4), absence totale de couleur (5, 18, 32).

## 8. Limites, dites franchement

1. **La recette d'usage réel sur le Pixel reste à faire par Sigma.** La passerelle téléphone
   bloque les écrans de navigateur et toute capture : je prouve l'accès réseau et le contenu
   servi depuis le Pixel, pas le rendu ni le micro physique. Le « Test de la chaîne vocale »
   du menu latéral est fait pour que Sigma produise cette preuve en un geste.
2. **Toujours pas de flux de jetons.** Le moteur tourne sur PVE2 CT234, atteint par un appel
   SSH qui rend la réponse d'un bloc. Un vrai streaming demanderait de retoucher le transport
   du fournisseur, hors périmètre. L'affichage progressif reste un rendu côté téléphone.
3. **L'anti-écho est textuel et énergétique**, pas acoustique. L'annulation d'écho du
   navigateur fait le gros du travail ; si le haut-parleur du Pixel renvoie trop de signal,
   le réglage « Interrompre NYX à la voix » se désactive et le bouton prend le relais.
4. **`speakable()` côté passerelle ne traite pas le marqueur `[REDACTED:…]`** alors que le
   client le remplace par « adresse masquée ». Si une réponse en contient un, le préchauffage
   rate le cache pour cette phrase : une synthèse de plus, rien de cassé.
5. **Le texte lu à voix haute part chez Microsoft** (edge-tts), comme avant. La transcription,
   elle, est désormais entièrement locale.
