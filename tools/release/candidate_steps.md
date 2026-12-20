# Seesea 0.74 逐键候选回放

使用 Python 3.10 以上版本和标准库。所有命令从仓库根目录执行。Windows 如无 Python 命令，可使用已有的 uv 管理的离线解释器。

## 离线自测

```powershell
uv run --offline python -B -m unittest discover -s tools/release -p test_candidate_steps.py -v
```

测试仅用合成候选和模拟命令返回值，覆盖回落、消失、候选缺失、界面节点顺序、按键坐标、截图哈希和失焦中止。不能据此宣称实机通过。

## 采样

只使用无个人数据的专用 Android 15 API 35 模拟器，竖屏 1080×2400，默认高度、中文 26 键。预先安装 review/auto/M-23b/fixture-app 的 M23Activity 和待测 Seesea，选择 seesea.ime 的 FcitxInputMethodService。确保无通知、权限弹窗及剪贴板建议。不要操作模拟器，避免焦点竞争。每轮指定一个不存在的输出目录。示例中的设备编号和 adb 路径按实际环境填写。

```powershell
uv run --offline python tools/release/candidate_steps.py capture "$env:TEMP/seesea074-first" --serial emulator-5554 --adb adb --case jinjinyouwei --case jjyw
uv run --offline python tools/release/candidate_steps.py capture "$env:TEMP/seesea074-all" --serial emulator-5554 --adb adb --xml
```

省略 --case 跑全部十组。程序主动打开专用测试输入框，检查前台窗口和输入法进程，每组点击 CLEAR 后按键。每键默认至少等待 0.4 秒，--delay 可设为 0.05 至 10 秒。run.json 记录版本、键序、截图摘要和按键命令返回至开始截图之间的等待毫秒数，含窗口核验耗时。采样间隔还包含截图和可选 XML 开销，不能用于评估连续快打、首帧时延或上屏正确性。程序不会点选候选。原图含整个模拟器屏幕，只保存在本地，切勿提交到仓库。

## 回放与判定

打开输出目录中的 replay.html，依次检查输入串、首栏和键盘位置。点击候选区域可看完整截图。若首帧键盘不匹配、输入串错误或候选行被遮挡，请另建目录重新采样。

默认只截屏，首次退出码 2 表示待核对。可选 --xml 在截屏后尝试 UIAutomator，仅读取候选栏中有明确连续排名的 Seesea 无障碍描述，不留存 XML。系统可能只暴露测试应用节点。XML 比图片晚，候选刷新或只暴露部分节点时以截图为准。

在 review.json 中按图片文件名填写 row，保留 sha256 原值。按从左到右顺序抄录所有可见候选，如 `["今天","津津有味"]`。确认没有候选才填 `[]`。保留 null 会优先用可解析的 XML，无法解析则记为 UNKNOWN。填写的数组覆盖 XML。每次修改后离线重跑。

```powershell
uv run --offline python tools/release/candidate_steps.py replay "$env:TEMP/seesea074-first"
```

report.json 列出每个前缀的首选、目标、实际可见排名、门槛和证据来源。哈希校验用于发现截图被替换及串用其他轮次的标注。缺帧、乱序或校验失败会中止。缺失观测不会被当作候选消失。

- 津津有味从第 7 至 9 键须在前二，第 10 至 12 键须连续首选。简拼 jjyw 须最终首选。
- 常觉亏欠、将奈之何、猖獗、我不明白、我等会儿给你打电话及混拼上海虹桥、南京南站、北京南站均以最终首选为这套回归的目标。它们是测试预期，实际结果由采样决定。
- 所有相邻可观测步骤均比较目标的可见排名。DISAPPEARED 表示从首栏消失，REGRESSED 表示排名数字增大，MISS 表示违反指定门槛。任一出现即退出 1。没有上述异常但仍有 UNKNOWN 时退出 2。所有步骤有证据且通过时退出 0。命令或环境错误也会返回非零并打印异常。
