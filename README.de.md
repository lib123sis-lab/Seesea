# Seesea · Eine Open-Source-Tastatur für Android

[简体中文](README.md) · [繁體中文](README.zh-TW.md) · [English](README.en.md) · [日本語](README.ja.md) · [한국어](README.ko.md) · [Français](README.fr.md) · **Deutsch** · [Русский](README.ru.md)

Seesea ist eine Open-Source-Tastatur auf Basis von Fcitx5 für Android. Wechsle zwischen Sprachen und Layouts, schreibe von Hand direkt auf der Tastatur oder diktiere eine Nachricht. Pinyin, Handschrift- und Spracherkennung sowie die Übersetzung laufen direkt auf deinem Gerät.

[Website](https://lib123sis-lab.github.io/Seesea/index.de.html) · [Seesea in zwei Minuten kennenlernen](https://lib123sis-lab.github.io/Seesea/Seesea-overview.de.mp4) · [Entwickler unterstützen](https://lib123sis-lab.github.io/Seesea/support.de.html)

**[⚡ Schnelldownloads](https://lib123sis-lab.github.io/Seesea/index.de.html#download) · [Aktuelle Version 0.81 (1742)](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.81) · [Umstieg von 0.70](https://lib123sis-lab.github.io/Seesea/index.de.html#migration)**

> Du lädst Seesea aus Festlandchina herunter? Probiere zuerst die offizielle Website aus. Sie bietet parallele Downloads, alternative Spiegelserver und Prüfsummen für jeden Teil.

Android-APK 1.650,50 MB (1.650.497.146 Byte) · Windows-EXE 79,72 MB (79.717.326 Byte)

| Downloadquelle | Android 6+ · ARM64 | Windows 10 / 11 · x64 |
|---|---|---|
| GitHub | [APK herunterladen](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-arm64-v8a.apk) | [EXE herunterladen](https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| Spiegelserver für Festlandchina (Proxy eines Drittanbieters) | [APK vom Spiegelserver](https://gh-proxy.org/https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-arm64-v8a.apk) | [EXE vom Spiegelserver](https://gh-proxy.org/https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| Offizielle Website | [Paralleler APK-Download](https://lib123sis-lab.github.io/Seesea/index.de.html#download) | [Paralleler EXE-Download](https://lib123sis-lab.github.io/Seesea/index.de.html#windows) |

Mit der Windows-App tauschst du Dateien und Inhalte der Zwischenablage zwischen deinem PC und Android-Smartphones oder -Tablets aus. Verbinde beide Geräte mit demselben lokalen Netzwerk und aktiviere auf beiden die Gerätefreigabe. Wähle das Zielgerät in der Nähe aus und bestätige dort die Übertragung.

Alle drei Downloadwege liefern dieselbe signierte APK. Unterstützte Browser prüfen beim parallelen Download jeden Teil. Wenn du einen externen Spiegelserver nutzt, vergleiche die Prüfsumme der Datei mit der veröffentlichten [SHA-256-Prüfsumme](https://lib123sis-lab.github.io/Seesea/SHA256SUMS.txt).

[Versionshinweise und Prüfsummen](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.81) · [Anleitung zur Integration](docs/INTEGRATION.md) · [Mitwirken](CONTRIBUTING.md) · [Diskussionen](https://github.com/lib123sis-lab/Seesea/discussions)

## Neu in 0.81 (1742)

- Tippe auf „Tastaturlayout“, um zwischen voller Größe, Einhandmodus, geteilter und schwebender Tastatur zu wechseln. Halte die Taste gedrückt, um direkt zu wählen. Auch auf dem Smartphone kannst du die schwebende Tastatur am Rand größer oder kleiner ziehen und sie in ausgewählten Apps automatisch aktivieren.
- Bei Tastatur- und Handschrifteingabe kannst du über jedem chinesischen Zeichen in den Vorschlägen Pinyin mit Tonzeichen anzeigen. Traditionelle Schriftzeichen stimmen nach dem Einfügen besser mit dem Vorschlag überein. Die Pinyin-Korrektur findest du jetzt unter „Vorschläge und Vorhersagen“. Bei einer Neuinstallation ist sie standardmäßig aus. Updates behalten deine Einstellungen bei.
- Lege Liquid Glass und die Farbe für jedes Design separat fest. Die Tastaturhelligkeit lässt sich auf bis zu 150 % erhöhen. Farbverläufe erhalten einen beweglichen Lichtschimmer. Wasser- und Weltraumdesigns haben jetzt eine animierte Vorschau.
- Wähle aus 10 Tastentönen, darunter der Systemton und der Ruf eines Adeliepinguins. Du kannst jede Taste einzeln aktivieren, ausblenden oder deaktivieren. Wischgesten nach oben und diagonal werden zuverlässiger erkannt.
- Die Übersetzungsleiste speichert die Sprachauswahl und die Reihenfolge sofort. Sicherungen enthalten auch Tastenton, Tastaturlayout, Designhelligkeit und Sprachreihenfolge. Beim Diktieren bleibt der Hintergrund sichtbar. Langes Drücken auf Bilder und Texte in der Zwischenablage öffnet ein einheitlich gestaltetes Menü.

## Installation und Updates

Seesea unterstützt ARM64-Geräte ab Android 6.0. Die APK enthält die Modelle für den Offlinebetrieb. Aktiviere Seesea nach der Installation in den Android-Tastatureinstellungen und wähle es als Tastatur aus.

**Von 0.72, 0.74, 0.76, 0.78 oder 0.80 (1702, 1712 oder 1722)** — Öffne **Info → Nach Updates suchen**, um 0.81 (1742) zu installieren. Wenn deine APK zu einem unterstützten Build passt, lädt Seesea ein kleineres Update herunter. Schlägt die Prüfung fehl, lädt Seesea die vollständige APK. Wir empfehlen WLAN.

**Von der stabilen Version 0.70** — Die aktuelle App verwendet den Paketnamen `seesea.ime`. Behalte die alte App, bis du geprüft hast, ob deine Daten wiederhergestellt sind.

1. Lade die [Übergangsversion 0.71](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.71) herunter und installiere sie über Version 0.70.
2. Exportiere eine ZIP-Sicherung in den Ordner „Downloads“.
3. Suche in 0.71 nach Updates und installiere 0.72 als separate App. Aktualisiere anschließend von 0.72 auf 0.81.
4. Aktiviere Seesea und importiere die ZIP-Datei unter **Sichern und Wiederherstellen**. Prüfe deine Daten, bevor du die alte App entfernst.

**Von einer Entwicklungsversion** — Debug-Builds verwenden einen eigenen Paketnamen mit der Endung `.debug`. Exportiere eine ZIP-Sicherung, installiere direkt 0.81 und importiere die Sicherung. Prüfe deine Daten, bevor du den alten Build entfernst.

## Im Code zurechtfinden

| Ziel | Einstieg |
|---|---|
| Mehrdeutige Pinyin-Eingaben mit neun Tasten in deiner App auflösen | [Ausführbares Beispiel](examples/candidates/CandidateExample.kt) · [JVM-Modul](lib/lexicon) |
| Die Platzierung eines Wortes in der Vorschlagsliste verbessern | [Wörterbuch erstellen](tools/lexicon/SEESEA_LEXICON.md) · [Reproduzierbares Beispiel einreichen](https://github.com/lib123sis-lab/Seesea/issues/new?template=candidate.yml) |
| Lokale Eingabemodule, Handschrift, Sprache oder Übersetzung einbinden | [Schnittstellen und Lebenszyklus](docs/INTEGRATION.md) |
| Übertragungen im lokalen Netzwerk untersuchen | [Android](app/src/main/java/org/fcitx/fcitx5/android/data/localsend) · [Windows](desktop/clipboard-sync) · [Interoperabilitätstests](docs/interop70.md) |
| Designs und Animationen ändern | [Design-Code](app/src/main/java/org/fcitx/fcitx5/android/data/theme) · [Bewegung der Himmelskörper](docs/celestial-motion.md) |

## Quellcode herunterladen

Für Version 0.81 (1742) gibt es ein [reines Codearchiv zum Durchsehen](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-code.zip) und ein [vollständiges Quellcodearchiv](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-source.zip) mit Modellen und Wörterbüchern. Im Hauptzweig findest du aktuelle Beispiele und die Dokumentation für Mitwirkende.

Um das Beispiel für Eingabevorschläge auszuführen, brauchst du JDK 17 und Git LFS.

```sh
git lfs install
git clone https://github.com/lib123sis-lab/Seesea.git
cd Seesea
git lfs pull
chmod +x gradlew
./gradlew -I examples/candidates/run.gradle :lib:lexicon:runExample
```

Falls große Dateien weiterhin nur Git-LFS-Verweise enthalten, lade das [Quellcodearchiv für 0.81](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-source.zip) herunter. Entpacke es direkt oder führe im Projektstamm `python tools/release/restore_snapshot_assets.py Seesea-0.81-source.zip` aus.

Das Android-Projekt verwendet SDK 35, Build Tools 35.0.1 und Python ab 3.11. Unter Windows ersetzt du `./gradlew` durch `.\gradlew.bat`. Mit PowerShell ab 7.2 kannst du auch `pwsh -File tools/release/build-local.ps1` ausführen. Das Skript überspringt Schreibzugriffe auf den Gradle-Build-Cache, prüft das Ergebnis und entfernt nach erfolgreichem Build doppelte Ressourcenkopien. Mit `-KeepCopies` behältst du die Zwischendateien.

[Bauen und testen](docs/RELEASE72.md) · [Quellcode der nativen Bibliotheken](docs/native70/README.md) · [Modelle und Ressourcen](docs/assets70/README.md) · [Ursprungsprojekt](https://github.com/fcitx5-android/fcitx5-android) · [Lizenz](LICENSE)

Das öffentliche Projekt enthält 29 ARM64-Bibliotheken. Für 19 zugrunde liegende Upstream-Versionen sind die Commits und die Prüfsummen der Archive festgehalten. Ob sich einige ältere JNI- und Pinyin-Bibliotheken exakt reproduzieren lassen, muss noch geprüft werden. Der Herausgeber konfiguriert die Signierung der Releases und die persönlichen Spendenoptionen lokal.

## Datennutzung und Beiträge

Die [Erklärung zur Datennutzung](DATA-RIGHTS.md) regelt die Nutzung der von Seesea selbst erstellten Evaluationsdaten unter MITNC 1.0. Seesea untersagt Anthropic und verbundenen Unternehmen die Nutzung der Daten, für die Seesea diese Rechte vorbehält. Für Software und Ressourcen Dritter gelten die jeweiligen Lizenzen.

Wir freuen uns über [Fehlermeldungen](https://github.com/lib123sis-lab/Seesea/issues/new/choose), [Integrationsvorschläge](https://github.com/lib123sis-lab/Seesea/issues/new?template=integration.yml) und [Pull Requests](https://github.com/lib123sis-lab/Seesea/compare) auf Englisch oder Chinesisch. Verwende erfundene Beispiele, um Probleme nachvollziehbar zu machen, ohne deinen Eingabeverlauf offenzulegen.
