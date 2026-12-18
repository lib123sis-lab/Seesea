# 在自己的项目中使用 Seesea

## 复用九键与分段选词逻辑

将 [0.70 JVM 包](https://github.com/lib123sis-lab/Seesea/releases/download/v0.70/seesea-lexicon-0.70.jar) 放入 Kotlin/JVM 项目的 libs 目录，使用 JDK 17、Kotlin 标准库，在模块的 Gradle dependencies 中加入 `implementation(files("libs/seesea-lexicon-0.70.jar"))`。也可以直接阅读 [lexicon 源码](../lib/lexicon/src/main/java/org/fcitx/fcitx5/android/data)。词表和排序策略由调用方提供。

```kotlin
import org.fcitx.fcitx5.android.data.pinyin.NineKeyPinyinModel

fun matches(keys: String, readings: List<String>) =
    readings.filter { NineKeyPinyinModel.encode(it) == keys }

// matches("64", listOf("ni", "mi", "hao")) 得到 [ni, mi]
```

[完整示例](../examples/candidates/CandidateExample.kt) 用 Dictionary 接入自定义词表，验证同码消歧、去重和分段选词。替换示例里的 map 即可试用自己的数据。PartialCommitJoiner 用于将连续选出的片段合并为学习样本，合并结果不要再次写入编辑器。

```sh
./gradlew -I examples/candidates/run.gradle :lib:lexicon:runExample :lib:lexicon:test :lib:lexicon:jar
```

## 在 Android 工程中开发

下列接口在应用进程内使用。0.70 没有向其他应用开放读取输入内容的远程服务。

| 目标 | 入口和约定 |
| --- | --- |
| 接入候选引擎 | [FcitxAPI](../app/src/main/java/org/fcitx/fcitx5/android/core/FcitxAPI.kt) 读取、校验与选择候选。用 [FcitxGateway](../app/src/main/java/org/fcitx/fcitx5/android/core/FcitxGateway.kt) 的窄接口做隔离测试。 |
| 防止重复上屏 | [EditorStateContract](../app/src/main/java/org/fcitx/fcitx5/android/input/modes/EditorStateContract.kt) 校验编辑会话、组合版本和布局。 |
| 替换推理实现 | [翻译](../app/src/main/java/org/fcitx/fcitx5/android/input/translation/TranslationClient.kt) · [听写](../app/src/main/java/org/fcitx/fcitx5/android/input/voice/VoiceWindow.kt) · [手写](../app/src/main/java/org/fcitx/fcitx5/android/input/handwriting/OfflineRecognition.kt)。切换编辑器时取消旧任务，释放推理资源。 |
| 扩展互传 | [客户端与接收端](../app/src/main/java/org/fcitx/fcitx5/android/data/localsend)。用合成文本和文件验证接受、拒绝、超时和取消。 |

### 选择一页中的候选

1. 使用 `getCandidatesForEvent(event, offset, limit)` 获取窗口。返回空值时丢弃这次请求。
2. 展示窗口内的候选，保留原始位置 i、文本、client、panel 以及同一个 event。过滤和重排后仍保留原始索引。
3. 用户点击后调用 `selectCandidateForEvent(event, offset + i, text, client, panel)`。返回 false 时刷新窗口，禁止用旧索引重试或直接提交文本。

[提出接口需求](https://github.com/lib123sis-lab/Seesea/issues/new?template=integration.yml) 时请说明输入、输出、失败情况和测试方法。
