#!/bin/sh
# Verifications possibles sans Android SDK ni telephone :
#  1. les tests JVM de la logique (JSON, personnage, prompt, requete, reponse, memoire) ;
#  2. la compilation des classes Android contre des stubs d'API, qui attrape les fautes
#     de frappe, les symboles absents et les types incoherents, mais ne remplace pas
#     la compilation contre le vrai android.jar faite par build.ps1.
set -e
cd "$(dirname "$0")"
rm -rf build/test build/stubcheck
mkdir -p build/test build/stubcheck
javac -encoding UTF-8 -d build/test \
  src/corp/bewolf/compagnon/Json.java \
  src/corp/bewolf/compagnon/Persona.java \
  src/corp/bewolf/compagnon/Turn.java \
  src/corp/bewolf/compagnon/Brain.java \
  src/corp/bewolf/compagnon/Painter.java \
  src/corp/bewolf/compagnon/Memoire.java \
  tests/CompagnonTest.java
java -cp build/test CompagnonTest
javac -nowarn -encoding UTF-8 -d build/stubcheck $(find tests/stubs -name '*.java') src/corp/bewolf/compagnon/*.java
echo "compilation contre les stubs Android : ok"
rm -rf build/reseau
mkdir -p build/reseau
javac -nowarn -encoding UTF-8 -d build/reseau $(find tests/stubs -name '*.java') \
  src/corp/bewolf/compagnon/*.java tests/BasculeTest.java
java -cp build/reseau BasculeTest
