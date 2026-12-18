#!/usr/bin/env node
/**
 * English candidate export for the golden gate (`tools/eval/english-gate.mjs`).
 *
 * The JVM `CandidateGoldenTest` cannot judge `english` rows: the fixture has no
 * Latin readings, so `SyllableAligner` never aligns. This script reproduces the
 * runtime path for a Latin tail on the 26-key keyboard instead:
 *
 *   `CandidateLayers.LatinCandidates.extract(preedit, syllables, exactHit)`
 *   + `T9EnglishSuggestions` (the whole `t9-en.txt`, `--max-words` only bounds it)
 *   + `NineKeyPinyinModel.syllables()` for the "this tail is pinyin" check.
 *
 * Rules mirrored from production:
 *   - only the trailing run of ASCII letters is considered;
 *   - only exact dictionary words of four letters or more can coexist with
 *     a multi-syllable pinyin reading; single syllables remain Chinese;
 *   - never offer a suffix that drops part of the typed composition;
 *   - at most three chips, in that order (`MAX_ENGLISH`).
 *
 * Output: `input<TAB>cand1,cand2,...`, the format `tools/eval/topk.mjs` consumes.
 *
 * Usage:
 *   node tools/eval/english-export.mjs [--out <file>] [--max-words 20000]
 *                                      [--verbose] [--json]
 *
 * Exit codes: 0 wrote the export, 2 usage/IO error.
 */
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const GOLDEN = resolve(ROOT, "app/src/main/assets/eval/golden-candidates.tsv");
const T9_EN = resolve(ROOT, "app/src/main/assets/usr/share/fcitx5/pinyin/t9-en.txt");
const DEFAULT_OUT = resolve(ROOT, "work/english-export.tsv");

// `NineKeyPinyinModel.SYLLABLES` (libime pinyindata 1.1.12), verbatim.
const SYLLABLES =
    "a ai an ang ao ba bai ban bang bao bei ben beng bi bian biang biao bie bin bing bo bong bu ca cai can cang cao ce cen ceng cha chai chan chang chao che chen cheng chi chong chou chu chua chuai chuan chuang chui chun chuo ci cong cou cu cuan cui cun cuo da dai dan dang dao de dei den deng di dia dian diao die din ding diu dong dou du duan dui dun duo e ei en eng er fa fan fang fei fen feng fiao fo fou fu ga gai gan gang gao ge gei gen geng gong gou gu gua guai guan guang gui gun guo ha hai han hang hao he hei hen heng hong hou hu hua huai huan huang hui hun huo ji jia jian jiang jiao jie jin jing jiong jiu ju juan jue jun ka kai kan kang kao ke kei ken keng kong kou ku kua kuai kuan kuang kui kun kuo la lai lan lang lao le lei leng li lia lian liang liao lie lin ling liu lo long lou lu luan lun luo lv lve m ma mai man mang mao me mei men meng mi mian miao mie min ming miu mo mou mu n na nai nan nang nao ne nei nen neng ng ni nia nian niang niao nie nin ning niu nong nou nu nuan nun nuo nv nve o ou pa pai pan pang pao pei pen peng pi pian piao pie pin ping po pou pu qi qia qian qiang qiao qie qin qing qiong qiu qu quan que qun r ran rang rao re ren reng ri rong rou ru rua ruan rui run ruo sa sai san sang sao se sen seng sha shai shan shang shao she shei shen sheng shi shou shu shua shuai shuan shuang shui shun shuo si song sou su suan sui sun suo ta tai tan tang tao te tei teng ti tian tiao tie ting tong tou tu tuan tui tun tuo wa wai wan wang wei wen weng wo wong wu xi xia xian xiang xiao xie xin xing xiong xiu xu xuan xue xun ya yan yang yao ye yi yin ying yo yong you yu yuan yue yun za zai zan zang zao ze zei zen zeng zha zhai zhan zhang zhao zhe zhei zhen zheng zhi zhong zhou zhu zhua zhuai zhuan zhuang zhui zhun zhuo zi zong zou zu zuan zui zun zuo".split(
        " ",
    );
const MIN_WORD_LENGTH = 2; // LatinCandidates.MIN_WORD_LENGTH
const MAX_ENGLISH = 3; // LatinCandidates.MAX_ENGLISH

const args = process.argv.slice(2);
function flag(name) {
    return args.includes(name);
}
function value(name, fallback) {
    const index = args.indexOf(name);
    if (index < 0) return fallback;
    if (index + 1 >= args.length) usage(`${name} needs a value`);
    return args[index + 1];
}
function usage(message) {
    if (message) console.error(`error: ${message}`);
    console.error("usage: node tools/eval/english-export.mjs [--out <file>] [--max-words 20000] [--verbose] [--json]");
    process.exit(2);
}

const outPath = resolve(ROOT, value("--out", DEFAULT_OUT));
const maxWords = Number(value("--max-words", "20000"));
if (!Number.isInteger(maxWords) || maxWords <= 0) usage("--max-words must be a positive integer");
const verbose = flag("--verbose");
const asJson = flag("--json");

function readText(path) {
    try {
        return readFileSync(path, "utf8");
    } catch (error) {
        usage(`cannot read ${path}: ${error.message}`);
    }
}

/** `T9EnglishSuggestions.load`: first `maxWords` usable lines, in file order (no dedupe). */
function loadTable(text, limit) {
    const words = [];
    for (const raw of text.split(/\r?\n/)) {
        if (words.length >= limit) break;
        const trimmed = raw.trim();
        const bar = trimmed.indexOf("|");
        const word = (bar >= 0 ? trimmed.slice(0, bar) : trimmed).trim();
        if (word.length === 0 || !/^[A-Za-z]+$/.test(word)) continue;
        words.push(word.toLowerCase());
    }
    return { words, set: new Set(words) };
}

function isPinyin(text) {
    const reachable = new Array(text.length + 1).fill(false);
    reachable[text.length] = true;
    for (let start = text.length - 1; start >= 0; start--) {
        for (let end = start + 1; end <= text.length && end - start <= 6; end++) {
            if (reachable[end] && SYLLABLES.includes(text.slice(start, end))) {
                reachable[start] = true;
                break;
            }
        }
    }
    return reachable[0];
}

function latinTail(text) {
    let start = text.length;
    while (start > 0 && /[A-Za-z]/.test(text[start - 1])) start--;
    return start === text.length ? null : text.slice(start);
}

/** `LatinCandidates.extract` with an exact-hit dictionary (production semantics). */
function extract(preedit, table) {
    const tail = latinTail(preedit);
    if (tail === null || tail.length < MIN_WORD_LENGTH) return [];
    const lower = tail.toLowerCase();
    const exact = tail === preedit && table.set.has(lower);
    if (isPinyin(lower) && (!exact || lower.length < 4 || SYLLABLES.includes(lower))) return [];
    // The device commits only complete runs, never a dictionary suffix on its own.
    const out = exact && lower !== preedit ? [lower, preedit] : [preedit];
    return out.slice(0, MAX_ENGLISH);
}

const golden = readText(GOLDEN)
    .split(/\r?\n/)
    .filter((line) => line && !line.startsWith("#"))
    .map((line) => line.split("\t"))
    .filter((cols) => (cols[3] ?? "").trim() === "english")
    .map((cols) => ({ input: cols[0].trim(), expected: cols[1].trim() }));

if (golden.length === 0) usage("golden has no english rows");

const table = loadTable(readText(T9_EN), maxWords);
const lines = [];
const details = [];
for (const row of golden) {
    const candidates = extract(row.input, table);
    lines.push(`${row.input}\t${candidates.join(",")}`);
    const rank = candidates.indexOf(row.expected);
    details.push({ input: row.input, expected: row.expected, candidates, rank: rank + 1 });
}

try {
    writeFileSync(outPath, `${lines.join("\n")}\n`, "utf8");
} catch (error) {
    usage(`cannot write ${outPath}: ${error.message}`);
}

const top1 = details.filter((row) => row.rank === 1).length;
const top3 = details.filter((row) => row.rank >= 1 && row.rank <= 3).length;
const result = {
    rows: details.length,
    tableWords: table.words.length,
    top1: top1 / details.length,
    top3: top3 / details.length,
    out: outPath,
    misses: details.filter((row) => row.rank > 3 || row.rank === 0),
};

if (asJson) {
    console.log(JSON.stringify(result, null, 2));
} else {
    console.log(`wrote ${details.length} rows to ${outPath}`);
    console.log(`table=${table.words.length} words (max-words=${maxWords})`);
    console.log(`english top1=${result.top1.toFixed(4)} top3=${result.top3.toFixed(4)}`);
    if (verbose) {
        for (const row of details) {
            const mark = row.rank === 1 ? "ok " : row.rank >= 2 ? "t3 " : "MISS";
            console.log(`  ${mark} ${row.input} rank=${row.rank} got=[${row.candidates.join(" / ")}]`);
        }
    }
}
process.exit(0);
