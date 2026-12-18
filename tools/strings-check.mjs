#!/usr/bin/env node
// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors

/**
 * 文案 key 完整性检查（清单 F4）。
 *
 * 以 `app/src/main/res/values/strings.xml` 为基准，逐个对比其它 `values-*` 目录里
 * 存在的 `strings.xml`，分「缺失 key」和「多余 key」两段输出：
 *
 * - 缺失 key：基准里有、翻译里没有 → 该语言下会回落到英文（或直接显示 key 名）；
 * - 多余 key：翻译里有、基准里没有 → 通常是基准删了字符串但翻译没跟着删的残留。
 *
 * 任一未豁免项存在就 `process.exitCode = 1`，交给 `tools/verify.sh --static` 判 FAIL。
 * 豁免写在 `tools/verify/strings-allow.txt`：每行 `key`（对所有语言生效）或
 * `values-zh-rTW:key`（只对某个目录生效），`#` 起注释。
 *
 * 零依赖：只用 node 内置模块，不需要 npm install。
 */
import { existsSync, readFileSync, readdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = dirname(dirname(fileURLToPath(import.meta.url)));
const RES_DIR = join(ROOT, "app/src/main/res");
const BASE_DIR = "values";
const ALLOW_FILE = join(ROOT, "tools/verify/strings-allow.txt");

/**
 * `<string name="x">` 的 name。
 * 用 `(?![-\w])` 排除 `<string-array>` / `<string-x>`：翻译残留检查只关心单条 string。
 * 属性区用 `[^>]*`（能跨行，遇到 `>` 就停），所以换行写属性也能取到。
 */
const STRING_RE = /<string(?![-\w])([^>]*)>/g;
const NAME_RE = /\bname\s*=\s*"([^"]+)"/;

export function parseKeys(xmlText) {
    const keys = [];
    const duplicates = [];
    const seen = new Set();
    let match;
    STRING_RE.lastIndex = 0;
    while ((match = STRING_RE.exec(xmlText)) !== null) {
        const name = NAME_RE.exec(match[1]);
        if (!name) continue;
        const key = name[1];
        if (seen.has(key)) duplicates.push(key);
        else {
            seen.add(key);
            keys.push(key);
        }
    }
    return { keys, duplicates };
}

export function compareKeys(baseKeys, localeKeys) {
    const base = new Set(baseKeys);
    const locale = new Set(localeKeys);
    return {
        missing: baseKeys.filter((key) => !locale.has(key)).sort(),
        extra: localeKeys.filter((key) => !base.has(key)).sort(),
    };
}

/** 读豁免表：返回 `{ global: Set, byLabel: Map<label, Set> }`。 */
export function loadAllowTable(text) {
    const global = new Set();
    const byLabel = new Map();
    for (const rawLine of (text || "").split(/\r?\n/)) {
        const line = rawLine.replace(/(^|\s)#.*$/, "").trim();
        if (!line) continue;
        const colon = line.indexOf(":");
        if (colon > 0) {
            const label = line.slice(0, colon).trim();
            const key = line.slice(colon + 1).trim();
            if (!key) continue;
            if (!byLabel.has(label)) byLabel.set(label, new Set());
            byLabel.get(label).add(key);
        } else {
            global.add(line);
        }
    }
    return { global, byLabel };
}

export function isAllowed(allowTable, label, key) {
    if (allowTable.global.has(key)) return true;
    const scoped = allowTable.byLabel.get(label);
    return scoped ? scoped.has(key) : false;
}

export function splitAllowed(allowTable, label, keys) {
    const allowed = [];
    const remaining = [];
    for (const key of keys) {
        if (isAllowed(allowTable, label, key)) allowed.push(key);
        else remaining.push(key);
    }
    return { allowed, remaining };
}

function listLocaleDirs(resDir) {
    if (!existsSync(resDir)) return [];
    return readdirSync(resDir, { withFileTypes: true })
        .filter((entry) => entry.isDirectory())
        .map((entry) => entry.name)
        .filter((name) => name !== BASE_DIR && name.startsWith(`${BASE_DIR}-`))
        .filter((name) => existsSync(join(resDir, name, "strings.xml")))
        .sort();
}

/** 跑一遍完整检查，返回 `{ failures, lines }`（不直接退出，便于 self-test 复用）。 */
export function checkAll(resDir, allowTable) {
    const baseFile = join(resDir, BASE_DIR, "strings.xml");
    if (!existsSync(baseFile)) {
        return { failures: 1, lines: [`基准文案不存在：${baseFile}`] };
    }
    const base = parseKeys(readFileSync(baseFile, "utf8"));
    const lines = [`基准 ${BASE_DIR}/strings.xml：${base.keys.length} 个 key`];
    if (base.duplicates.length) {
        lines.push(`基准里重复定义（不影响判定，但建议合并）：${base.duplicates.join(", ")}`);
    }
    let failures = 0;
    const locales = listLocaleDirs(resDir);
    if (locales.length === 0) lines.push("没有找到其它 values-*/strings.xml，跳过对比。");
    for (const label of locales) {
        const locale = parseKeys(readFileSync(join(resDir, label, "strings.xml"), "utf8"));
        const diff = compareKeys(base.keys, locale.keys);
        const missing = splitAllowed(allowTable, label, diff.missing);
        const extra = splitAllowed(allowTable, label, diff.extra);
        lines.push("");
        lines.push(`-- ${label}（${locale.keys.length} 个 key）`);
        lines.push(`缺失 key：${missing.remaining.length}`);
        for (const key of missing.remaining) lines.push(`   - ${key}`);
        lines.push(`多余 key：${extra.remaining.length}`);
        for (const key of extra.remaining) lines.push(`   + ${key}`);
        const exempt = missing.allowed.length + extra.allowed.length;
        if (exempt > 0) {
            lines.push(`已豁免：${exempt}`);
            for (const key of missing.allowed) lines.push(`   ~ ${key}（缺失，已豁免）`);
            for (const key of extra.allowed) lines.push(`   ~ ${key}（多余，已豁免）`);
        }
        if (locale.duplicates.length) {
            lines.push(`同文件重复定义：${locale.duplicates.join(", ")}`);
        }
        if (missing.remaining.length || extra.remaining.length) failures++;
    }
    return { failures, lines };
}

function main(argv) {
    if (argv.includes("--self-test")) return selfTest();
    if (argv.includes("--help") || argv.includes("-h")) {
        console.log("用法：node tools/strings-check.mjs [--self-test]");
        console.log("对比 app/src/main/res/values/strings.xml 与其它 values-*/strings.xml。");
        console.log("豁免表：tools/verify/strings-allow.txt（key 或 values-xx:key，一行一个）。");
        return 0;
    }
    const allowText = existsSync(ALLOW_FILE) ? readFileSync(ALLOW_FILE, "utf8") : "";
    const allowTable = loadAllowTable(allowText);
    const { failures, lines } = checkAll(RES_DIR, allowTable);
    console.log("== 文案 key 完整性（F4） ==");
    lines.forEach((line) => console.log(line));
    console.log("");
    if (failures > 0) {
        console.log(`FAIL：${failures} 个 values-* 目录存在未豁免的缺失/多余 key。`);
        console.log("修：补翻译，或把确有原因的 key 写进 tools/verify/strings-allow.txt。");
        return 1;
    }
    console.log("PASS：所有 values-* 文案 key 与基准一致（豁免表之外没有差异）。");
    return 0;
}

/** 内联最小样本，验证「解析 + 对比 + 豁免」三段逻辑本身没坏。 */
function selfTest() {
    const baseXml = [
        "<resources>",
        '  <string name="a">A</string>',
        '  <string name="b" translatable="false">B</string>',
        '  <string name="c">C</string>',
        '  <string-array name="arr"><item>x</item></string-array>',
        "</resources>",
    ].join("\n");
    const localeXml = [
        "<resources>",
        '  <string name="a">甲</string>',
        '  <string name="c">丙</string>',
        '  <string',
        '      name="d">丁</string>',
        '  <string-array name="arr"><item>y</item></string-array>',
        "</resources>",
    ].join("\n");
    const base = parseKeys(baseXml);
    const locale = parseKeys(localeXml);
    const diff = compareKeys(base.keys, locale.keys);

    const failures = [];
    const expect = (label, actual, wanted) => {
        if (JSON.stringify(actual) !== JSON.stringify(wanted)) {
            failures.push(`${label}：期望 ${JSON.stringify(wanted)}，实际 ${JSON.stringify(actual)}`);
        }
    };
    expect("基准 key（应排除 string-array）", base.keys, ["a", "b", "c"]);
    expect("翻译 key（含跨行属性）", locale.keys, ["a", "c", "d"]);
    expect("缺失 key", diff.missing, ["b"]);
    expect("多余 key", diff.extra, ["d"]);

    const table = loadAllowTable("# 注释行\nb\nvalues-night:d\n");
    expect("全局豁免 b", splitAllowed(table, "values-zh-rCN", ["b", "c"]).remaining, ["c"]);
    expect("目录豁免 values-night:d", splitAllowed(table, "values-night", ["d"]).remaining, []);
    expect("目录豁免不跨界", splitAllowed(table, "values-v21", ["d"]).remaining, ["d"]);

    if (failures.length) {
        console.error("self-test FAIL");
        failures.forEach((line) => console.error(` - ${line}`));
        return 1;
    }
    console.log("self-test OK：解析/对比/豁免 共 7 项断言通过。");
    return 0;
}

process.exitCode = main(process.argv.slice(2));
