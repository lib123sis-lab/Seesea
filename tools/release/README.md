# tools/release

发布相关工具：生成/核对 `docs/RELEASES.md`、检查版本与台账一致、检查四份核心文档的链接与单一事实源、发布前门禁、PR 变更片段检查。

安全基调：**默认全部 dry-run/只读**。唯一会写 GitHub 的是 `publish_public_apk.py --apply`，且它只对**已存在的** Release 执行 `gh release upload`（可 `--clobber` 替换同名资产），从不创建/编辑/删除 Release，也不动 tag。其余脚本只调用 `gh api`（GET）、`git` 与本地文件。

## 本地成品检查

在仓库根目录运行下列命令。基包与目标包使用同一渠道实际签名原件。检查脚本在临时目录流式重建增量，核对目标包摘要、资源描述、模型字节和打包顺序，退出后移除临时补丁。

```powershell
python -B tools/release/test_update_replay.py
python -B tools/native70/audit.py --apk $target
python -B tools/release/audit_efficiency.py $target --base $previous
$env:SEESEA_APK = $target
python -B -m unittest discover -s tests/settings -p test_settings_contracts.py
```

增量文件达到完整包的 80% 时不提供该差分，仍校验完整包分块。实际发版还要按清单验证更新计划签名、镜像下载与应用内安装。模型更新可改变字节和顺序，须单独核实识别、翻译、加载和内存表现。重复条目的理论占用包含多处必须保留的授权文本和不同配置资源，不能直接当作可节省空间。

## 前置

- `git`、`gh` 在 `PATH`；`gh auth status` 已登录且对 `lib123sis-lab/Seesea` 有读权限。
- Python 3.10+（只使用标准库）。Windows 上如果 `python` 是应用商店存根，用 DSH bundled Python：
  `python3`。

## 脚本

### `gen_releases.py` — 生成 Release 索引

从 GitHub Releases（`gh api`）读取含 `.apk` 资产的 Release，生成 `docs/RELEASES.md` 中两个标记之间的表格：

```
<!-- BEGIN GENERATED RELEASE INDEX（tools/release/gen_releases.py --write） -->
<!-- END GENERATED RELEASE INDEX -->
```

```bash
python tools/release/gen_releases.py --diff docs/RELEASES.md    # 看草案 diff，退出码 1 表示有差异
python tools/release/gen_releases.py --check docs/RELEASES.md   # CI：不一致则失败
python tools/release/gen_releases.py --write docs/RELEASES.md   # 只替换标记块
python tools/release/gen_releases.py --json                     # 机器可读，便于二次处理
```

离线/排障时先把 API 结果存成 JSON，再用 `--from-json`：

```bash
gh api --paginate --slurp repos/lib123sis-lab/Seesea/releases?per_page=100 > /tmp/releases.json
python tools/release/gen_releases.py --from-json /tmp/releases.json --json
```

表格列：Release tag / 发布（+08）/ 类型 / Tag 提交 / APK 资产（名称、大小、SHA-256）。Tag 提交优先取本地 tag，缺失时用 `git ls-remote --tags origin` 回退；两者都没有写「未记录」。

### `check_versions.py` — 版本与台账一致

```bash
python tools/release/check_versions.py
python tools/release/check_versions.py --skip-network   # 无 gh 授权时做本地检查
```

校验：

- `gradle.properties` 的 `buildVersionName`
- `Versions.kt` 的 `baseVersionCode` / `baseVersionName`，以及 arm64 `versionCode = base * 10 + 2`
- `docs/RELEASES.md`「当前 Latest」表的 tag / APK 文件名 / 大小 / SHA-256 / versionName / versionCode
- GitHub Latest 的 tag 与 APK 资产（文件名、大小、`digest`）
- 本地是否有该 tag、tag 是否为 `HEAD` 祖先（缺失只警告）
- `CHANGELOG.md` 顶部 80 行是否提到当前版本（缺失只警告）

### `check_doc_links.py` — 文档单一事实源

```bash
python tools/release/check_doc_links.py
python tools/release/check_doc_links.py --strict   # warning 也算失败
```

检查 `PROJECT_STATUS.md`、`CHANGELOG.md`、`docs/HANDOVER.md`、`docs/RELEASES.md`、`docs/README.md`、`docs/DEVELOPMENT_STANDARD.md`：

- 相对链接目标存在；
- `#anchor` 命中 GitHub 标题锚点（支持中文、重复标题后缀）；
- 四份核心文档的必需交叉链接齐全；
- 发布指纹（tag + 大小 + SHA-256，或「最近发布/最近构建」行的大小/SHA）不出现在 `PROJECT_STATUS.md` / `HANDOVER.md`（除非同行链接 `RELEASES`）；
- 警告重复的「发布台账/发布摘要」标题与过时的「当前 Latest」叙述。

### `publish_public_apk.py` — 公开镜像上传（会写 GitHub）

把已验证的 APK 以规范名上传到公开仓 `lib123sis-lab/penguin-clipboard-sync` 的**已有** Release。默认 dry-run，只有 `--apply` 才真正上传。

```bash
# 1) 只看计划：版本、APK、摘要、私有仓/公开仓现状
python tools/release/publish_public_apk.py --apk path/to/app-debug.apk

# 2) 真正上传（同名资产已存在且内容不同时必须显式 --clobber）
python tools/release/publish_public_apk.py --apk path/to/app-debug.apk --apply

# 3) 上传后下载并重算摘要（慢，发布后抽查）
python tools/release/publish_public_apk.py --apk path/to/app-debug.apk --apply --deep-verify

# 4) 安全复现 gh release upload 的参数错误（不上传）
python tools/release/publish_public_apk.py --reproduce-arg-errors
```

流程：

1. 从 `gradle.properties` 的 `buildVersionName` 与 `Versions.kt` 的 `baseVersionCode` 推导 `versionCode = base * 10 + 2`（arm64）；
2. 校验 APK 存在、大小 > 0、SHA-256；可选校验/生成同名 `.sha256` 旁车（`--write-sidecar`）；
3. 校验私有仓 `v<versionName>-<versionCode>` 的 Latest/资产中存在同摘要 APK（`--skip-private-check` 可跳过离线）；
4. 公开仓同 tag 的同名资产：内容相同 → no-op；不同且未给 `--clobber` → 失败；
5. 需要时把 APK 复制/硬链接到临时目录并命名为 `fcitx5-<versionName>-<versionCode>-arm64-debug.apk`，同时生成 `asset.sha256`；
6. 用 argv 数组调用 `gh release upload <tag> <apk> <sha256> --repo ... --clobber`（不拼 shell 字符串）；
7. 上传后用 `gh release view --json assets` 回读 name/size/digest，`--deep-verify` 再下载重算；
8. 任何一步失败都非零退出；不会创建 Release、不会改 tag、不会删除其它资产。

### `release_prepublish.py` — 发布前门禁

```bash
python tools/release/release_prepublish.py                 # 只检查
python tools/release/release_prepublish.py --write         # 先重写 RELEASES 生成块，再检查
python tools/release/release_prepublish.py --skip-network  # 无 gh 授权时只做本地检查
```

依次执行：`check_versions.py` →（可选）`gen_releases.py --write docs/RELEASES.md` → `gen_releases.py --check docs/RELEASES.md` → `check_doc_links.py --strict`。任一步失败立即停止。

### `pr_check.py` — PR 变更片段检查

```bash
python tools/release/pr_check.py
python tools/release/pr_check.py --base origin/main
python tools/release/pr_check.py --allow-no-fragment   # 明确的 docs-only 例外
```

改动含 `app/src/main/**` 或 `native/**` 时，必须有 `CHANGELOG.md` 修改或 `docs/changelog.d/YYYYMMDD-<slug>.md` 片段；片段格式见 `docs/CHANGELOG_FRAGMENTS.md`。文档改动不强制片段，但会跑 `check_doc_links.py --strict`。

### `verify_backup_name.py`（tools/backup）

```bash
python tools/backup/verify_backup_name.py --file backup.zip --device Pixel-8
python tools/backup/verify_backup_name.py --file backup.zip --device Pixel-8 --apply --check
```

按 `docs/BACKUP_NAMING.md` 生成/校验 `fcitx5-user-data_<device>_v<versionName>_<时间>.zip`（App 风格含 `:`，可移植形式为 `YYYYMMDDTHHMMSSZ`）；只重命名已导出的 ZIP，不改归档内容，不覆盖同名文件。

### `check_pat3_wiring.py`

```bash
python tools/release/check_pat3_wiring.py
python tools/release/check_pat3_wiring.py --allow-unwired
```

统计 `app/src/main/java` 下 `LogBatcher` 的生产引用；截至 2026-11-14 已检测到 1 处（`AndroidLocalDiagnostics`），应返回 0。若并行接线未合入、重新回到 0 引用，则用 `--allow-unwired` 只报告。背景见 `docs/PAT3_LOG_BATCHING.md`。

## CI 建议

```yaml
- run: python tools/release/check_doc_links.py --strict
- run: python tools/release/check_versions.py
- run: python tools/release/gen_releases.py --check docs/RELEASES.md
- run: python tools/release/pr_check.py --base "origin/${{ github.base_ref }}"
- run: python tools/release/check_pat3_wiring.py   # 已接线；未合入时改 --allow-unwired
```

前两步不需要网络（`check_versions.py` 在无 `gh` 时可用 `--skip-network`）；生成索引与版本检查需要 `GH_TOKEN`。CI 里**不要**给 `contents: write`，也不要调用 `publish_public_apk.py --apply`；上传只允许发布负责人在本地显式执行。

## 手工兜底流程

脚本或网络不可用时，按下面顺序手工核对，并在 PR/提交说明里写明「手工兜底」：

1. `gh release list -R lib123sis-lab/Seesea --limit 30` 确认 Latest tag 与日期。
2. `gh release view <tag> -R lib123sis-lab/Seesea --json assets` 读取 APK 名称、`size`、`digest`；digest 应与 `.sha256` 附件、下载后的 `sha256sum` 三者一致。
3. 只改 `docs/RELEASES.md` 的「当前 Latest」和对应版本行；`PROJECT_STATUS.md`/`HANDOVER.md` 只加链接或改日期，不复制大小/哈希。
4. 如果自动索引块缺失：先手工补上两行标记，再运行 `--write`；不要把整张表手写进标记块。
5. 提交前跑 `check_doc_links.py`；没有 `gh` 时 `check_versions.py --skip-network` 至少验证本地版本源与台账。
6. 公开镜像上传失败（无 gh/网络）：先 `publish_public_apk.py --apk ...` 记下它打印的规范名与摘要，再手工 `gh release upload <tag> <apk> <sha256> --repo lib123sis-lab/penguin-clipboard-sync --clobber`；上传后用 `gh release view <tag> --json assets` 核对 name/size/digest。不要手工 `gh release create`。

## 安全边界

- 默认只读：`gen_releases.py`、`check_versions.py`、`check_doc_links.py`、`release_prepublish.py`、`pr_check.py`、`check_pat3_wiring.py`、`verify_backup_name.py`（无 `--apply`）都不写网络。
- 唯一写 GitHub 的是 `publish_public_apk.py --apply`：只对已存在的 Release 执行 `gh release upload`，可 `--clobber` 替换同名资产；不调用 `gh release create/edit/delete`，不改 tag。
- `gen_releases.py --write` 只替换标记块；标记缺失时拒绝写入，避免覆盖手写内容。
- `verify_backup_name.py --apply` 只重命名本地 ZIP，拒绝覆盖。
- 不写 `outputs/`、`app/build/` 或任何 APK；不修改 tag。
