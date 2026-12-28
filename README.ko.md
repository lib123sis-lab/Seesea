# Seesea · Android용 오픈 소스 키보드

[简体中文](README.md) · [繁體中文](README.zh-TW.md) · [English](README.en.md) · [日本語](README.ja.md) · **한국어** · [Français](README.fr.md) · [Deutsch](README.de.md) · [Русский](README.ru.md)

Seesea는 Fcitx5 for Android를 기반으로 만든 오픈 소스 키보드입니다. 언어와 키 배열을 바꾸고, 키보드에 직접 손글씨를 쓰거나 말로 입력해 보세요. 병음 입력, 손글씨 인식, 음성 인식과 번역이 모두 기기에서 실행됩니다.

[공식 사이트](https://lib123sis-lab.github.io/Seesea/index.ko.html) · [2분 만에 만나는 Seesea](https://lib123sis-lab.github.io/Seesea/Seesea-overview.ko.mp4) · [개발자 후원](https://lib123sis-lab.github.io/Seesea/support.ko.html)

**[⚡ 고속 다운로드](https://lib123sis-lab.github.io/Seesea/index.ko.html#download)　·　[최신 정식 버전 0.81(1742)](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.81)　·　[0.70에서 데이터 옮기기](https://lib123sis-lab.github.io/Seesea/index.ko.html#migration)**

> 중국 본토에서 다운로드한다면 공식 사이트를 먼저 이용해 보세요. 병렬 다운로드, 대체 미러, 파일의 각 부분에 대한 체크섬 검증을 지원합니다.

Android APK 1650.50 MB(1,650,497,146바이트) · Windows EXE 79.72 MB(79,717,326바이트)

| 다운로드 경로 | Android 6 이상 · ARM64 | Windows 10 / 11 · x64 |
|---|---|---|
| GitHub | [APK 다운로드](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-arm64-v8a.apk) | [EXE 다운로드](https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| 중국 본토용 미러(외부 프록시) | [APK 미러](https://gh-proxy.org/https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-arm64-v8a.apk) | [EXE 미러](https://gh-proxy.org/https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| 공식 사이트 | [APK 병렬 다운로드](https://lib123sis-lab.github.io/Seesea/index.ko.html#download) | [EXE 병렬 다운로드](https://lib123sis-lab.github.io/Seesea/index.ko.html#windows) |

Windows 연동 앱으로 PC와 Android 휴대전화나 태블릿 사이에서 파일과 클립보드 내용을 주고받을 수 있습니다. 두 기기를 같은 네트워크에 연결하고 두 기기에서 기기 공유를 켜세요. 주변 기기 목록에서 받을 기기를 선택해 전송한 뒤 받는 기기에서 승인하세요.

세 경로에서 제공하는 APK는 서명이 같은 동일한 파일입니다. 지원 브라우저에서는 병렬로 내려받는 동안 각 부분을 검증합니다. 외부 미러를 이용했다면 [SHA-256 체크섬](https://lib123sis-lab.github.io/Seesea/SHA256SUMS.txt)과 비교하세요.

[릴리스 노트 및 체크섬](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.81) · [연동 가이드](docs/INTEGRATION.md) · [기여 가이드](CONTRIBUTING.md) · [토론](https://github.com/lib123sis-lab/Seesea/discussions)

## 0.81(1742)의 새로운 기능

- 키보드 레이아웃을 탭하면 전체 크기, 한 손, 좌우 분할, 플로팅 키보드가 차례로 바뀌고 길게 누르면 원하는 레이아웃을 바로 선택할 수 있습니다. 휴대전화에서도 플로팅 키보드의 가장자리를 끌어 크기를 조절하고 지정한 앱에서 자동으로 플로팅 키보드를 켤 수 있습니다.
- 키보드와 필기 입력 모두 후보 한자 위에 성조가 표시된 병음을 글자별로 볼 수 있습니다. 번체 후보와 실제 입력 결과의 차이를 줄였습니다. 병음 교정 옵션은 ‘후보 및 예측’으로 이동했습니다. 새로 설치할 때는 기본적으로 꺼져 있고 업데이트할 때는 기존 설정이 유지됩니다.
- 테마마다 리퀴드 글래스와 테마 색상을 따로 설정할 수 있습니다. 키보드 밝기는 최대 150%까지 조절할 수 있습니다. 그라데이션 테마에 빛이 흐르는 효과를 추가했으며 물과 우주 테마는 움직이는 미리보기를 지원합니다.
- 시스템 키 소리와 아델리펭귄 울음소리 등 10가지 키 소리 중에서 선택할 수 있습니다. 각 키를 개별적으로 켜거나 숨기거나 끌 수 있고 위쪽과 대각선 방향의 스와이프를 더 잘 인식합니다.
- 번역 바에서 선택한 언어와 순서가 즉시 저장됩니다. 키 소리, 키보드 레이아웃, 테마 밝기, 언어 순서도 백업됩니다. 음성 입력 시 배경이 사라지던 문제를 해결하고 클립보드의 이미지와 텍스트를 길게 눌렀을 때 표시되는 메뉴 형식을 통일했습니다.

## 설치 및 업데이트

Seesea는 Android 6.0 이상이 설치된 ARM64 기기를 지원합니다. APK에 오프라인 모델이 포함되어 있습니다. 설치한 뒤 Android 키보드 설정에서 Seesea를 사용 설정하고 입력 키보드로 선택하세요.

**0.72, 0.74, 0.76, 0.78 또는 0.80(1702, 1712, 1722)에서 업데이트**　**Seesea 정보 → 업데이트 확인**을 열어 0.81(1742)을 설치하세요. 기기에 설치된 APK가 지원 빌드와 일치하면 변경된 부분만 내려받습니다. 검증에 실패하면 전체 APK를 내려받습니다. Wi-Fi 사용을 권장합니다.

**0.70 정식 버전에서 데이터 이전**　현재 앱은 패키지 이름으로 `seesea.ime`을 사용합니다. 데이터가 복원되었는지 확인할 때까지 기존 앱을 유지하세요.

1. [데이터 이전용 0.71](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.71)을 다운로드해 0.70 위에 덮어 설치합니다.
2. 다운로드 폴더에 ZIP 백업을 내보냅니다.
3. 0.71에서 업데이트를 확인해 0.72를 별도 앱으로 설치한 다음 0.72에서 0.81으로 업데이트합니다.
4. Seesea를 사용 설정하고 **백업 및 복원**에서 ZIP을 가져옵니다. 데이터가 모두 복원되었는지 확인한 뒤 기존 앱을 삭제합니다.

**개발 빌드에서 데이터 이전**　디버그 빌드는 패키지 이름이 `.debug`로 끝나는 별도 앱입니다. ZIP 백업을 내보내고 0.81을 바로 설치한 다음 백업을 가져오세요. 데이터가 복원되었는지 확인한 뒤 기존 빌드를 삭제하세요.

## 코드 살펴보기

| 목표 | 시작할 곳 |
|---|---|
| 앱에서 9키 입력에 맞는 병음 후보 추리기 | [실행 가능한 예제](examples/candidates/CandidateExample.kt) · [JVM 모듈](lib/lexicon) |
| 단어의 후보 순위 개선 | [사전 생성](tools/lexicon/SEESEA_LEXICON.md) · [재현 가능한 입력 예시 제출](https://github.com/lib123sis-lab/Seesea/issues/new?template=candidate.yml) |
| 로컬 엔진, 손글씨, 음성 또는 번역 연동 | [인터페이스 및 수명 주기](docs/INTEGRATION.md) |
| 로컬 네트워크 전송 살펴보기 | [Android](app/src/main/java/org/fcitx/fcitx5/android/data/localsend) · [Windows](desktop/clipboard-sync) · [상호 운용성 테스트](docs/interop70.md) |
| 테마 및 애니메이션 변경 | [테마 코드](app/src/main/java/org/fcitx/fcitx5/android/data/theme) · [천체의 움직임](docs/celestial-motion.md) |

## 소스 코드 받기

0.81(1742) 릴리스는 [열람용 코드 압축 파일](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-code.zip)과 모델 및 사전이 포함된 [전체 소스 압축 파일](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-source.zip)을 함께 제공합니다. 최신 예제와 기여자를 위한 문서는 main 브랜치에 있습니다.

입력 후보 예제를 실행하려면 JDK 17과 Git LFS를 사용하세요.

```sh
git lfs install
git clone https://github.com/lib123sis-lab/Seesea.git
cd Seesea
git lfs pull
chmod +x gradlew
./gradlew -I examples/candidates/run.gradle :lib:lexicon:runExample
```

대용량 파일에 Git LFS 포인터만 남아 있다면 [0.81 소스 스냅샷](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-source.zip)을 다운로드하세요. 압축을 직접 풀거나 프로젝트 루트에서 `python tools/release/restore_snapshot_assets.py Seesea-0.81-source.zip`을 실행하면 됩니다.

Android 프로젝트에는 SDK 35, Build Tools 35.0.1, Python 3.11 이상이 필요합니다. Windows에서는 `./gradlew` 대신 `.\gradlew.bat`을 사용하세요. PowerShell 7.2 이상에서는 `pwsh -File tools/release/build-local.ps1`로 빌드할 수도 있습니다. 이 스크립트는 Gradle 빌드 캐시에 쓰지 않으며, 빌드가 성공하면 결과를 검증하고 중복된 리소스 사본을 정리합니다. 중간 파일을 유지하려면 `-KeepCopies`를 추가하세요.

[빌드 및 테스트](docs/RELEASE72.md) · [네이티브 라이브러리 출처](docs/native70/README.md) · [모델 및 리소스](docs/assets70/README.md) · [원본 프로젝트](https://github.com/fcitx5-android/fcitx5-android) · [라이선스](LICENSE)

공개 프로젝트에는 ARM64 라이브러리 29개가 포함되어 있습니다. 상위 프로젝트의 기준 버전 19개는 커밋과 압축 파일의 체크섬이 고정되어 있습니다. 일부 구형 JNI 및 병음 라이브러리를 정확히 재현할 수 있는지는 추가 검증이 필요합니다. 배포 서명과 개인 후원 설정은 배포자가 로컬에서 준비합니다.

## 데이터 이용 및 기여

[데이터 이용 정책](DATA-RIGHTS.md)에 따라 Seesea 자체 평가 데이터에는 MITNC 1.0을 적용합니다. Seesea는 권리를 유보할 수 있는 데이터를 Anthropic과 그 계열사가 사용하는 것을 금지합니다. 소프트웨어와 외부 리소스에는 각자의 라이선스가 계속 적용됩니다.

중국어나 영어로 [문제 신고](https://github.com/lib123sis-lab/Seesea/issues/new/choose), [연동 제안](https://github.com/lib123sis-lab/Seesea/issues/new?template=integration.yml), [풀 리퀘스트](https://github.com/lib123sis-lab/Seesea/compare)를 보내 주세요. 개인 입력 기록이 공개되지 않도록 문제를 재현할 때는 테스트용으로 만든 예시를 사용해 주세요.
