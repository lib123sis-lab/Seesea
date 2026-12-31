# Seesea · An open-source keyboard for Android

[简体中文](README.md) · [繁體中文](README.zh-TW.md) · **English** · [日本語](README.ja.md) · [한국어](README.ko.md) · [Français](README.fr.md) · [Deutsch](README.de.md) · [Русский](README.ru.md)

Seesea is an open-source keyboard built on Fcitx5 for Android. Switch languages and layouts, write directly on the keyboard, or dictate a message. Pinyin, handwriting recognition, speech recognition and translation all run on your device.

[Website](https://lib123sis-lab.github.io/Seesea/index.en.html) · [Meet Seesea in two minutes](https://lib123sis-lab.github.io/Seesea/Seesea-overview.en.mp4) · [Support the developer](https://lib123sis-lab.github.io/Seesea/support.en.html)

**[⚡ Fast downloads](https://lib123sis-lab.github.io/Seesea/index.en.html#download)　·　[Latest release 0.81 (1772)](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.81-1772)　·　[Upgrading from 0.70](https://lib123sis-lab.github.io/Seesea/index.en.html#migration)**

> Downloading from mainland China? Try the official website first. It offers parallel downloads, alternative mirrors and checksums for each part.

Android APK 2138.18 MB (2,138,180,153 bytes) · Windows EXE 79.72 MB (79,717,326 bytes)

| Download from | Android 6+ · ARM64 | Windows 10 / 11 · x64 |
|---|---|---|
| GitHub | [Download APK](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-arm64-v8a.apk) | [Download EXE](https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| Mirror for mainland China (third-party proxy) | [APK mirror](https://gh-proxy.org/https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-arm64-v8a.apk) | [EXE mirror](https://gh-proxy.org/https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| Official website | [Parallel APK download](https://lib123sis-lab.github.io/Seesea/index.en.html#download) | [Parallel EXE download](https://lib123sis-lab.github.io/Seesea/index.en.html#windows) |

The Windows companion app sends and receives files and clipboard content between a PC and Android phones or tablets. Connect both devices to the same local network and enable device sharing on each. Choose a nearby device to send to, then confirm on the receiving device.

All three download options deliver the same signed APK. Supported browsers verify each part during parallel downloads. If you use a third-party mirror, check the file against the [SHA-256 checksums](https://lib123sis-lab.github.io/Seesea/SHA256SUMS.txt).

[Release notes and checksums](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.81-1772) · [Integration guide](docs/INTEGRATION.md) · [Contributing](CONTRIBUTING.md) · [Discussions](https://github.com/lib123sis-lab/Seesea/discussions)

## What's new in 0.81 (1772)

- Take a photo in Translate. Seesea translates the text and copies the translated image to your clipboard.
- The keyboard responds faster on startup and keeps up as you type. We expanded the dictionary and improved suggestion ranking. Type dbc for 打不出 or bksj for 布考斯基.
- Handwriting recognition works better for groups of characters. Switching fields quickly no longer drops English letters. The English keyboard is less likely to appear when disabled.
- Manage the handwriting shortcut on the toolbar separately from the globe key’s input list. Missing tools are back in toolbar settings. The bottom of the calculator is visible again, and its keys use your keyboard’s sound and vibration settings.
- Keep clipboard items for 1, 3, 12 or 24 hours, or for 3, 7 or 30 days.
- Manual and automatic backups in the same folder now update a single full backup file, Seesea-user-data.zip.

## Installation and upgrades

Seesea supports ARM64 devices running Android 6.0 or later. The APK includes the offline models. After installation, enable and select Seesea in Android's keyboard settings.

To update from 0.81 (1742, 1752, 1762), 0.72, 0.74, 0.76, 0.78 or 0.80 (1702, 1712, 1722), open About → Check for updates and install 0.81 (build 1772). If your APK matches a supported build, Seesea downloads only the changes. If there’s no match or verification fails, it downloads the full APK. We recommend Wi-Fi.

**From the 0.70 release** — The current app uses the package name `seesea.ime`. Keep your old app until you've checked that your data is back.

1. Download and install the [0.71 migration release](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.71) over 0.70.
2. Export a ZIP backup to Downloads.
3. Check for updates in 0.71 and install 0.72 as a separate app. Then update 0.72 to 0.81.
4. Enable Seesea, import your ZIP in **Backup and restore**, and verify your data before removing the old app.

**From a development build** — Debug builds have a separate `.debug` package name. Export a ZIP backup, install 0.81 directly and import the backup. Verify your data before removing the old build.

## Explore the code

| Goal | Start here |
|---|---|
| Resolve ambiguous nine-key Pinyin input in your app | [Runnable example](examples/candidates/CandidateExample.kt) · [JVM module](lib/lexicon) |
| Improve how a word ranks in the candidate list | [Lexicon generation](tools/lexicon/SEESEA_LEXICON.md) · [Submit a reproducible example](https://github.com/lib123sis-lab/Seesea/issues/new?template=candidate.yml) |
| Integrate local engines, handwriting, speech or translation | [Interfaces and lifecycle](docs/INTEGRATION.md) |
| Explore local network transfers | [Android](app/src/main/java/org/fcitx/fcitx5/android/data/localsend) · [Windows](desktop/clipboard-sync) · [Interoperability tests](docs/interop70.md) |
| Change themes and animations | [Theme code](app/src/main/java/org/fcitx/fcitx5/android/data/theme) · [Celestial motion](docs/celestial-motion.md) |

## Get the source

Release 0.81 (1772) includes both a [code-only archive for browsing](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-code.zip) and a [full source archive](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-source.zip) with models and dictionaries. The main branch has the latest examples and contributor documentation.

To run the candidate example, use JDK 17 and Git LFS.

```sh
git lfs install
git clone https://github.com/lib123sis-lab/Seesea.git
cd Seesea
git lfs pull
chmod +x gradlew
./gradlew -I examples/candidates/run.gradle :lib:lexicon:runExample
```

If large files still contain Git LFS pointers, download the [0.81 source snapshot](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-source.zip). Extract it directly or run `python tools/release/restore_snapshot_assets.py Seesea-0.81-source.zip` from the project root.

The Android project uses SDK 35, Build Tools 35.0.1 and Python 3.11+. On Windows, use `.\gradlew.bat` in place of `./gradlew`. You can also run `pwsh -File tools/release/build-local.ps1` with PowerShell 7.2 or later. The script skips writes to the Gradle build cache, verifies the result and removes duplicate resource copies after a successful build. Pass `-KeepCopies` to keep intermediate files.

[Build and test](docs/RELEASE72.md) · [Native library sources](docs/native70/README.md) · [Models and resources](docs/assets70/README.md) · [Upstream project](https://github.com/fcitx5-android/fcitx5-android) · [License](LICENSE)

The public project ships with 29 ARM64 libraries. It pins commits and archive checksums for 19 upstream baselines. Exact rebuilds of some legacy JNI and Pinyin libraries still need verification. The publisher supplies release signing and personal sponsorship settings locally.

## Data use and contributions

The [data use statement](DATA-RIGHTS.md) covers Seesea's independent evaluation data under MITNC 1.0. Seesea prohibits Anthropic and its affiliates from using data for which Seesea reserves those rights. Software and third-party resources retain their own licenses.

We welcome [issues](https://github.com/lib123sis-lab/Seesea/issues/new/choose), [integration proposals](https://github.com/lib123sis-lab/Seesea/issues/new?template=integration.yml) and [pull requests](https://github.com/lib123sis-lab/Seesea/compare) in English or Chinese. Use synthetic examples to reproduce problems so that your input history stays private.
