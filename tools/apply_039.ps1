# Recupere les sources 0.39 depuis le depot et applique les correctifs cibles sur la
# copie 0.38 du staging. Idempotent : relancable sans effet de bord.
param([string]$ref='ccr-8e8be66f-okv6pj')
# $ref : nom de branche ou SHA de commit. Un SHA evite le cache CDN de raw.githubusercontent.
$ErrorActionPreference='Stop'
$raw="https://raw.githubusercontent.com/sncbewolf-hub/Agent-mobile-gestion-/$ref"
$dst='D:\BEWOLF_TANIERE\work\atlas-mobile\staging\agent-local-039'
if(!(Test-Path $dst)){ throw "Staging absent : $dst" }
New-Item -ItemType Directory -Force "$dst\tests" | Out-Null

$files=@(
 @('app/AndroidManifest.xml','AndroidManifest.xml'),
 @('app/build.ps1','build.ps1'),
 @('tests/WatchLogicTest.java','tests\WatchLogicTest.java'),
 @('app/src/corp/bewolf/atlasmobile/WatchLogic.java','src\corp\bewolf\atlasmobile\WatchLogic.java'),
 @('app/src/corp/bewolf/atlasmobile/WatchStore.java','src\corp\bewolf\atlasmobile\WatchStore.java'),
 @('app/src/corp/bewolf/atlasmobile/WatchListener.java','src\corp\bewolf\atlasmobile\WatchListener.java'),
 @('app/src/corp/bewolf/atlasmobile/SmsWatcher.java','src\corp\bewolf\atlasmobile\SmsWatcher.java'),
 @('app/src/corp/bewolf/atlasmobile/WatchAgent.java','src\corp\bewolf\atlasmobile\WatchAgent.java'),
 @('app/src/corp/bewolf/atlasmobile/ConfirmReceiver.java','src\corp\bewolf\atlasmobile\ConfirmReceiver.java'),
 @('app/src/corp/bewolf/atlasmobile/WatchActivity.java','src\corp\bewolf\atlasmobile\WatchActivity.java'),
 @('app/src/corp/bewolf/atlasmobile/AtlasAssist.java','src\corp\bewolf\atlasmobile\AtlasAssist.java'),
 @('app/res/xml/atlas_accessibility.xml','res\xml\atlas_accessibility.xml')
)
# Les fichiers de pilotage remplaces en 0.42 gardent leur version precedente a cote.
# La copie du fichier de ressources reste hors de res\ : aapt2 refuse tout fichier etranger.
$stray=Join-Path $dst 'res\xml\atlas_accessibility.xml.before-042'
if(Test-Path $stray){ Move-Item $stray (Join-Path $dst 'atlas_accessibility.xml.before-042') -Force }
foreach($keep in @(@('src\corp\bewolf\atlasmobile\AtlasAssist.java','src\corp\bewolf\atlasmobile\AtlasAssist.java.before-042'),
                   @('res\xml\atlas_accessibility.xml','atlas_accessibility.xml.before-042'))){
  $current=Join-Path $dst $keep[0]; $copy=Join-Path $dst $keep[1]
  if((Test-Path $current) -and !(Test-Path $copy)){ Copy-Item $current $copy }
}
foreach($f in $files){
  $url="$raw/"+$f[0]; $out=Join-Path $dst $f[1]
  $response=Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 30
  if($response.StatusCode -ne 200){ throw "Telechargement refuse : $url" }
  [System.IO.File]::WriteAllText($out,$response.Content,(New-Object System.Text.UTF8Encoding $false))
  Write-Output ("recupere {0,-52} {1,6} octets" -f $f[1],$response.Content.Length)
}

# --- correctifs cibles sur GatewayService.java (copie 0.38) ---
$path=Join-Path $dst 'src\corp\bewolf\atlasmobile\GatewayService.java'
$backup="$path.before-039"
if(!(Test-Path $backup)){ Copy-Item $path $backup }
$text=[System.IO.File]::ReadAllText($backup)

$patches=@(
 @('version annoncee','"0.38-live-rotation"','"0.43-agent-local"'),
 @('resultat network capturable','return new JSONObject().put("wifi",lp==null?"absent":lp.toString())','JSONObject answer=new JSONObject().put("wifi",lp==null?"absent":lp.toString())'),
 @('fusion de la reponse agent',".put(`"video_authorizations`",VideoAutomation.confirmations);}",".put(`"video_authorizations`",VideoAutomation.confirmations);`n            JSONObject agent=WatchAgent.handle(this,p);`n            if(agent!=null)answer.put(`"agent`",agent);`n            return answer;}"),
 @('champ de reprise','volatile boolean alive=false,screen=false;',"volatile boolean alive=false,screen=false;`n    volatile boolean resumePending=true;"),
 @('marque de reprise reseau','void markDisconnected(){',"void markDisconnected(){`n        resumePending=true;"),
 @('tick agent dans la boucle','JSONObject c=r.optJSONObject("command");',"WatchAgent.tick(this,resumePending);resumePending=false;`n                JSONObject c=r.optJSONObject(`"command`");")
)
foreach($p in $patches){
  $count=([regex]::Matches($text,[regex]::Escape($p[1]))).Count
  if($count -lt 1){ throw ("Ancre introuvable pour le correctif : "+$p[0]) }
  $text=$text.Replace($p[1],$p[2])
  Write-Output ("correctif {0,-28} {1} occurrence(s)" -f $p[0],$count)
}
[System.IO.File]::WriteAllText($path,$text,(New-Object System.Text.UTF8Encoding $false))

# --- correctif cible sur ScreenStreamService.java : image de confirmation plus rapide ---
$video=Join-Path $dst 'src\corp\bewolf\atlasmobile\ScreenStreamService.java'
$videoBackup="$video.before-042"
if(!(Test-Path $videoBackup)){ Copy-Item $video $videoBackup }
$vtext=[System.IO.File]::ReadAllText($videoBackup)
$anchor='KEY_REPEAT_PREVIOUS_FRAME_AFTER,1_000_000L'
if(([regex]::Matches($vtext,[regex]::Escape($anchor))).Count -ne 1){ throw 'Ancre de repetition d image introuvable ou multiple' }
$vtext=$vtext.Replace($anchor,'KEY_REPEAT_PREVIOUS_FRAME_AFTER,250_000L')
# L'horodatage de l'encodeur ne suit pas l'heure reelle sur ce telephone (mesure : plusieurs
# secondes de retard apres un ecran fixe). Chaque image part avec l'horloge monotone du
# telephone a sa sortie de l'encodeur, comparable a l'instant de fin d'un geste.
$stamp='uplink.frame(parameterSets,encoded,key,info.presentationTimeUs,'
if(([regex]::Matches($vtext,[regex]::Escape($stamp))).Count -ne 1){ throw 'Ancre d horodatage introuvable ou multiple' }
$vtext=$vtext.Replace($stamp,'uplink.frame(parameterSets,encoded,key,System.nanoTime()/1000L,')
[System.IO.File]::WriteAllText($video,$vtext,(New-Object System.Text.UTF8Encoding $false))
Write-Output 'correctif repetition d image 1 s -> 250 ms : 1 occurrence'

# --- verifications apres correctifs ---
$final=[System.IO.File]::ReadAllText($path)
$expected=@('"0.43-agent-local"','JSONObject answer=new JSONObject()','WatchAgent.handle(this,p)',
            'WatchAgent.tick(this,resumePending)','volatile boolean resumePending=true;','return answer;}')
foreach($e in $expected){ if($final.IndexOf($e) -lt 0){ throw "Verification echouee : $e absent" } }
if($final.IndexOf('0.38-live-rotation') -ge 0){ throw 'Version 0.38 encore annoncee' }
Write-Output 'GatewayService.java : 6 correctifs appliques et verifies'
Write-Output ('reference 0.38 conservee : '+$backup)
