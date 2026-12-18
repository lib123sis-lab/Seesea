#!/usr/bin/env node
/**
 * 从 Gradle 单测 XML 里抽金线数字（`tools/verify.sh --golden` 用）。
 *
 * `CandidateGoldenTest` 每跑完一个类别就往 stdout 打一行：
 *
 *   golden category=word rows=1173 evaluated=1173 top1=0.9974 top3=1.0000 gated
 *   golden category=english rows=77 evaluated=0 top1=0.0000 top3=0.0000 advisory (not measured: no reading data)
 *
 * Gradle 把 stdout 收进 `TEST-*.xml` 的 `<system-out>`（可能是 CDATA，也可能转义），
 * 这里直接按行匹配，不依赖 XML 解析库。
 *
 * 输出（TSV，每个请求的类别一行，未找到的明确写 MISSING，绝不填 0 假装通过）：
 *
 *   OK	word	1173	1173	0.9974	1.0000	TEST-...CandidateGoldenTest.xml
 *   MISSING	english
 *
 * 用法：
 *   node tools/verify/parse-golden.mjs [结果目录] [类别...]
 *   默认目录 app/build/test-results/testDebugUnitTest
 *   默认类别 word phrase ninekey english
 *
 * 退出码：0 = 至少解析到一行；1 = 一行都没有（目录/文件缺失或格式变了）。
 */
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

const WANT_DEFAULT = ["word", "phrase", "ninekey", "english"];
const resultsDir = process.argv[2] ?? "app/build/test-results/testDebugUnitTest";
const wanted = process.argv.slice(3).length > 0 ? process.argv.slice(3) : WANT_DEFAULT;

const LINE = /golden category=(\S+) rows=(\d+) evaluated=(\d+) top1=([0-9.]+) top3=([0-9.]+)/;

function unescapeXml(text) {
    return text
        .replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, "$1")
        .replace(/&lt;/g, "<")
        .replace(/&gt;/g, ">")
        .replace(/&quot;/g, '"')
        .replace(/&apos;/g, "'")
        .replace(/&#(\d+);/g, (_, code) => String.fromCharCode(Number(code)))
        .replace(/&amp;/g, "&");
}

/** @type {Map<string, {rows:number,evaluated:number,top1:string,top3:string,file:string}>} */
const found = new Map();

if (existsSync(resultsDir)) {
    for (const name of readdirSync(resultsDir).sort()) {
        if (!name.endsWith(".xml")) continue;
        let xml;
        try {
            xml = readFileSync(join(resultsDir, name), "utf8");
        } catch {
            continue;
        }
        for (const rawLine of unescapeXml(xml).split(/\r?\n/)) {
            const match = LINE.exec(rawLine);
            if (!match) continue;
            const category = match[1];
            if (!wanted.includes(category)) continue;
            const current = found.get(category);
            const evaluated = Number(match[3]);
            // 同一类别可能出现在多个 XML（重跑残留）里：留 evaluated 最大的一份。
            if (current === undefined || evaluated >= current.evaluated) {
                found.set(category, {
                    rows: Number(match[2]),
                    evaluated,
                    top1: match[4],
                    top3: match[5],
                    file: name,
                });
            }
        }
    }
}

let hits = 0;
for (const category of wanted) {
    const value = found.get(category);
    if (value === undefined) {
        console.log(`MISSING\t${category}`);
        continue;
    }
    hits += 1;
    console.log(
        [
            "OK",
            category,
            String(value.rows),
            String(value.evaluated),
            value.top1,
            value.top3,
            value.file,
        ].join("\t"),
    );
}

if (hits === 0) {
    console.error(`未找到数字：${resultsDir} 下没有任何 "golden category=..." 行`);
    process.exit(1);
}
