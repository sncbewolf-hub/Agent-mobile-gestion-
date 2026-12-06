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

Par defaut, l'application parle a Ollama dans **son protocole natif** (`/api/chat`), parce
que c'est le seul ou la reflexion du modele se coupe vraiment et ou la taille du contexte
se demande par requete. Mesures faites sur DESKTOP-BEWOLF (deux T600 de 4 Go), memes
questions, meme prompt :

| Chemin | Delai moyen | Resultat |
|---|---|---|
| `/v1/chat/completions` (compatible OpenAI) | 12 s | 300 jetons de raisonnement, **texte vide** |
| **`/api/chat` + `think: false` + `num_ctx: 4096`** | **1,9 s** | 5 reponses sur 5, aucune vide |

Reglages par defaut :

| Reglage | Valeur |
|---|---|
| Adresse | `http://192.168.1.5:11434/api/chat` |
| Modele | `nova` |
| Contexte | 4096 |
| Longueur de reponse | 300 jetons |

`nova` est un modele Ollama cree sur le lab a partir de
`hf.co/HauhauCS/Gemma-4-E4B-Uncensored-HauhauCS-Aggressive:Q4_K_M`, avec `num_ctx 4096` et
`num_gpu 99` : ainsi ses 4,99 Go tiennent **entierement en VRAM**, repartis sur les deux
cartes, et le debit passe de 7 a 28 jetons/s. Le recreer ailleurs :

```powershell
$c = @{ model='nova'; from='hf.co/HauhauCS/Gemma-4-E4B-Uncensored-HauhauCS-Aggressive:Q4_K_M';
        parameters=@{ num_ctx=4096; num_gpu=99; temperature=0.8 }; stream=$false } | ConvertTo-Json -Depth 6
Invoke-RestMethod -Uri 'http://127.0.0.1:11434/api/create' -Method Post -Body $c -ContentType 'application/json'
```

Pour un serveur qui n'est pas Ollama (vLLM, DashScope, OpenRouter), decocher **Serveur
Ollama, protocole natif** dans l'ecran Personnage et donner l'adresse en
`/v1/chat/completions` ; l'application repasse alors au format compatible OpenAI.

**Choisir un modele qui ne raisonne pas.** Mesures sur le lab, meme question :

| Modele | Delai | Resultat |
|---|---|---|
| `qwen3:4b` | 15,7 s | texte vide, tout en raisonnement |
| `Huihui-LFM2.5-8B-A1B-abliterated` Q5 (MoE) | 12 a 21 s | 1 200 car. de raisonnement avant la reponse |
| `lfm2.5:8b-a1b-bewolf` | 3 s | texte vide |
| **`nova` (Gemma-4-E4B-Uncensored)** | **1,9 s** | reponse directe, ton libre |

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
