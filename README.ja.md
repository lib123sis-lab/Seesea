# Seesea · Android 用オープンソースキーボード

[简体中文](README.md) · [繁體中文](README.zh-TW.md) · [English](README.en.md) · **日本語** · [한국어](README.ko.md) · [Français](README.fr.md) · [Deutsch](README.de.md) · [Русский](README.ru.md)

Seesea は Fcitx5 for Android をベースにしたオープンソースキーボードです。言語やキー配列を切り替えたり、キーボードに直接手書きしたり、音声で入力したりできます。ピンイン入力、手書き認識、音声認識、翻訳はすべて端末上で動作します。

[公式サイト](https://lib123sis-lab.github.io/Seesea/index.ja.html) · [2 分でわかる Seesea](https://lib123sis-lab.github.io/Seesea/Seesea-overview.ja.mp4) · [開発者を支援する](https://lib123sis-lab.github.io/Seesea/support.ja.html)

**[⚡ 高速ダウンロード](https://lib123sis-lab.github.io/Seesea/index.ja.html#download)　·　[最新の正式版 0.81（1742）](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.81)　·　[0.70 からの移行](https://lib123sis-lab.github.io/Seesea/index.ja.html#migration)**

> 中国本土からは、まず公式サイトをお試しください。並列ダウンロード、ミラーの切り替え、分割ファイルごとの検証に対応しています。

Android APK 1650.50 MB（1,650,497,146 バイト） · Windows EXE 79.72 MB（79,717,326 バイト）

| ダウンロード元 | Android 6 以上 · ARM64 | Windows 10 / 11 · x64 |
|---|---|---|
| GitHub | [APK をダウンロード](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-arm64-v8a.apk) | [EXE をダウンロード](https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| 中国本土向けミラー（第三者のプロキシ） | [APK ミラー](https://gh-proxy.org/https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-arm64-v8a.apk) | [EXE ミラー](https://gh-proxy.org/https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| 公式サイト | [APK の並列ダウンロード](https://lib123sis-lab.github.io/Seesea/index.ja.html#download) | [EXE の並列ダウンロード](https://lib123sis-lab.github.io/Seesea/index.ja.html#windows) |

Windows 連携アプリを使うと、パソコンと Android スマートフォンやタブレットの間で、ファイルやクリップボードの内容を送受信できます。両方の端末を同じネットワークに接続し、デバイス間共有を有効にします。付近のデバイスから送信先を選び、受信側で承認してください。

どのダウンロード先でも同じ署名済み APK を入手できます。対応ブラウザーでは並列ダウンロード中に各部分を検証します。第三者のミラーを利用した場合は、ファイルの [SHA-256 チェックサム](https://lib123sis-lab.github.io/Seesea/SHA256SUMS.txt) を確認してください。

[リリースノートとチェックサム](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.81) · [組み込みガイド](docs/INTEGRATION.md) · [貢献ガイド](CONTRIBUTING.md) · [ディスカッション](https://github.com/lib123sis-lab/Seesea/discussions)

## 0.81（1742）の変更点

- 「キーボードの配置」をタップするとフルサイズ、片手、左右分割、フローティングの順に切り替わり、長押しすると直接選べます。スマートフォンでもフローティングキーボードの端をドラッグしてサイズを調整でき、指定したアプリで自動的にフローティング表示にできます。
- キー入力と手書きの候補で、漢字ごとに声調付きのピンインを表示できます。繁体字の候補と確定結果のずれを減らしました。ピンイン補正の設定は「候補と予測」に移動し、新規インストール時はオフ、アップデート時は以前の設定を引き継ぎます。
- テーマごとにリキッドグラスとテーマカラーを設定できます。キーボードの明るさは最大 150% まで調整できます。グラデーションには光が流れる効果を追加し、水辺や宇宙のテーマは動くプレビューに対応しました。
- システム音やアデリーペンギンの鳴き声など 10 種類のキー音から選べます。キーごとに有効・非表示・無効を設定でき、上方向と斜め方向のスワイプが認識されやすくなりました。
- 翻訳バーの言語選択と並び順はすぐに保存されます。キー音、キーボードの配置、テーマの明るさ、言語の順序もバックアップできます。音声入力時に背景が消える問題を修正し、クリップボードで画像やテキストを長押ししたときのメニューを統一しました。

## インストールと更新

Android 6.0 以上を搭載した ARM64 端末に対応しています。オフライン用モデルは APK に含まれています。インストール後、Android のキーボード設定で Seesea を有効にし、使用するキーボードに指定してください。

**0.72、0.74、0.76、0.78、0.80（1702、1712 または 1722）から更新する場合**　**Seesea について → アップデートを確認** を開いて 0.81（1742）をインストールします。インストール済み APK が対応ビルドと一致すれば差分のみをダウンロードし、検証に失敗した場合は APK 全体をダウンロードします。Wi-Fi の利用をおすすめします。

**0.70 正式版から移行する場合**　現在のパッケージ名は `seesea.ime` です。データの復元を確認するまで、旧アプリを残しておいてください。

1. [0.71 移行版](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.71) をダウンロードし、0.70 に上書きインストールします。
2. 「ダウンロード」フォルダにバックアップを ZIP 形式で書き出します。
3. 0.71 で更新を確認し、0.72 を別アプリとしてインストールします。続いて 0.72 から 0.81 に更新します。
4. Seesea を有効にし、**バックアップと復元** から ZIP を読み込みます。データの復元を確認してから旧アプリを削除します。

**開発版から移行する場合**　デバッグ版は末尾が `.debug` の別パッケージです。ZIP 形式でバックアップを書き出し、直接 0.81 をインストールして読み込みます。データの復元を確認してから旧アプリを削除してください。

## コードを調べる

| 目的 | 参照先 |
|---|---|
| アプリで 9 キー入力からピンインの候補を絞り込む | [実行できるサンプル](examples/candidates/CandidateExample.kt) · [JVM モジュール](lib/lexicon) |
| 単語の候補順位を改善する | [辞書の生成](tools/lexicon/SEESEA_LEXICON.md) · [再現可能な入力例を投稿](https://github.com/lib123sis-lab/Seesea/issues/new?template=candidate.yml) |
| ローカルエンジン、手書き、音声、翻訳を組み込む | [インターフェースとライフサイクル](docs/INTEGRATION.md) |
| ローカルネットワーク転送を調べる | [Android](app/src/main/java/org/fcitx/fcitx5/android/data/localsend) · [Windows](desktop/clipboard-sync) · [相互運用テスト](docs/interop70.md) |
| テーマやアニメーションを変更する | [テーマの実装](app/src/main/java/org/fcitx/fcitx5/android/data/theme) · [天体の動き](docs/celestial-motion.md) |

## ソースコードの入手

0.81（1742）のリリースには、[閲覧用のコード](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-code.zip)と、モデルや辞書を含む [ソースコード一式](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-source.zip) があります。最新のサンプルと開発参加者向けの資料は main ブランチをご覧ください。

入力候補のサンプルを実行するには、JDK 17 と Git LFS を用意してください。

```sh
git lfs install
git clone https://github.com/lib123sis-lab/Seesea.git
cd Seesea
git lfs pull
chmod +x gradlew
./gradlew -I examples/candidates/run.gradle :lib:lexicon:runExample
```

大容量ファイルが Git LFS ポインターのままの場合は、[0.81 のソーススナップショット](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-source.zip) をダウンロードしてください。直接展開するか、プロジェクトのルートで `python tools/release/restore_snapshot_assets.py Seesea-0.81-source.zip` を実行します。

Android プロジェクトでは SDK 35、Build Tools 35.0.1、Python 3.11 以上を使用します。Windows では `./gradlew` を `.\gradlew.bat` に置き換えてください。PowerShell 7.2 以上では `pwsh -File tools/release/build-local.ps1` でもビルドできます。このスクリプトは Gradle のビルドキャッシュに書き込まず、ビルド成功後に結果を検証して重複するリソースを削除します。中間ファイルを残すには `-KeepCopies` を指定してください。

[ビルドとテスト](docs/RELEASE72.md) · [ネイティブライブラリの出典](docs/native70/README.md) · [モデルとリソース](docs/assets70/README.md) · [上流プロジェクト](https://github.com/fcitx5-android/fcitx5-android) · [ライセンス](LICENSE)

公開プロジェクトには 29 個の ARM64 ライブラリが付属しています。上流の 19 件については基準コミットとアーカイブのチェックサムを固定しています。一部の旧 JNI ライブラリとピンインライブラリを完全に再現できるかは、引き続き検証が必要です。リリース署名と個人向けの寄付設定は配布者がローカルで用意します。

## データの利用と開発への参加

[データ利用方針](DATA-RIGHTS.md) に基づき、Seesea 独自の評価データには MITNC 1.0 を適用します。Seesea は、自らが権利を留保できるデータを Anthropic およびその関連企業が使用することを禁止しています。ソフトウェアと第三者のリソースには、それぞれのライセンスが引き続き適用されます。

中国語または英語での [問題報告](https://github.com/lib123sis-lab/Seesea/issues/new/choose)、[組み込みの提案](https://github.com/lib123sis-lab/Seesea/issues/new?template=integration.yml)、[プルリクエスト](https://github.com/lib123sis-lab/Seesea/compare) を歓迎します。個人の入力履歴を公開しないよう、問題の再現にはテスト用の入力例をお使いください。
