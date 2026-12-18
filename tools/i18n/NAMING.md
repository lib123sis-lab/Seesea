# 字符串命名与分组规则（UNI-3）

本文件是 `tools/i18n/check_locales.py` 的规则说明，二者必须同步更新。
适用范围：`app/src/main/res/values*/strings*.xml` 等所有字符串资源。

## 1. key 命名

| 规则 | 说明 |
| --- | --- |
| 字符集 | 小写 snake_case：`^[a-z][a-z0-9_]*$` |
| 下划线 | 不允许首尾下划线，也不允许连续 `__` |
| 模块前缀 | 新字符串用 `i18n_<模块>_<用途>`；模块必须在白名单内 |
| 三语同批 | 新增 key 必须同一提交补齐 `values`（英）、`values-zh-rCN`、`values-zh-rTW`，否则校验失败 |

模块白名单（`I18N_MODULE_ALLOWLIST`）：

```
battery character comma correction dict entities fix fix2 float guide im inline input kb license link m2 misc models ninekey personal power qs rime runtime screenshot settings storage theme tr trh
```

新增模块时：在 `check_locales.py` 白名单里加一行 → 在下面第 2 节的文件表里登记 → 同步更新本文件与
`docs/development-v058/iteration18/hardening-20261114/I18N.md`。

历史遗留例外（上游真实在用、改名会牵动 Kotlin，仅提示不报错，见 `LEGACY_NAME_ALLOWLIST`）：
`_not_available_`、`import_`、`default_`、`_cannot_be_empty`。

## 2. 分组：一个文件只放一族

| 文件 | 允许的族 |
| --- | --- |
| `strings_i18n_battery.xml` | `i18n_battery` |
| `strings_i18n_dict.xml` | `i18n_dict` |
| `strings_i18n_entities.xml` | `i18n_entities` |
| `strings_i18n_fix.xml` | `i18n_fix`、`i18n_im`、`i18n_theme` |
| `strings_i18n_fix2.xml` | `i18n_fix2` |
| `strings_i18n_float.xml` | `i18n_float` |
| `strings_i18n_guide.xml` | `i18n_guide` |
| `strings_i18n_inline.xml` | `i18n_inline` |
| `strings_i18n_input.xml` | `i18n_input`、`i18n_ninekey`、`i18n_kb` |
| `strings_i18n_link.xml` | `i18n_link` |
| `strings_i18n_misc.xml` | `i18n_misc` |
| `strings_i18n_misc2.xml` | `i18n_m2` |
| `strings_i18n_license.xml` | `i18n_license` |
| `strings_i18n_models.xml` | `i18n_models` |
| `strings_i18n_ninekey_pack.xml` | `i18n_ninekey` |
| `strings_i18n_personal_dict.xml` | `i18n_personal` |
| `strings_i18n_power.xml` | `i18n_power` |
| `strings_i18n_qs.xml` | `i18n_qs` |
| `strings_i18n_settings.xml` | `i18n_settings` |
| `strings_i18n_theme.xml` | `i18n_theme` |
| `strings_i18n_translate.xml` | `i18n_tr` |
| `settings_search.xml` | `settings_search`、`settings` |
| `settings_strings.xml` | `settings`、`mascot`、`legacy` |
| 未登记的文件 | `legacy`（上游遗留键） |
| `strings.xml` | 豁免（上游混合文件，新增键仍受命名规则约束） |

> `strings_i18n_ui_batch.xml` 已拆分并登记为 `strings_i18n_settings.xml` /
> `strings_i18n_battery.xml` / `strings_i18n_power.xml`；未登记的文件仍只允许 `legacy`，
> 不要把新模块的键塞回 `strings.xml`。

族的判定：

1. `i18n_<module>_…` → `i18n_<module>`；
2. 否则按已知前缀：`clipboard_sync_…`、`clipboard_…`、`settings_search_…`、`settings_…`、
   `search_page_…`、`search_manual_…`、`mascot_…`、`grid_…`、`table_…`、`exception_…`、`plugins_…`；
3. 其余 → `legacy`。

连续性要求：**同一族的 key 必须连续出现**。同一族被别的族切成两段即违规
（例如九键键插在 voice 文案中间）。新增键时追加到本族块的末尾或新建独立文件，不要插进其它族中间。

## 3. 运行

```bash
python tools/i18n/check_locales.py              # 报告模式：命名/分组问题只告警
python tools/i18n/check_locales.py --strict     # CI 门禁：命名 + 分组问题都算错误，退出码 1
python tools/i18n/check_locales.py --json       # 机器可读
```

当前基线（2026-12-06）：`values` / `values-zh-rCN` / `values-zh-rTW` 各 **2009** 个 key，
`--strict` 通过（命名 0 问题、分组 0 问题）。

## 4. 新增字符串的操作顺序

1. 确认目标族与文件（第 2 节），新模块先登记。
2. 三语同一位置追加，保持同族连续。
3. 运行 `check_locales.py --strict`，必须通过。
4. 若新增的是失败原因文案，遵循 `I18N.md` 第 4 节的文案规则与术语表。

- `strings_i18n_comma.xml`：`i18n_comma_*`（逗号键长按菜单）
- `strings_i18n_correction.xml`：`i18n_correction_*`（自动纠错模型页）
