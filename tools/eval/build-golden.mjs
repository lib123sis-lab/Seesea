#!/usr/bin/env node
/**
 * Build the golden candidate set used by `topk.mjs` and `CandidateGoldenTest`.
 *
 * Output: `app/src/main/assets/eval/golden-candidates.tsv`
 *   `pinyin<TAB>expectedTop1<TAB>expectedTop3 (comma separated)<TAB>category`
 *
 * The 4th column is optional for readers: a 3-column file is still accepted and
 * counts as `uncategorized`.
 *
 * Categories
 *   word      2–4 character common words (t9-full buckets, head of the bucket)
 *   phrase    common-phrases.tsv + the 26-key acceptance fixture
 *   long      words of 6–13 characters (10+ syllables when spoken); advisory
 *   ninekey   digit-run pinyin for the nine-key path; advisory
 *   english   latin words the 26-key path offers; advisory
 *
 * Sources (all shipped, no network):
 *   1. `tools/ranking/golden-26key.tsv`
 *   2. `app/src/main/assets/ranking/common-phrases.tsv`
 *   3. `app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt`
 *
 * t9-full has no frequency column, so the sample uses a deterministic proxy:
 * larger digit buckets and words early in a bucket are considered more common.
 *
 * Usage:
 *   node tools/eval/build-golden.mjs [--dry-run] [--word-samples 900]
 *                                    [--long-samples 400] [--english-samples 80]
 *
 * Deterministic: same inputs -> byte-identical output.
 */
import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const GOLDEN_26 = "tools/ranking/golden-26key.tsv";
const PHRASES = "app/src/main/assets/ranking/common-phrases.tsv";
const T9_FULL = "app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt";
const OUT = "app/src/main/assets/eval/golden-candidates.tsv";

const args = process.argv.slice(2);
const dryRun = args.includes("--dry-run");
const numberArg = (name, fallback) => {
    const index = args.indexOf(name);
    if (index < 0) return fallback;
    const value = Number(args[index + 1]);
    return Number.isFinite(value) && value >= 0 ? value : fallback;
};
const WORD_SAMPLES = numberArg("--word-samples", 1200);
const LONG_SAMPLES = numberArg("--long-samples", 400);
const ENGLISH_SAMPLES = numberArg("--english-samples", 80);

/** Mirror of SyllableAligner.normalizeReading: lower case, toneless, no separators. */
export function normalizeReading(pinyin) {
    return String(pinyin)
        .toLowerCase()
        .normalize("NFD")
        .normalize("NFD")
        .replace(/[\u0300-\u036f]/g, "")
        .replace(/ü/g, "v")
        .replace(/u:/g, "v")
        .replace(/['\s|·\t]/g, "");
}

const CJK = /^[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]+$/u;

function readText(rel) {
    return readFileSync(resolve(ROOT, rel), "utf8");
}

function splitTop(entry) {
    return String(entry ?? "")
        .split(",")
        .map((part) => part.trim())
        .filter((part) => part.length > 0 && part !== "-" && !part.startsWith("!"));
}

const rows = new Map(); // pinyin -> { top1, top3, category }
function offer(key, top1, top3, category) {
    if (!key || !top1 || rows.has(key)) return false;
    const seen = new Set();
    const list = [top1, ...top3].filter((word) => {
        if (!word || seen.has(word)) return false;
        seen.add(word);
        return true;
    });
    rows.set(key, { top1, top3: list.slice(0, 3), category });
    return true;
}

// ---------------------------------------------------------------------------
// Source 1: golden-26key.tsv (input, previous, top1, top3)
// ---------------------------------------------------------------------------
for (const line of readText(GOLDEN_26).split(/\r?\n/)) {
    if (!line || line.startsWith("#")) continue;
    const cols = line.split("\t");
    if (cols.length < 4) continue;
    const input = cols[0].trim();
    const top1 = cols[2].trim();
    if (!input || !top1 || top1 === "-") continue;
    const key = normalizeReading(input);
    offer(key, top1, splitTop(cols[3]), "phrase");
}

// ---------------------------------------------------------------------------
// Source 2: common-phrases.tsv (pinyin -> word), file order is the priority
// ---------------------------------------------------------------------------
const phraseBuckets = new Map();
for (const line of readText(PHRASES).split(/\r?\n/)) {
    if (!line || line.startsWith("#")) continue;
    const [pinyin, word] = line.split("\t");
    if (!pinyin || !word) continue;
    const key = normalizeReading(pinyin);
    if (!key) continue;
    if (!phraseBuckets.has(key)) phraseBuckets.set(key, []);
    phraseBuckets.get(key).push(word.trim());
}
for (const [key, words] of phraseBuckets) {
    const unique = words.filter((word, index) => words.indexOf(word) === index);
    offer(key, unique[0], unique.slice(1), "phrase");
}

// ---------------------------------------------------------------------------
// Source 3: t9-full.txt (digits=word|pinyin|word|pinyin|...)
// ---------------------------------------------------------------------------
const buckets = []; // { pairs: [{ word, pinyin }] }
const readers = new Map(); // word -> pinyin (first spelling wins)
const byPinyin = new Map(); // pinyin -> [word]
for (const line of readText(T9_FULL).split(/\r?\n/)) {
    if (!line || line.startsWith("#")) continue;
    const bar = line.indexOf("=");
    if (bar <= 0) continue;
    const parts = line.slice(bar + 1).split("|");
    const pairs = [];
    for (let i = 0; i + 1 < parts.length; i += 2) {
        const word = parts[i].trim();
        const pinyin = normalizeReading(parts[i + 1]);
        if (!word || !pinyin) continue;
        pairs.push({ word, pinyin });
        if (!readers.has(word)) readers.set(word, pinyin);
        if (!byPinyin.has(pinyin)) byPinyin.set(pinyin, []);
        const words = byPinyin.get(pinyin);
        if (!words.includes(word)) words.push(word);
    }
    if (pairs.length >= 2) buckets.push({ pairs });
}

/** rank = bucket size first, position inside the bucket second. */
const rankedBuckets = buckets
    .map((bucket) => ({ bucket, rank: bucket.pairs.length * 8 }))
    .sort((a, b) => (b.rank - a.rank) || a.bucket.pairs[0].pinyin.localeCompare(b.bucket.pairs[0].pinyin));

const wordsAdded = { twoToFour: 0, long: 0 };

// 2–4 syllable words: sample per width so the set is not 99% two character words.
const wordCandidates = [];
for (const { bucket } of rankedBuckets) {
    const head = bucket.pairs[0];
    if (!CJK.test(head.word)) continue;
    const width = head.word.length;
    if (width < 2 || width > 4) continue;
    if (head.pinyin.length < width * 2 || head.pinyin.length > width * 4) continue;
    const top3 = [];
    for (const pair of bucket.pairs) {
        if (top3.length >= 3) break;
        if (!top3.includes(pair.word)) top3.push(pair.word);
    }
    wordCandidates.push({ pinyin: head.pinyin, word: head.word, top3, width });
}
const WORD_QUOTAS = { 2: 600, 3: 320, 4: 280 };
for (const width of [2, 3, 4]) {
    const quota = WORD_QUOTAS[width] ?? 0;
    let taken = 0;
    for (const candidate of wordCandidates) {
        if (candidate.width !== width) continue;
        if (taken >= quota) break;
        if (offer(candidate.pinyin, candidate.word, candidate.top3, "word")) taken += 1;
    }
}
wordsAdded.twoToFour = [...rows.values()].filter((row) => row.category === "word").length;
for (const candidate of wordCandidates) {
    if (wordsAdded.twoToFour >= WORD_SAMPLES) break;
    if (offer(candidate.pinyin, candidate.word, candidate.top3, "word")) wordsAdded.twoToFour += 1;
}

// Long sentences (10+ syllables). Most 6–13 character words are unique inside
// their digit bucket, so they have to be taken from every pair rather than from
// bucket heads. They are advisory for the regression gate.
const longEntries = [];
for (const [pinyin, words] of byPinyin) {
    const word = words.find((candidate) => candidate.length >= 6 && candidate.length <= 13) ?? null;
    if (!word || !CJK.test(word) || pinyin.length < 6) continue;
    longEntries.push({ pinyin, word, width: word.length, words });
}
longEntries.sort((a, b) => (b.width - a.width) || a.pinyin.localeCompare(b.pinyin) || a.word.localeCompare(b.word));
const LONG_QUOTAS = [[6, 7, 150], [8, 9, 150], [10, 13, 100]];
for (const [low, high, quota] of LONG_QUOTAS) {
    let taken = 0;
    for (const entry of longEntries) {
        if (entry.width < low || entry.width > high) continue;
        if (taken >= quota) break;
        const top3 = entry.words.filter((candidate) => candidate !== entry.word).slice(0, 2);
        if (offer(entry.pinyin, entry.word, top3, "long")) {
            taken += 1;
            wordsAdded.long += 1;
        }
    }
}
for (const entry of longEntries) {
    if (wordsAdded.long >= LONG_SAMPLES) break;
    const top3 = entry.words.filter((candidate) => candidate !== entry.word).slice(0, 2);
    if (offer(entry.pinyin, entry.word, top3, "long")) wordsAdded.long += 1;
}

// Real sentences of 10–12 syllables, built from two character words whose
// readings already exist in t9-full (so the pinyin is not invented).
const SENTENCE_SEEDS = [
    ["我们", "明天", "一起", "参观", "公园"],
    ["今天", "天气", "真的", "不错", "出去"],
    ["你们", "现在", "可以", "开始", "工作"],
    ["这个", "问题", "需要", "马上", "处理"],
    ["请你", "帮忙", "检查", "这个", "文件"],
    ["明天", "上午", "九点", "公司", "开会"],
    ["我们", "下午", "三点", "会议", "见面"],
    ["周末", "我们", "一起", "吃饭", "好吗"],
    ["现在", "时间", "已经", "很晚", "回家", "睡觉"],
    ["谢谢", "你们", "今天", "帮忙", "处理", "问题"],
    ["我们", "已经", "完成", "这个", "项目", "了吗"],
    ["他们", "明天", "下午", "出发", "前往", "机场"],
];
for (const words of SENTENCE_SEEDS) {
    const readings = words.map((word) => readers.get(word));
    if (readings.some((reading) => !reading)) continue;
    const pinyin = normalizeReading(readings.join(""));
    offer(pinyin, words.join(""), [], "long");
}

// ---------------------------------------------------------------------------
// ninekey: the documented nine-key runs (pinyin as typed with the digit keypad)
// ---------------------------------------------------------------------------
const nineKey = [
    ["bushihenlijie", "不是很理解"],
    ["houxuanshuchu", "候选输出"],
    ["jintiantianqi", "今天天气"],
    ["womenmingtianqu", "我们明天去"],
    ["woxiangchifan", "我想吃饭"],
    ["nihao", "你好"],
    ["xiexie", "谢谢"],
    ["zaijian", "再见"],
    ["mingtianjian", "明天见"],
    ["jintianhenhao", "今天很好"],
    ["zhegeshism", "这个是吗"],
    ["keyime", "可以么"],
    ["meishenme", "没什么"],
    ["xianzaijiudian", "现在几点"],
    ["nizaiganma", "你在干嘛"],
    ["wobuzhidao", "我不知道"],
    ["tashuode", "他说的"],
    ["womenzoule", "我们走了"],
    ["xian", "县"],
    ["hangzhou", "杭州"],
    ["houxuan", "候选"],
    ["ganba", "干吧"],
    ["zheli", "这里"],
    ["nali", "那里"],
    ["shenme", "什么"],
    ["weishenme", "为什么"],
    ["zenmeban", "怎么办"],
    ["duibuqi", "对不起"],
    ["meiguanxi", "没关系"],
    ["wanan", "晚安"],
];
for (const [pinyin, word] of nineKey) {
    const key = normalizeReading(pinyin);
    const third = (phraseBuckets.get(key) ?? []).filter((candidate) => candidate !== word).slice(0, 2);
    offer(key, word, third, "ninekey");
}

// ---------------------------------------------------------------------------
// english: latin words the 26-key path should offer as-is
// ---------------------------------------------------------------------------
const english = [
    "hello", "world", "keyboard", "android", "google", "email", "message", "thanks",
    "please", "sorry", "morning", "night", "today", "tomorrow", "yesterday", "weekend",
    "meeting", "project", "report", "server", "client", "signal", "network", "battery",
    "camera", "photo", "music", "movie", "coffee", "dinner", "lunch", "breakfast",
    "travel", "flight", "hotel", "ticket", "weather", "cloud", "rain", "snow",
    "happy", "tired", "busy", "ready", "maybe", "never", "always", "seldom",
    "because", "however", "although", "between", "already", "almost", "enough",
    "important", "possible", "different", "together", "question", "answer", "language",
    "capture", "release", "version", "debug", "build", "device", "window", "candidate",
    "input", "method", "preedit", "commit", "editor", "settings", "backup", "restore",
    "download", "upload", "install", "update", "search", "setting", "profile", "account",
    "password", "username", "contact", "calendar", "reminder", "schedule", "deadline", "finance",
    "payment", "invoice", "receipt", "shipping", "address", "delivery", "support", "service",
    "quality", "problem", "solution", "product", "design", "manager", "engineer", "office",
    "meeting", "minute", "agenda", "summary", "detail", "option", "default", "custom",
    "simple", "complex", "faster", "slower", "better", "worse", "small", "large",
    "green", "yellow", "purple", "orange", "silver", "golden", "bright", "dark",
    "summer", "winter", "spring", "autumn", "monday", "friday", "sunday", "holiday",
    "travel", "museum", "library", "station", "airport", "hospital", "school", "market",
    "kitchen", "bedroom", "balcony", "garden", "window", "street", "corner", "center",
];
for (const word of english.slice(0, ENGLISH_SAMPLES)) {
    const key = normalizeReading(word);
    if (!/^[a-z]{2,12}$/.test(key)) continue;
    offer(key, word, [], "english");
}

// The roadmap words must always be present. The last four are the C-round additions (the grid
// regression set): they overwrite a previously sampled row with the same pinyin so the expected
// top1 is the one the gate must see.
const required = [
    ["xingba", "行吧"],
    ["houxuan", "候选"],
    ["hangzhou", "杭州"],
    ["ganba", "干吧"],
    ["wuyu", "无语"],
    ["hema", "河马"],
    ["nb", "牛逼"],
    ["ma", "马", ["马", "吗"]],
];
for (const [pinyin, word, acceptable] of required) {
    const key = normalizeReading(pinyin);
    const third = (phraseBuckets.get(key) ?? []).filter((candidate) => candidate !== word).slice(0, 2);
    const top3 = (acceptable ?? [word, ...third]).slice(0, 3);
    rows.set(key, { top1: word, top3, category: "phrase" });
}

const lines = [...rows.keys()]
    .sort((a, b) => (a < b ? -1 : a > b ? 1 : 0))
    .map((key) => {
        const row = rows.get(key);
        return `${key}\t${row.top1}\t${row.top3.join(",")}\t${row.category}`;
    });

const distribution = {};
for (const row of rows.values()) distribution[row.category] = (distribution[row.category] ?? 0) + 1;

const output = `${lines.join("\n")}\n`;
if (dryRun) {
    console.log(output);
} else {
    mkdirSync(resolve(ROOT, dirname(OUT)), { recursive: true });
    writeFileSync(resolve(ROOT, OUT), output, "utf8");
}
console.log(`rows=${lines.length} ${JSON.stringify(distribution)}${dryRun ? " (dry-run)" : ""}`);
