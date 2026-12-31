# Seesea · Android 用オープンソースキーボード

[简体中文](README.md) · [繁體中文](README.zh-TW.md) · [English](README.en.md) · **日本語** · [한국어](README.ko.md) · [Français](README.fr.md) · [Deutsch](README.de.md) · [Русский](README.ru.md)

Seesea は Fcitx5 for Android をベースにしたオープンソースキーボードです。言語やキー配列を切り替えたり、キーボードに直接手書きしたり、音声で入力したりできます。ピンイン入力、手書き認識、音声認識、翻訳はすべて端末上で動作します。

[公式サイト](https://lib123sis-lab.github.io/Seesea/index.ja.html) · [2 分でわかる Seesea](https://lib123sis-lab.github.io/Seesea/Seesea-overview.ja.mp4) · [開発者を支援する](https://lib123sis-lab.github.io/Seesea/support.ja.html)

**[⚡ 高速ダウンロード](https://lib123sis-lab.github.io/Seesea/index.ja.html#download)　·　[最新の正式版 0.81（1772）](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.81-1772)　·　[0.70 からの移行](https://lib123sis-lab.github.io/Seesea/index.ja.html#migration)**

> 中国本土からは、まず公式サイトをお試しください。並列ダウンロード、ミラーの切り替え、分割ファイルごとの検証に対応しています。

Android APK 2138.18 MB（2,138,180,153 バイト） · Windows EXE 79.72 MB（79,717,326 バイト）

| ダウンロード元 | Android 6 以上 · ARM64 | Windows 10 / 11 · x64 |
|---|---|---|
| GitHub | [APK をダウンロード](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-arm64-v8a.apk) | [EXE をダウンロード](https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| 中国本土向けミラー（第三者のプロキシ） | [APK ミラー](https://gh-proxy.org/https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-arm64-v8a.apk) | [EXE ミラー](https://gh-proxy.org/https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| 公式サイト | [APK の並列ダウンロード](https://lib123sis-lab.github.io/Seesea/index.ja.html#download) | [EXE の並列ダウンロード](https://lib123sis-lab.github.io/Seesea/index.ja.html#windows) |

Windows 連携アプリを使うと、パソコンと Android スマートフォンやタブレットの間で、ファイルやクリップボードの内容を送受信できます。両方の端末を同じネットワークに接続し、デバイス間共有を有効にします。付近のデバイスから送信先を選び、受信側で承認してください。

どのダウンロード先でも同じ署名済み APK を入手できます。対応ブラウザーでは並列ダウンロード中に各部分を検証します。第三者のミラーを利用した場合は、ファイルの [SHA-256 チェックサム](https://lib123sis-lab.github.io/Seesea/SHA256SUMS.txt) を確認してください。

[リリースノートとチェックサム](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.81-1772) · [組み込みガイド](docs/INTEGRATION.md) · [貢献ガイド](CONTRIBUTING.md) · [ディスカッション](https://github.com/lib123sis-lab/Seesea/discussions)

## 0.81（1772）の変更点

- 翻訳画面で写真を撮ると、画像内の文字を翻訳し、翻訳後の画像をクリップボードに自動でコピーします。
- 入力開始時の反応と連続入力が速くなりました。辞書を拡充し、候補の順序も改善しました。dbc で「打不出」、bksj で「布考斯基」を選べます。
- 複数の文字をまとめて手書きしたときの認識精度を改善しました。入力欄の切り替え時に英字が抜ける問題を修正し、英語が無効でも英語キーボードが表示される現象を軽減しました。
- 手書きツールは地球儀キーの入力方式一覧とは別に設定できます。ツールバーの管理画面に抜けていた項目を追加しました。電卓の下部が隠れる問題を修正し、キー音と振動はキーボードの設定に合わせました。
- クリップボードの保存期間を 1、3、12、24 時間または 3、7、30 日から選べます。
- 保存先が同じ場合、手動でも自動でも、完全バックアップのファイル Seesea-user-data.zip を毎回更新します。

## インストールと更新

Android 6.0 以上を搭載した ARM64 端末に対応しています。オフライン用モデルは APK に含まれています。インストール後、Android のキーボード設定で Seesea を有効にし、使用するキーボードに指定してください。

0.81（1742、1752、1762）、0.72、0.74、0.76、0.78、0.80（1702、1712、1722）からは「Seesea について → アップデートを確認」で 0.81（ビルド 1772）に更新できます。インストール済みの APK が対応ビルドと一致すれば差分のみを、一致しない場合や検証に失敗した場合は APK 全体をダウンロードします。Wi-Fi の利用をおすすめします。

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

0.81（1772）のリリースには、[閲覧用のコード](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-code.zip)と、モデルや辞書を含む [ソースコード一式](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-source.zip) があります。最新のサンプルと開発参加者向けの資料は main ブランチをご覧ください。

入力候補のサンプルを実行するには、JDK 17 と Git LFS を用意してください。

```sh
git lfs install
git clone https://github.com/lib123sis-lab/Seesea.git
cd Seesea
git lfs pull
chmod +x gradlew
./gradlew -I examples/candidates/run.gradle :lib:lexicon:runExample
```

大容量ファイルが Git LFS ポインターのままの場合は、[0.81 のソーススナップショット](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81-1772/Seesea-0.81-source.zip) をダウンロードしてください。直接展開するか、プロジェクトのルートで `python tools/release/restore_snapshot_assets.py Seesea-0.81-source.zip` を実行します。

Android プロジェクトでは SDK 35、Build Tools 35.0.1、Python 3.11 以上を使用します。Windows では `./gradlew` を `.\gradlew.bat` に置き換えてください。PowerShell 7.2 以上では `pwsh -File tools/release/build-local.ps1` でもビルドできます。このスクリプトは Gradle のビルドキャッシュに書き込まず、ビルド成功後に結果を検証して重複するリソースを削除します。中間ファイルを残すには `-KeepCopies` を指定してください。

[ビルドとテスト](docs/RELEASE72.md) · [ネイティブライブラリの出典](docs/native70/README.md) · [モデルとリソース](docs/assets70/README.md) · [上流プロジェクト](https://github.com/fcitx5-android/fcitx5-android) · [ライセンス](LICENSE)

公開プロジェクトには 29 個の ARM64 ライブラリが付属しています。上流の 19 件については基準コミットとアーカイブのチェックサムを固定しています。一部の旧 JNI ライブラリとピンインライブラリを完全に再現できるかは、引き続き検証が必要です。リリース署名と個人向けの寄付設定は配布者がローカルで用意します。

## データの利用と開発への参加

[データ利用方針](DATA-RIGHTS.md) に基づき、Seesea 独自の評価データには MITNC 1.0 を適用します。Seesea は、自らが権利を留保できるデータを Anthropic およびその関連企業が使用することを禁止しています。ソフトウェアと第三者のリソースには、それぞれのライセンスが引き続き適用されます。

中国語または英語での [問題報告](https://github.com/lib123sis-lab/Seesea/issues/new/choose)、[組み込みの提案](https://github.com/lib123sis-lab/Seesea/issues/new?template=integration.yml)、[プルリクエスト](https://github.com/lib123sis-lab/Seesea/compare) を歓迎します。個人の入力履歴を公開しないよう、問題の再現にはテスト用の入力例をお使いください。
