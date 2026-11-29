# Procedure de deploiement — agent local Pixel A

## Prerequis

| Element | Valeur constatee le 29/11/2026 |
|---|---|
| Appareil | Pixel A, Android 17 (`17 (CP3A.261005.005)`), identifiant passerelle `545ecd34-7317-438a-8a80-389577664f07` |
| Application | `corp.bewolf.atlasmobile`, etiquetee « Pilotage Pixel A » |
| PC de construction | `DESKTOP-BEWOLF`, SDK local `D:\BEWOLF_TOOLS\atlas-mobile-sdk` (JDK 21, build-tools android-15, `android-35-ext15\android.jar`) |
| Python de l'operateur | `C:\Users\Bewolf\AppData\Local\Programs\Python\Python312\python.exe` |
| Staging | `D:\BEWOLF_TANIERE\work\atlas-mobile\staging\agent-local-039` |
| Keystore | `staging\pilotage-h264-034-recovery\debug.keystore` — **obligatoirement le meme que la 0.38** |
| Relais | `https://desktop-bewolf.tailc4a658.ts.net:10000`, Funnel actif |

Pas d'ADB, pas de Wi-Fi obligatoire : le telephone telecharge l'APK par son navigateur et le
pilotage accessibilite valide les boites de dialogue.

## 1. Preparer le staging et appliquer les correctifs

```powershell
$sha  = '<SHA du commit a deployer>'
$src  = 'D:\BEWOLF_TANIERE\work\atlas-mobile\staging\pilotage-h264-038-fluidity'
$dst  = 'D:\BEWOLF_TANIERE\work\atlas-mobile\staging\agent-local-039'
# Premiere fois seulement : partir de la 0.38 sans son dossier build
New-Item -ItemType Directory -Force $dst | Out-Null
Copy-Item "$src\*" $dst -Recurse -Force -Exclude 'build'
Remove-Item "$dst\build" -Recurse -Force -ErrorAction SilentlyContinue

# Sources de l'agent + correctifs cibles sur GatewayService.java (idempotent)
$raw = "https://raw.githubusercontent.com/sncbewolf-hub/Agent-mobile-gestion-/$sha"
$r = Invoke-WebRequest -Uri "$raw/tools/apply_039.ps1" -UseBasicParsing
[System.IO.File]::WriteAllText("$dst\apply_039.ps1", $r.Content, (New-Object System.Text.UTF8Encoding $false))
powershell -NoProfile -ExecutionPolicy Bypass -File "$dst\apply_039.ps1" -ref $sha
```

Passer un **SHA de commit** et non un nom de branche : `raw.githubusercontent.com` sert une
copie en cache pendant quelques minutes, ce qui ferait reconstruire une version precedente.

`apply_039.ps1` repart systematiquement de `GatewayService.java.before-039`, verifie ses six
ancres et refuse de continuer si l'une manque.

## 2. Construire

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File "$dst\build.ps1"
```

Huit etapes : tests JVM de la logique de detection, compilation Android, dex, ressources,
assemblage, signature, verification de signature, empreinte. Les tests JVM passent avant la
compilation Android : un echec arrete la construction.

Resultat : `$dst\build\agent-pixel-0.40-agent-local.apk`.

## 3. Verifier que le certificat est identique a la version installee

```powershell
$jdk = 'D:\BEWOLF_TOOLS\atlas-mobile-sdk\jdk-21.0.13+9\bin'
$bt  = 'D:\BEWOLF_TOOLS\atlas-mobile-sdk\android-15'
& "$jdk\java.exe" -jar "$bt\lib\apksigner.jar" verify --print-certs <apk> | Select-String 'SHA-256 digest'
```

Les deux empreintes doivent etre egales (`a2f2eb6ceeb6ab784494deec38274a3cfccdf4d95b64d7767ef2e5568ec7837c`).
Un autre certificat ferait refuser la mise a jour sur place par Android, et le telephone
perdrait l'autorisation d'accessibilite et l'acces aux notifications.

## 4. Deployer

Ecran du Pixel **deverrouille** et pilotage actif (`pilotage_state` vaut `ready`).

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File "$w\deploy_apk.ps1" `
  -Apk "$dst\build\agent-pixel-0.40-agent-local.apk" -Version '0.40-agent-local'
```

Le script enchaine : ajout d'une route de telechargement temporaire, serveur local a jeton
unique (3 telechargements, 30 minutes), etat avant, installation pilotee, retrait de la route,
arret du serveur, etat apres.

**Point critique.** Utiliser `tailscale funnel --set-path`, jamais `tailscale serve --set-path`.
La variante `serve` retire le Funnel du port 10000, c'est-a-dire le canal public du pilotage
24/24 ; constate le 29/11/2026, remis en etat par
`tailscale funnel --bg --https=10000 --set-path / http://127.0.0.1:8791`. `deploy_apk.ps1`
verifie l'etat du Funnel avant et apres, et le restaure de lui-meme si besoin.

## 5. Verifier apres installation

```powershell
& $py -c "import gateway_cli as g,json;d='545ecd34-7317-438a-8a80-389577664f07';print(json.dumps(g.command(d,'network',{}),ensure_ascii=False,indent=1))"
```

Attendu : `build` a jour, `pilotage_state` `ready`, `accessibility_bound` vrai,
`local_watch.listener_connected` vrai, `local_watch.schema` 2, `local_watch.migration`
`migrated_1_to_2` a la premiere mise a jour depuis la 0.38.

## 6. Reglages a faire sur le telephone

Ecran « Pilotage Pixel A » puis « VEILLE : MAILS ET MESSAGES ».

1. « Autoriser l'acces aux notifications » si l'ecoute Android n'est pas connectee.
2. « SMS : detecter la reception » puis « Autoriser les SMS » — Android demande
   `RECEIVE_SMS` et `READ_SMS`. Un refus laisse la detection SMS par notification seule.
3. Cocher les applications a suivre, ou « Toutes les applications ».
4. « Autoriser l'envoi des titres au Hub » reste **decoche** si seuls les compteurs doivent
   sortir du telephone.
5. « Confirmer sur le telephone avant d'ouvrir une application » reste coche.

## Retour arriere

L'APK 0.38 est conserve :
`staging\pilotage-h264-038-fluidity\build\pilotage-pixel-0.38-live-rotation.apk`
(SHA256 `478C495A666C54B76AB948E2A61661F55B652AD2CC33BC3530AA4D947BBF9E06`).
Android refuse une installation de `versionCode` inferieur sur place : desinstaller d'abord
l'application, ce qui **efface le journal local et l'appairage**, puis redeployer la 0.38 avec
la meme procedure et refaire l'appairage. La base de la 0.40 n'est pas relue par la 0.38 :
le schema 2 lui ferait lever `IllegalStateException`. Le retour arriere n'a pas ete execute,
il n'est donc pas verifie.
