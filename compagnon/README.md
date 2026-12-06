# Compagnon 1.0

Application Android de loisir : **un seul personnage**, entierement modifiable, qui parle
avec un cerveau **Qwen** que tu heberges ou que tu appelles en ligne.

Elle est **separee de l'agent Atlas Mobile** de ce depot : autre package
(`corp.bewolf.compagnon`), autre keystore, autre base de donnees, aucune permission de
lecture des notifications, des SMS ou de l'ecran, aucun echange avec le Hub ni avec le relais.
Desinstaller l'une ne touche pas l'autre.

## Ce que fait l'application

| Ecran | Contenu |
|---|---|
| Conversation | Avatar plein ecran, bulles, clavier, bouton micro (dictee), voix de synthese |
| Personnage | Nom, image, premiere phrase, caractere, ce qu'elle sait de toi, voix, cerveau, memoire |

- **Un personnage unique**, pas de galerie : tout ce qui le definit tient dans l'ecran Personnage.
- **Choisir un modele qui ne raisonne pas.** Mesures sur le lab, meme question, meme prompt :

  | Modele | Delai | Resultat |
  |---|---|---|
  | `qwen3:4b` | 15,7 s | 512 jetons de raisonnement, **texte vide** |
  | `qwen3:4b` + `think:false`, `/no_think`, `reasoning_effort`, `chat_template_kwargs` | 8 a 16 s | raisonnement quand meme, en anglais |
  | `qwen2.5vl:3b` | **1,3 a 2,7 s** a chaud | reponse en francais, dans le personnage |

  L'endpoint compatible OpenAI d'Ollama ignore `think`. La parade n'est pas un reglage :
  c'est le choix du modele. D'ou le defaut `qwen2.5vl:3b`. Si une reponse arrive malgre
  tout vide, le raisonnement est affiche plutot qu'une bulle vide.
- **Modeles « thinking »** : le raisonnement rendu entre `<think>` et `</think>` par qwen3 ou
  gpt-oss est retire avant affichage et avant lecture a voix haute.
- **Memoire** : la conversation est conservee sur le telephone ; le modele peut demander de
  retenir un fait durable en terminant sa reponse par une ligne `[MEMO] ...`. Ces faits sont
  reinjectes dans le prompt systeme a chaque tour, et la ligne `[MEMO]` n'est ni affichee ni lue.
- **Voix** : synthese et dictee par les moteurs du telephone. Le micro ne s'ouvre que sur appui.
- **Vie privee** : rien ne sort du telephone sauf la requete envoyee au serveur du modele que
  tu as configure. Pas de compte, pas de sauvegarde cloud (`allowBackup="false"`).

## Configurer le cerveau

L'application parle le protocole « chat completions » compatible OpenAI. Fonctionnent tels quels :

| Cerveau | Adresse a saisir | Modele |
|---|---|---|
| Ollama sur DESKTOP-BEWOLF (valeurs par defaut) | `http://192.168.1.5:11434/v1/chat/completions` | `qwen2.5vl:3b` |
| Le meme depuis l'exterieur, par Tailscale | `http://100.96.75.126:11434/v1/chat/completions` | `qwen2.5vl:3b` |
| llama.cpp (`llama-server`) | `http://<ip>:8080/v1/chat/completions` | nom charge par le serveur |
| LM Studio | `http://<ip>:1234/v1/chat/completions` | nom affiche par LM Studio |
| DashScope (Alibaba, Qwen officiel) | `https://dashscope-intl.aliyuncs.com/compatible-mode/v1/chat/completions` | `qwen-plus` + cle d'API |
| OpenRouter | `https://openrouter.ai/api/v1/chat/completions` | `qwen/qwen-2.5-72b-instruct` + cle |

Pour Ollama en local, le serveur doit ecouter sur le reseau et non seulement sur
`127.0.0.1` : variable `OLLAMA_HOST=0.0.0.0`, puis autoriser le port 11434 dans le pare-feu.
Le bouton **Tester le cerveau** de l'ecran Personnage fait un aller-retour reel et affiche
la reponse ou l'erreur exacte.

Le HTTP en clair est autorise pour les serveurs du reseau local ; une cle d'API ne doit
donc etre saisie que pour une adresse en `https`.

## Construire

```powershell
cd <depot>\compagnon
.\build.ps1
```

Pour que l'application porte le visage et le nom de ton personnage :

- **icone** : pose une image carree nommee `icone.png` dans `compagnon\` avant le build
  (512x512 convient). Elle remplace le dessin par defaut sur l'ecran d'accueil. Sans elle,
  l'icone dessinee est utilisee. L'image reste sur ton PC, elle n'est pas versionnee.
- **nom affiche** : change `app_name` dans `res\values\strings.xml`.
- **avatar de l'ecran** : il se choisit dans l'application, sans rebuild.

Meme chaine que l'agent Atlas (javac + d8 + aapt2 + zipalign + apksigner) et meme SDK
(`D:\BEWOLF_TOOLS\atlas-mobile-sdk`). Le keystore `compagnon.keystore` est cree au premier
build et doit etre conserve : sans lui, plus de mise a jour sur place. L'APK sort dans
`build\compagnon-1.0.apk`, installable avec les outils existants (`tools\serve_apk.py`,
`tools\install_apk.py`).

## Verifier sans telephone

```sh
./verifier.sh
```

1. 70 verifications JVM de la logique pure : JSON, bornes du personnage, prompt systeme,
   construction de la requete, lecture des trois formes de reponse, extraction des `[MEMO]`.
2. Compilation des classes Android contre des stubs d'API (`tests/stubs`), qui attrape les
   symboles absents et les types incoherents. Elle ne remplace pas la compilation contre le
   vrai `android.jar`, faite par `build.ps1`.

## Contenu

| Chemin | Role |
|---|---|
| `src/.../Json.java` | Lecture et ecriture JSON minimales, sans dependance |
| `src/.../Persona.java` | Le personnage : identite, voix, cerveau, bornes des reglages |
| `src/.../Turn.java` | Un tour de conversation |
| `src/.../Brain.java` | Prompt systeme, fenetre d'historique, requete, reponse, memoire |
| `src/.../BrainCall.java` | Appel HTTP hors du fil principal, erreurs lisibles |
| `src/.../Store.java` | SQLite : conversation bornee a 600 tours, faits dedupliques, personnage |
| `src/.../Voice.java` | Synthese vocale et dictee |
| `src/.../ChatActivity.java` | Ecran de conversation |
| `src/.../PersonaActivity.java` | Ecran Personnage |
| `tests/CompagnonTest.java` | Les 70 verifications |
| `tests/stubs/` | Stubs d'API Android pour la verification hors SDK |
| `build.ps1` | Chaine de construction, tests JVM inclus |

## Limites connues de la 1.0

- Reponse non diffusee au fil de l'eau : la bulle apparait quand le modele a fini.
- Avatar fixe : image unique, sans animation ni Live2D.
- Un seul personnage par installation, c'est le but ; il se modifie, il ne se duplique pas.
- Aucune verification sur telephone n'a encore ete faite : l'APK n'a pas ete construit.
