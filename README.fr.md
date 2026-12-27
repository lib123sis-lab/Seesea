# Seesea · Un clavier open source pour Android

[简体中文](README.md) · [繁體中文](README.zh-TW.md) · [English](README.en.md) · [日本語](README.ja.md) · [한국어](README.ko.md) · **Français** · [Deutsch](README.de.md) · [Русский](README.ru.md)

Seesea est un clavier open source basé sur Fcitx5 pour Android. Changez de langue ou de disposition, écrivez directement sur les touches ou dictez un message. La saisie en pinyin, la reconnaissance de l’écriture et de la voix ainsi que la traduction fonctionnent sur votre appareil.

[Site officiel](https://lib123sis-lab.github.io/Seesea/index.fr.html) · [Découvrez Seesea en deux minutes](https://lib123sis-lab.github.io/Seesea/Seesea-0.80.fr.mp4) · [Soutenir le développeur](https://lib123sis-lab.github.io/Seesea/support.fr.html)

**[⚡ Téléchargements accélérés](https://lib123sis-lab.github.io/Seesea/index.fr.html#download) · [Dernière version 0.80 (1722)](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.80-1722) · [Migration depuis la version 0.70](https://lib123sis-lab.github.io/Seesea/index.fr.html#migration)**

> Vous téléchargez depuis la Chine continentale ? Privilégiez le site officiel. Il propose des téléchargements en parallèle, des miroirs et une somme de contrôle pour chaque segment.

APK Android 1 658,32 Mo (1 658 318 706 octets) · EXE Windows 79,72 Mo (79 717 326 octets)

| Source | Android 6+ · ARM64 | Windows 10 / 11 · x64 |
|---|---|---|
| GitHub | [Télécharger l’APK](https://github.com/lib123sis-lab/Seesea/releases/download/v0.80-1722/Seesea-0.80-arm64-v8a.apk) | [Télécharger l’EXE](https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| Miroir pour la Chine continentale (proxy tiers) | [Miroir APK](https://gh-proxy.org/https://github.com/lib123sis-lab/Seesea/releases/download/v0.80-1722/Seesea-0.80-arm64-v8a.apk) | [Miroir EXE](https://gh-proxy.org/https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| Site officiel | [Téléchargement parallèle de l’APK](https://lib123sis-lab.github.io/Seesea/index.fr.html#download) | [Téléchargement parallèle de l’EXE](https://lib123sis-lab.github.io/Seesea/index.fr.html#windows) |

L’application Windows permet d’échanger des fichiers et le contenu du presse-papiers entre un PC et des téléphones ou tablettes Android. Connectez les deux appareils au même réseau local et activez le partage sur chacun d’eux. Sélectionnez le destinataire parmi les appareils à proximité, puis confirmez le transfert sur l’appareil destinataire.

Les trois options de téléchargement fournissent le même APK signé. Les navigateurs compatibles vérifient chaque segment lors du téléchargement en parallèle. Si vous utilisez un miroir tiers, comparez la somme de contrôle du fichier à la [somme SHA-256 publiée](https://lib123sis-lab.github.io/Seesea/SHA256SUMS.txt).

[Notes de version et sommes de contrôle](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.80-1722) · [Guide d’intégration](docs/INTEGRATION.md) · [Contribuer](CONTRIBUTING.md) · [Discussions](https://github.com/lib123sis-lab/Seesea/discussions)

## Nouveautés de la version 0.80 (1722)

- Les actions supprimées disparaissent immédiatement des réglages de personnalisation des touches. Refaites le geste dans l’aperçu du clavier pour lui attribuer une nouvelle action.
- Par défaut, un appui long sur la barre d’espace n’ouvre plus de menu. Balayez-la vers le haut pour dicter ou maintenez la touche globe pour choisir un mode de saisie. Le retour au clavier pinyin à 26 touches depuis l’anglais est plus rapide.
- Pour gérer la barre d’outils pendant la saisie, touchez les trois points à gauche, puis les quatre carrés pour ouvrir **Plus**. Faites glisser les poignées à deux points pour réorganiser les outils. Le geste fonctionne aussi avec le clavier surélevé. Le raccourci dans **Touches et retour tactile** a été supprimé.
- Dans le presse-papiers, les images et les autocollants occupent la moitié de la largeur du volet. Deux courts extraits de texte peuvent s’afficher l’un au-dessus de l’autre à côté.
- Le filtre de langage offensant reconnaît davantage de variantes, dont les caractères chinois traditionnels, les homophones et les mots entrecoupés de symboles.

## Installation et mises à jour

Seesea fonctionne sur les appareils ARM64 équipés d’Android 6.0 ou d’une version ultérieure. L’APK inclut les modèles utilisables hors ligne. Après l’installation, activez et sélectionnez Seesea dans les paramètres du clavier Android.

**Depuis la version 0.72, 0.74, 0.76, 0.78 ou 0.80 (1702 ou 1712)** — Ouvrez **À propos → Rechercher des mises à jour** pour installer la version 0.80 (1722). Si votre APK est compatible, Seesea télécharge une mise à jour plus légère. En cas d’échec de la vérification, l’application télécharge l’APK complet. Nous vous conseillons le Wi-Fi.

**Depuis la version stable 0.70** — L’application actuelle utilise le nom de paquet `seesea.ime`. Conservez l’ancienne application jusqu’à ce que vous ayez vérifié la restauration de vos données.

1. Téléchargez la [version de transition 0.71](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.71) et installez-la par-dessus la version 0.70.
2. Exportez une sauvegarde ZIP dans le dossier Téléchargements.
3. Recherchez les mises à jour dans la version 0.71 et installez la version 0.72 comme application distincte. Passez ensuite de la version 0.72 à la version 0.80.
4. Activez Seesea, importez le ZIP dans **Sauvegarde et restauration**, puis vérifiez vos données avant de désinstaller l’ancienne application.

**Depuis une version de développement** — Les versions de débogage utilisent un nom de paquet distinct avec le suffixe `.debug`. Exportez une sauvegarde ZIP, installez directement la version 0.80 et importez la sauvegarde. Vérifiez vos données avant de supprimer l’ancienne version.

## Explorer le code

| Objectif | Par où commencer |
|---|---|
| Lever les ambiguïtés de la saisie pinyin à neuf touches dans votre application | [Exemple exécutable](examples/candidates/CandidateExample.kt) · [Module JVM](lib/lexicon) |
| Améliorer le classement d’un mot dans les suggestions | [Génération du lexique](tools/lexicon/SEESEA_LEXICON.md) · [Envoyer un exemple reproductible](https://github.com/lib123sis-lab/Seesea/issues/new?template=candidate.yml) |
| Intégrer les moteurs locaux, la saisie manuscrite, la voix ou la traduction | [Interfaces et cycle de vie](docs/INTEGRATION.md) |
| Explorer les transferts sur le réseau local | [Android](app/src/main/java/org/fcitx/fcitx5/android/data/localsend) · [Windows](desktop/clipboard-sync) · [Tests d’interopérabilité](docs/interop70.md) |
| Modifier les thèmes et les animations | [Code des thèmes](app/src/main/java/org/fcitx/fcitx5/android/data/theme) · [Mouvement des astres](docs/celestial-motion.md) |

## Obtenir le code source

La version 0.80 (1722) propose une archive de code seul pour la consultation et une [archive complète du code source](https://github.com/lib123sis-lab/Seesea/releases/download/v0.80-1722/Seesea-0.80-source.zip) avec les modèles et les dictionnaires. La branche principale contient les exemples et la documentation à jour pour les contributeurs.

Pour exécuter l’exemple de suggestions, utilisez le JDK 17 et Git LFS.

```sh
git lfs install
git clone https://github.com/lib123sis-lab/Seesea.git
cd Seesea
git lfs pull
chmod +x gradlew
./gradlew -I examples/candidates/run.gradle :lib:lexicon:runExample
```

Si les grands fichiers contiennent toujours des pointeurs Git LFS, téléchargez [l’archive du code source de la version 0.80](https://github.com/lib123sis-lab/Seesea/releases/download/v0.80-1722/Seesea-0.80-source.zip). Décompressez-la directement ou exécutez `python tools/release/restore_snapshot_assets.py Seesea-0.80-source.zip` à la racine du projet.

Le projet Android utilise le SDK 35, les Build Tools 35.0.1 et Python 3.11 ou une version ultérieure. Sous Windows, remplacez `./gradlew` par `.\gradlew.bat`. Vous pouvez aussi exécuter `pwsh -File tools/release/build-local.ps1` avec PowerShell 7.2 ou une version ultérieure. Le script évite d’écrire dans le cache de compilation Gradle, vérifie le résultat et supprime les copies de ressources en double après une compilation réussie. Ajoutez `-KeepCopies` pour conserver les fichiers intermédiaires.

[Compiler et tester](docs/RELEASE72.md) · [Sources des bibliothèques natives](docs/native70/README.md) · [Modèles et ressources](docs/assets70/README.md) · [Projet d’origine](https://github.com/fcitx5-android/fcitx5-android) · [Licence](LICENSE)

Le projet public inclut 31 bibliothèques ARM64. Il précise les commits et les sommes de contrôle des archives pour 19 versions de référence des projets en amont. La reproductibilité exacte de certaines anciennes bibliothèques JNI et pinyin reste à vérifier. L’éditeur configure localement la signature des versions et les options de soutien financier personnel.

## Utilisation des données et contributions

La [déclaration d’utilisation des données](DATA-RIGHTS.md) couvre les données d’évaluation propres à Seesea sous licence MITNC 1.0. Seesea interdit à Anthropic et à ses sociétés affiliées d’utiliser les données sur lesquelles Seesea se réserve ces droits. Les logiciels et les ressources de tiers conservent leurs licences respectives.

Vous pouvez envoyer des [signalements](https://github.com/lib123sis-lab/Seesea/issues/new/choose), des [propositions d’intégration](https://github.com/lib123sis-lab/Seesea/issues/new?template=integration.yml) et des [pull requests](https://github.com/lib123sis-lab/Seesea/compare) en anglais ou en chinois. Pour reproduire un problème sans divulguer votre historique de saisie, utilisez des exemples fictifs.
