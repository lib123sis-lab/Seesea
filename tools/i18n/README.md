# tools/i18n

无需 Gradle 的字符串资源校验工具。命名与分组规则见 [NAMING.md](NAMING.md)，规则文档与
`check_locales.py` 必须同步更新。

```bash
# 全量一致性 + 命名/分组（CI 门禁）
python tools/i18n/check_locales.py --strict

# 设置搜索索引：别名表 + 二级页标题
python tools/i18n/check_search_aliases.py

# 用户可见中文硬编码扫描
python tools/i18n/check_hardcoded.py

# 未使用 key（默认 dry-run）
python tools/i18n/unused_strings.py
```

三个脚本都是「有错误才退出码 1」，CI 可以直接调用；无需安装依赖，Python 3.8+ 即可。

## check_locales.py

校验 `values` / `values-zh-rCN` / `values-zh-rTW` 的 key 集合、格式参数、命名与分组。

| 参数 | 说明 |
| --- | --- |
| `--res-dir <dir>` | 资源根目录，默认 `app/src/main/res` |
| `--json` | 输出机器可读报告 |
| `--strict-naming` | 命名问题升级为错误 |
| `--strict` | 命名 + 分组问题都升级为错误（CI 用这个） |

检查项：XML 解析、同语言重复 key、与 `values` 的缺失/多出、`%s` 类格式参数签名一致、
`i18n_<模块>_` 模块白名单、逐字未翻译提示、单文件单族（`FILE_EXPECTED_FAMILIES`）与同族连续性。

## check_search_aliases.py

校验设置搜索的静态索引，不跑 Gradle 也能发现「搜不到某个设置页/二级页」。

| 参数 | 说明 |
| --- | --- |
| `--java <path>` | 别名表 `SettingsSearchAliases.java` |
| `--actions <path>` | 枚举所在 `SettingsActions.kt` |
| `--catalog <path>` | 索引 `SettingsSearchCatalog.kt` |
| `--fragment <path>` | 二级页定义 `KeyboardSettingsFragment.kt` |
| `--res-dir <dir>` | 字符串目录，可重复；默认 `values`、`values-zh-rCN`、`values-zh-rTW` |
| `--json` | 输出机器可读报告 |

检查项：`SettingsDestination` 每个枚举都有 case 且无多余 case；每组的简中/繁中/英文/拼音首字母四段
非空、简繁含汉字、英文含 ASCII、首字母只含小写字母数字空格；`section(...)` 登记的二级页 key 在
设置页里真实存在，标题资源在三语目录中都存在。

```bash
python tools/i18n/check_search_aliases.py
python tools/i18n/check_search_aliases.py --res-dir app/src/main/res/values
```

## check_hardcoded.py

扫描 `app/src/main/java` 里带中文的字符串字面量，把「用户可见文案」与「数据表/词表」分开。

| 参数 | 说明 |
| --- | --- |
| `--root <dir>` | 扫描根目录，可重复，默认 `app/src/main/java` |
| `--ui-only` / `--all` | 只看用户可见，或全部 |
| `--json` | 机器可读 |
| `--strict <N>` | 用户可见硬编码超过 N 条时退出码 1 |

## unused_strings.py

静态引用分析：`R.string.*`、`@string/*`、`getIdentifier("…")` 与源码标识符 token 双重判断。

| 参数 | 说明 |
| --- | --- |
| `--exclude-file <glob>` | 跳过某文件的 key，可重复 |
| `--exclude-key <key>` / `--exclude-prefix <p>` | 手工排除 |
| `--json` | 机器可读 |
| `--apply` | 跨三语同步删除（删前自检 XML、保留行尾）；默认 dry-run |

## CI

`tools/ci/run_checks.mjs` 会依次跑 `check_locales.py` 与 `check_search_aliases.py`；
找不到 Python 时打印 skip（CI 环境用 python3）。
