# Deploiement d'un APK sur le Pixel A, sans ADB et sans Wi-Fi obligatoire.
#
# Important : utiliser "tailscale funnel --set-path" et non "tailscale serve --set-path".
# La variante "serve" retire le Funnel du port 10000, c'est-a-dire le canal public du
# pilotage 24/24 ; la variante "funnel" ajoute la route en conservant l'exposition.
#
# Usage : deploy_apk.ps1 -Apk <chemin> -Version <version attendue>
param(
  [Parameter(Mandatory=$true)][string]$Apk,
  [Parameter(Mandatory=$true)][string]$Version,
  [string]$Python='C:\Users\Bewolf\AppData\Local\Programs\Python\Python312\python.exe',
  [string]$Work='D:\BEWOLF_TANIERE\work\atlas-mobile'
)
$ErrorActionPreference='Stop'
if(!(Test-Path $Apk)){ throw "APK absent : $Apk" }
$name="agent-mobile-$Version.apk"
$urlFile="$Work\private\update-url.txt"
Set-Location $Work

function Funnel-State { (& tailscale serve status) -join "`n" }
$before=Funnel-State
if($before -notmatch 'ts\.net:10000'){ throw "Route 10000 absente : etat inattendu, deploiement annule" }

Write-Output '--- 1/6 route de telechargement temporaire ---'
& tailscale funnel --bg --https=10000 --set-path /atlas-update http://127.0.0.1:18905 | Out-Null
if((Funnel-State) -notmatch '(?s)ts\.net:10000 \(Funnel on\)'){
  & tailscale funnel --bg --https=10000 --set-path / http://127.0.0.1:8791 | Out-Null
  throw 'Le Funnel du port 10000 a ete retire : restauration tentee, deploiement annule'
}

$server=$null
try {
  Write-Output '--- 2/6 serveur de mise a jour (jeton unique, 3 telechargements, 30 min) ---'
  Get-CimInstance Win32_Process -Filter "Name='python.exe'" |
    Where-Object { $_.CommandLine -like '*serve_apk.py*' } |
    ForEach-Object { Stop-Process -Id $_.ProcessId -Force }
  Remove-Item $urlFile -ErrorAction SilentlyContinue
  $server=Start-Process -FilePath $Python -PassThru -WindowStyle Hidden `
    -ArgumentList @("$Work\serve_apk.py",$Apk,$name,$urlFile) `
    -RedirectStandardOutput "$Work\private\serve-deploy.log" `
    -RedirectStandardError "$Work\private\serve-deploy.err"
  Start-Sleep -Seconds 3
  if(!(Test-Path $urlFile)){ throw 'Serveur de mise a jour non demarre' }
  $url=(Get-Content $urlFile -Raw).Trim()

  Write-Output '--- 3/6 etat du telephone avant ---'
  & $Python -c "import gateway_cli as g;d='545ecd34-7317-438a-8a80-389577664f07';r=g.command(d,'network',{});print('AVANT',r.get('build'),r.get('pilotage_state'))"

  Write-Output '--- 4/6 installation pilotee (ecran deverrouille requis) ---'
  & $Python "$Work\install_apk.py" $url $Version
  if($LASTEXITCODE -ne 0){ throw "Installation non confirmee (code $LASTEXITCODE)" }
}
finally {
  Write-Output '--- 5/6 retrait de la route et arret du serveur ---'
  if($server -ne $null -and !$server.HasExited){ Stop-Process -Id $server.Id -Force }
  Get-CimInstance Win32_Process -Filter "Name='python.exe'" |
    Where-Object { $_.CommandLine -like '*serve_apk.py*' } |
    ForEach-Object { Stop-Process -Id $_.ProcessId -Force }
  Remove-Item $urlFile -ErrorAction SilentlyContinue
  & tailscale funnel --https=10000 --set-path /atlas-update off | Out-Null
  $after=Funnel-State
  if($after -notmatch '(?s)ts\.net:10000 \(Funnel on\)'){
    & tailscale funnel --bg --https=10000 --set-path / http://127.0.0.1:8791 | Out-Null
    Write-Output 'ATTENTION : Funnel 10000 restaure manuellement'
  }
  if($after -match 'atlas-update'){ Write-Output 'ATTENTION : route /atlas-update encore presente' }
  else { Write-Output 'route /atlas-update retiree' }
}
Write-Output '--- 6/6 etat du telephone apres ---'
& $Python -c "import gateway_cli as g,json;d='545ecd34-7317-438a-8a80-389577664f07';r=g.command(d,'network',{});print(json.dumps({k:r.get(k) for k in ('build','pilotage_state','accessibility_bound','local_watch')},ensure_ascii=False))"
