# Build de l'agent local Pixel 0.39.
# Chaine identique a 0.38 (javac + d8 + aapt2 + zipalign + apksigner), avec deux ajouts :
#  - les tests JVM de la logique de detection tournent AVANT la compilation Android ;
#  - le meme keystore que 0.38 est reutilise, sinon Android refuserait la mise a jour
#    sur place et le Pixel perdrait les autorisations accessibilite et notifications.
$ErrorActionPreference='Stop'
$root=$PSScriptRoot
$sdk='D:\BEWOLF_TOOLS\atlas-mobile-sdk'
$jdk=Join-Path $sdk 'jdk-21.0.13+9\bin'
$bt=Join-Path $sdk 'android-15'
$android=Join-Path $sdk 'android-35-ext15\android.jar'
$apk='agent-pixel-0.42-agent-local.apk'
function CheckExit { if($LASTEXITCODE -ne 0){throw "Build failed: $LASTEXITCODE"} }
New-Item -ItemType Directory -Force "$root\build\classes","$root\build\dex","$root\build\test" | Out-Null

Write-Output '--- 1/8 tests JVM de la logique de detection (sans Android, sans appareil) ---'
& "$jdk\javac.exe" -encoding UTF-8 -d "$root\build\test" "$root\src\corp\bewolf\atlasmobile\WatchLogic.java" "$root\tests\WatchLogicTest.java"
CheckExit
& "$jdk\java.exe" -cp "$root\build\test" WatchLogicTest
CheckExit

Write-Output '--- 2/8 compilation Android ---'
& "$jdk\javac.exe" -encoding UTF-8 -source 8 -target 8 -classpath $android -d "$root\build\classes" (Get-ChildItem "$root\src\corp\bewolf\atlasmobile\*.java").FullName
CheckExit
& "$jdk\jar.exe" cf "$root\build\classes.jar" -C "$root\build\classes" .
CheckExit
Write-Output '--- 3/8 dex ---'
& "$jdk\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --lib $android --min-api 31 --output "$root\build\dex" "$root\build\classes.jar"
CheckExit
Write-Output '--- 4/8 ressources ---'
& "$bt\aapt2.exe" compile --dir "$root\res" -o "$root\build\compiled-res.zip"
CheckExit
& "$bt\aapt2.exe" link -I $android --manifest "$root\AndroidManifest.xml" -A "$root\assets" -o "$root\build\unsigned.apk" "$root\build\compiled-res.zip"
CheckExit
Write-Output '--- 5/8 assemblage ---'
Copy-Item "$root\build\dex\classes.dex" "$root\build\classes.dex" -Force
Push-Location "$root\build"
try { & "$bt\aapt.exe" add unsigned.apk classes.dex; CheckExit } finally { Pop-Location }
& "$bt\zipalign.exe" -f -p 4 "$root\build\unsigned.apk" "$root\build\aligned.apk"
CheckExit
Write-Output '--- 6/8 signature (keystore 0.38 conserve) ---'
$key=Join-Path $root "..\pilotage-h264-034-recovery\debug.keystore"
if(!(Test-Path $key)){ throw "Keystore 0.38 absent : une autre cle casserait la mise a jour sur place ($key)" }
& "$jdk\java.exe" -jar "$bt\lib\apksigner.jar" sign --ks $key --ks-pass pass:android --key-pass pass:android --out "$root\build\$apk" "$root\build\aligned.apk"
CheckExit
Write-Output '--- 7/8 verification de signature ---'
& "$jdk\java.exe" -jar "$bt\lib\apksigner.jar" verify --verbose "$root\build\$apk"
CheckExit
Write-Output '--- 8/8 empreinte et contenu ---'
& "$bt\aapt.exe" dump badging "$root\build\$apk" | Select-String 'package:|uses-permission|launchable'
Get-FileHash "$root\build\$apk" -Algorithm SHA256
