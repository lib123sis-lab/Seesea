#!/usr/bin/env node
/**
 * 统计 Gradle 单测 XML 里的用例数（`tools/verify.sh` 的 --unit / --golden 用）。
 *
 * 用法：
 *   node tools/verify/count-tests.mjs [结果目录] [--match A,B,C]
 *
 *   --match 只统计文件名里包含任一子串的 XML（金线档只关心自己的几个类）。
 *
 * 输出一行：tests=N failures=N errors=N skipped=N
 * 目录不存在时输出全 0 并以 0 退出（由调用方结合 BUILD 行判断成败）。
 */
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

const args = process.argv.slice(2);
const dir = args[0] && !args[0].startsWith("--") ? args[0] : "app/build/test-results/testDebugUnitTest";
const matchIndex = args.indexOf("--match");
const matches =
    matchIndex >= 0 && args[matchIndex + 1]
        ? args[matchIndex + 1].split(",").map((s) => s.trim()).filter(Boolean)
        : [];

let tests = 0;
let failures = 0;
let errors = 0;
let skipped = 0;

if (existsSync(dir)) {
    for (const name of readdirSync(dir)) {
        if (!name.endsWith(".xml")) continue;
        if (matches.length > 0 && !matches.some((needle) => name.includes(needle))) continue;
        let xml;
        try {
            xml = readFileSync(join(dir, name), "utf8");
        } catch {
            continue;
        }
        tests += (xml.match(/<testcase\b/g) || []).length;
        failures += (xml.match(/<failure\b/g) || []).length;
        errors += (xml.match(/<error\b/g) || []).length;
        skipped += (xml.match(/<skipped\b/g) || []).length;
    }
}

console.log(`tests=${tests} failures=${failures} errors=${errors} skipped=${skipped}`);
