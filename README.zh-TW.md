# Seesea · Android 開源輸入法

[简体中文](README.md) · **繁體中文** · [English](README.en.md) · [日本語](README.ja.md) · [한국어](README.ko.md) · [Français](README.fr.md) · [Deutsch](README.de.md) · [Русский](README.ru.md)

Seesea 是以 Fcitx5 為基礎開發的 Android 開源輸入法。你可以切換語言和鍵盤配置、直接在鍵盤上手寫，或用語音輸入訊息。拼音輸入、手寫辨識、語音辨識與翻譯都在裝置上執行。

[官網](https://lib123sis-lab.github.io/Seesea/index.zh-TW.html) · [兩分鐘認識 Seesea](https://lib123sis-lab.github.io/Seesea/Seesea-overview.zh-TW.mp4) · [支持開發者](https://lib123sis-lab.github.io/Seesea/support.zh-TW.html)

**[⚡ 加速下載](https://lib123sis-lab.github.io/Seesea/index.zh-TW.html#download)　·　[最新版本 0.81（1772）](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.81-1772)　·　[從 0.70 升級](https://lib123sis-lab.github.io/Seesea/index.zh-TW.html#migration)**

> 從中國大陸下載時，建議優先使用官網。官網支援平行下載、備用鏡像站和逐段驗證。

Android APK 2138.18 MB（2,138,180,153 位元組）· Windows EXE 79.72 MB（79,717,326 位元組）

| 下載來源 | Android 6 以上 · ARM64 | Windows 10 / 11 · x64 |
|---|---|---|
| GitHub | [下載 APK](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-arm64-v8a.apk) | [下載 EXE](https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| 中國大陸鏡像站（第三方代理） | [APK 鏡像](https://gh-proxy.org/https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-arm64-v8a.apk) | [EXE 鏡像](https://gh-proxy.org/https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| 官網 | [平行下載 APK](https://lib123sis-lab.github.io/Seesea/index.zh-TW.html#download) | [平行下載 EXE](https://lib123sis-lab.github.io/Seesea/index.zh-TW.html#windows) |

Windows 互聯用戶端可讓電腦與 Android 手機或平板互傳檔案和剪貼簿內容。將兩台裝置連上同一個區域網路，並在兩端啟用多端互聯。從附近裝置中選擇接收方，傳送後在接收端確認。

三種下載方式提供相同的已簽署 APK。支援平行下載的瀏覽器會自動逐段驗證。若使用第三方鏡像站，請核對檔案的 [SHA-256 雜湊值](https://lib123sis-lab.github.io/Seesea/SHA256SUMS.txt)。

[更新紀錄與檔案雜湊值](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.81-1772) · [整合指南](docs/INTEGRATION.md) · [參與開發](CONTRIBUTING.md) · [討論區](https://github.com/lib123sis-lab/Seesea/discussions)

## 0.81（1772）更新內容

- 在翻譯頁拍照就能翻譯圖片中的文字，翻譯後的圖片會自動存入剪貼簿。
- 首次輸入和連續打字更快，並改善候選詞排序、擴充詞庫。輸入 dbc 可選「打不出」，輸入 bksj 可選「布考斯基」。
- 改善多字手寫辨識，修正快速切換輸入欄位時英文漏字的問題。未啟用英文時，也較少誤切到英文鍵盤。
- 工具列的手寫功能和地球鍵的輸入方式清單可分開設定，工具列管理也補齊了缺少的工具。修正計算機底部被遮住的問題，按鍵音和震動沿用鍵盤設定。
- 剪貼簿內容可保留 1、3、12、24 小時或 3、7、30 天。
- 在同一資料夾中，手動和自動備份共用一份完整的 Seesea-user-data.zip，每次匯出都會更新這個檔案。

## 安裝與升級

Seesea 支援執行 Android 6.0 以上版本的 ARM64 裝置。APK 內建離線模型。安裝後，請在 Android 的鍵盤設定中啟用 Seesea 並選為目前使用的輸入法。

使用 0.81（1742、1752、1762）、0.72、0.74、0.76、0.78 或 0.80（1702、1712、1722）時，可前往「關於 → 檢查更新」升級至 0.81（1772）。若已安裝的 APK 符合支援的版本，會優先下載差異更新檔。版本不符或驗證失敗時，會下載完整 APK。建議使用 Wi-Fi。

**從 0.70 正式版升級** — 目前的應用程式套件名稱為 `seesea.ime`。請先保留舊版，確認資料已還原後再移除。

1. 下載 [0.71 過渡版](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.71)，直接覆蓋安裝到原有的 0.70。
2. 將 ZIP 備份匯出至「下載」資料夾。
3. 在 0.71 中檢查更新，將 0.72 安裝為獨立的應用程式，再從 0.72 升級至 0.81。
4. 啟用 Seesea，前往 **「備份與還原」** 匯入 ZIP。確認資料已還原後，再移除舊版。

**從開發版本升級** — 偵錯版使用獨立的套件名稱，結尾為 `.debug`。請先匯出 ZIP 備份，直接安裝 0.81 後匯入備份。確認資料無誤後，再移除舊版。

## 探索程式碼

| 目標 | 從這裡開始 |
|---|---|
| 在應用程式中判斷九鍵拼音的多種可能輸入 | [可執行範例](examples/candidates/CandidateExample.kt) · [JVM 模組](lib/lexicon) |
| 改善字詞在候選清單中的排序 | [產生詞庫](tools/lexicon/SEESEA_LEXICON.md) · [提交可重現的範例](https://github.com/lib123sis-lab/Seesea/issues/new?template=candidate.yml) |
| 整合本機引擎、手寫、語音或翻譯 | [介面與生命週期](docs/INTEGRATION.md) |
| 了解區域網路傳輸 | [Android](app/src/main/java/org/fcitx/fcitx5/android/data/localsend) · [Windows](desktop/clipboard-sync) · [互通性測試](docs/interop70.md) |
| 修改主題與動畫 | [主題程式碼](app/src/main/java/org/fcitx/fcitx5/android/data/theme) · [天體動畫](docs/celestial-motion.md) |

## 取得原始碼

0.81（1772）提供[僅供閱讀的程式碼壓縮檔](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-code.zip)，以及包含模型和詞庫的[完整原始碼壓縮檔](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-source.zip)。主分支包含最新範例和貢獻者文件。

執行候選字範例需要 JDK 17 與 Git LFS。

```sh
git lfs install
git clone https://github.com/lib123sis-lab/Seesea.git
cd Seesea
git lfs pull
chmod +x gradlew
./gradlew -I examples/candidates/run.gradle :lib:lexicon:runExample
```

若大型檔案仍是 Git LFS 指標，請下載 [0.81 原始碼快照](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-source.zip)。你可以直接解壓縮，或在專案根目錄執行 `python tools/release/restore_snapshot_assets.py Seesea-0.81-source.zip`。

Android 專案使用 SDK 35、Build Tools 35.0.1 和 Python 3.11 以上版本。在 Windows 上請以 `.\gradlew.bat` 取代 `./gradlew`。若使用 PowerShell 7.2 以上版本，也可執行 `pwsh -File tools/release/build-local.ps1`。這個指令碼會略過寫入 Gradle 建置快取、驗證結果，並在建置成功後移除重複的資源副本。若要保留中間檔案，請加上 `-KeepCopies` 參數。

[建置與測試](docs/RELEASE72.md) · [原生程式庫原始碼](docs/native70/README.md) · [模型與資源](docs/assets70/README.md) · [上游專案](https://github.com/fcitx5-android/fcitx5-android) · [授權條款](LICENSE)

公開專案包含 29 個 ARM64 程式庫，並記錄 19 個上游基準版本的提交識別碼和壓縮檔雜湊值。部分舊版 JNI 和拼音程式庫能否重現完全相同的建置結果，仍待驗證。發行者在本機設定正式版簽章與個人贊助資訊。

## 資料使用與參與開發

[資料使用聲明](DATA-RIGHTS.md)適用於 Seesea 採用 MITNC 1.0 授權的獨立評測資料。Seesea 禁止 Anthropic 及其關係企業使用 Seesea 保有相關權利的資料。軟體與第三方資源遵循各自的授權條款。

歡迎以英文或中文[回報問題](https://github.com/lib123sis-lab/Seesea/issues/new/choose)、[提出整合建議](https://github.com/lib123sis-lab/Seesea/issues/new?template=integration.yml)或[提交合併請求](https://github.com/lib123sis-lab/Seesea/compare)。請使用虛構範例重現問題，以免公開個人輸入紀錄。
