# Build de Compagnon 1.0.
# Meme chaine que l'agent Atlas (javac + d8 + aapt2 + zipalign + apksigner), mais
# application distincte : package corp.bewolf.compagnon et keystore propre, pour qu'une
# mise a jour de l'une ne touche jamais l'autre.
$ErrorActionPreference='Stop'
$root=$PSScriptRoot
$sdk='D:\BEWOLF_TOOLS\atlas-mobile-sdk'
$jdk=Join-Path $sdk 'jdk-21.0.13+9\bin'
$bt=Join-Path $sdk 'android-15'
$android=Join-Path $sdk 'android-35-ext15\android.jar'
$apk='compagnon-1.0.apk'
$key=Join-Path $root 'compagnon.keystore'
function CheckExit { if($LASTEXITCODE -ne 0){throw "Build failed: $LASTEXITCODE"} }
Remove-Item -Recurse -Force "$root\build" -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force "$root\build\classes","$root\build\dex","$root\build\test","$root\build\gen" | Out-Null

Write-Output '--- 1/8 tests JVM de la logique (sans Android, sans appareil) ---'
& "$jdk\javac.exe" -encoding UTF-8 -d "$root\build\test" `
  "$root\src\corp\bewolf\compagnon\Json.java" `
  "$root\src\corp\bewolf\compagnon\Persona.java" `
  "$root\src\corp\bewolf\compagnon\Turn.java" `
  "$root\src\corp\bewolf\compagnon\Brain.java" `
  "$root\src\corp\bewolf\compagnon\Painter.java" `
  "$root\src\corp\bewolf\compagnon\Memoire.java" `
  "$root\tests\CompagnonTest.java"
CheckExit
& "$jdk\java.exe" -cp "$root\build\test" CompagnonTest
CheckExit

Write-Output '--- 1bis/8 tests reseau : bascule d adresse contre de vrais serveurs HTTP ---'
New-Item -ItemType Directory -Force "$root\build\reseau" | Out-Null
$stubs = (Get-ChildItem -Recurse "$root\tests\stubs\*.java").FullName
$appli = (Get-ChildItem "$root\src\corp\bewolf\compagnon\*.java").FullName
& "$jdk\javac.exe" -nowarn -encoding UTF-8 -d "$root\build\reseau" ($stubs + $appli + @("$root\tests\BasculeTest.java"))
CheckExit
& "$jdk\java.exe" -cp "$root\build\reseau" BasculeTest
CheckExit

Write-Output '--- 2/8 ressources et R.java ---'
# Les ressources sont compilees depuis une copie, pour pouvoir y poser l'icone du
# personnage sans modifier le depot. Si icone.png existe a cote de ce script, il devient
# l'icone de l'application a la place du dessin par defaut.
$res="$root\build\res"
Copy-Item -Recurse -Force "$root\res" $res
$icone=Join-Path $root 'icone.png'
if(Test-Path $icone){
  # Remplace le dessin fourni par une image personnelle, en gardant l'icone adaptative.
  Write-Output "    icone personnalisee : $icone"
  Copy-Item $icone "$res\mipmap-xxxhdpi\ic_launcher_foreground.png" -Force
}
& "$bt\aapt2.exe" compile --dir $res -o "$root\build\compiled-res.zip"
CheckExit
& "$bt\aapt2.exe" link -I $android --manifest "$root\AndroidManifest.xml" --java "$root\build\gen" -o "$root\build\unsigned.apk" "$root\build\compiled-res.zip"
CheckExit

Write-Output '--- 3/8 compilation Android ---'
$sources=@((Get-ChildItem "$root\src\corp\bewolf\compagnon\*.java").FullName) + @("$root\build\gen\corp\bewolf\compagnon\R.java")
& "$jdk\javac.exe" -encoding UTF-8 -source 8 -target 8 -classpath $android -d "$root\build\classes" $sources
CheckExit
& "$jdk\jar.exe" cf "$root\build\classes.jar" -C "$root\build\classes" .
CheckExit

Write-Output '--- 4/8 dex ---'
& "$jdk\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --lib $android --min-api 31 --output "$root\build\dex" "$root\build\classes.jar"
CheckExit

Write-Output '--- 5/8 assemblage ---'
Copy-Item "$root\build\dex\classes.dex" "$root\build\classes.dex" -Force
Push-Location "$root\build"
try { & "$bt\aapt.exe" add unsigned.apk classes.dex; CheckExit } finally { Pop-Location }
& "$bt\zipalign.exe" -f -p 4 "$root\build\unsigned.apk" "$root\build\aligned.apk"
CheckExit

Write-Output '--- 6/8 signature (keystore propre a Compagnon) ---'
if(!(Test-Path $key)){
  Write-Output "    creation du keystore $key"
  & "$jdk\keytool.exe" -genkeypair -keystore $key -storepass android -keypass android `
    -alias compagnon -keyalg RSA -keysize 2048 -validity 10000 `
    -dname "CN=Compagnon, O=BEWOLF, C=FR"
  CheckExit
}
& "$jdk\java.exe" -jar "$bt\lib\apksigner.jar" sign --ks $key --ks-pass pass:android --key-pass pass:android --ks-key-alias compagnon --out "$root\build\$apk" "$root\build\aligned.apk"
CheckExit

Write-Output '--- 7/8 verification de signature ---'
& "$jdk\java.exe" -jar "$bt\lib\apksigner.jar" verify --verbose "$root\build\$apk"
CheckExit

Write-Output '--- 8/8 empreinte et contenu ---'
& "$bt\aapt.exe" dump badging "$root\build\$apk" | Select-String 'package:|uses-permission|launchable'
Get-FileHash "$root\build\$apk" -Algorithm SHA256
