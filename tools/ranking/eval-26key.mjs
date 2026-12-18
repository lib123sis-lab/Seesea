#!/usr/bin/env node
/**
 * 26-key candidate ranking evaluation harness.
 *
 * The golden set (`tools/ranking/golden-26key.tsv`) is the acceptance fixture for
 * the 26-key ranker: one row per input with the expected top-1 word and the
 * expected top-3 prefix. This script loads the golden set, scores it through an
 * injectable ranker and prints per-layer hit rates plus every miss.
 *
 * The default ranker is a deterministic word-frequency placeholder that mirrors
 * the tier contract documented in `docs/development-v058/RANKING-26KEY.md`, so
 * the harness runs on any machine without Gradle, a device or the native engine.
 * A real ranker plugs in with `--ranker <file.mjs>`; the module's default export
 * receives `(input, previousText)` and returns an array of words (or objects
 * with a `word` field).
 *
 * Golden format: `input<TAB>previousText<TAB>expectedTop1<TAB>expectedTop3`
 *   - `previousText` is `-` when there is no committed context;
 *   - `expectedTop1` is `-` when the input must produce no candidate at all;
 *   - `expectedTop3` is comma separated, position sensitive, and `-` disables
 *     the top-3 assertion for that row;
 *   - an entry prefixed with `!` is a negative assertion (`!吽` = 吽 must not
 *     appear in the top 3 at any position).
 *
 * Usage:
 *   node tools/ranking/eval-26key.mjs
 *   node tools/ranking/eval-26key.mjs --min-top1 0.9 --min-top3 0.95
 *   node tools/ranking/eval-26key.mjs --ranker ./tools/ranking/real-26key.mjs
 *   node tools/ranking/eval-26key.mjs --verbose --json
 *
 * Exit codes: 0 = thresholds met, 1 = a threshold was missed, 2 = usage error.
 */
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const DEFAULT_GOLDEN = "tools/ranking/golden-26key.tsv";

// ---------------------------------------------------------------------------
// Tier contract (mirrors docs/development-v058/RANKING-26KEY.md)
// ---------------------------------------------------------------------------

export const LAYERS = [
    "SENTENCE",
    "REMAINDER",
    "PREFIX",
    "ABBREV",
    "CORRECTION",
    "LATIN",
    "EMOJI",
];

/** Tier weight: one tier gap (1000) is larger than any frequency term. */
export const LAYER_WEIGHT = Object.fromEntries(
    LAYERS.map((name, index) => [name, (LAYERS.length - index) * 1000]),
);

/** `score += 100 * log10(1 + freq)` — at most 600 for the shipped frequencies. */
export const FREQ_SCALE = 100;
/** A candidate whose full pinyin equals the input wins inside the PREFIX tier. */
export const EXACT_BONUS = 200;
/** Every pinyin letter beyond the typed prefix costs a little. */
export const EXTRA_CHAR_PENALTY = 1;
/** The EMOJI tier is placed at slot 2, not at the tail (product decision). */
export const EMOJI_SLOT = 2;

export const RARE_CHARS = new Set(["吽", "爻", "龘", "靐", "龗", "䶮", "𠮷"]);
export const RARE_MIN_FREQ = 30;

// ---------------------------------------------------------------------------
// Placeholder data: a tiny fixture lexicon shared with the golden set
// ---------------------------------------------------------------------------

/** `[pinyin (space separated), word, frequency]`. */
const LEXICON_RAW = [
    ["zhong guo", "中国", 1000],
    ["zhong", "中", 800],
    ["zhong guo dian xin", "中国电信", 500],
    ["hang zhou", "杭州", 900],
    ["bei jing", "北京", 950],
    ["bei jing", "背景", 400],
    ["shang hai", "上海", 950],
    ["shang hai", "伤害", 300],
    ["shen zhen", "深圳", 900],
    ["guang zhou", "广州", 900],
    ["cheng du", "成都", 850],
    ["wu han", "武汉", 850],
    ["xi an", "西安", 700],
    ["xian", "先", 600],
    ["nan jing", "南京", 850],
    ["tian jin", "天津", 800],
    ["chong qing", "重庆", 850],
    ["hang tian", "航天", 700],
    ["dian hua", "电话", 800],
    ["peng you", "朋友", 850],
    ["peng you quan", "朋友圈", 600],
    ["xue xi", "学习", 800],
    ["gong zuo", "工作", 850],
    ["sheng ri", "生日", 750],
    ["wei xin", "微信", 950],
    ["wei xin", "威信", 20],
    ["wei xin", "违心", 10],
    ["zhong yu", "终于", 900],
    ["zhong yu", "忠于", 40],
    ["zhong yu", "中雨", 30],
    ["tian qi", "天气", 500],
    ["tian qi", "天启", 600],
    ["tian qi", "田七", 300],
    ["hou xuan", "候选", 700],
    ["hou xuan", "后续", 600],
    ["hou xuan", "后选", 5],
    ["xuan ze", "选择", 800],
    ["qian ze", "谴责", 300],
    ["yong yuan de shen", "永远的神", 500],
    ["xiao si wo le", "笑死我了", 500],
    ["xiong di men", "兄弟们", 500],
    ["dui bu qi", "对不起", 800],
    ["ni shuo de dui", "你说得对", 500],
    ["hei se xing qi wu", "黑色星期五", 500],
    ["xiao si", "笑死", 900],
    ["xiao shi", "消失", 700],
    ["xiao shi", "小事", 500],
    ["xiao kang", "小康", 400],
    ["he he", "呵呵", 600],
    ["ren min", "人民", 800],
    ["tong zhi", "通知", 800],
    ["tong zhi", "同志", 400],
    ["hong", "红", 900],
    ["hong", "虹", 400],
    ["hong", "宏", 300],
    ["hong", "洪", 200],
    ["hong", "鸿", 150],
    ["hong", "轰", 120],
    ["hong", "烘", 90],
    ["hong", "吽", 1],
    ["yao", "要", 900],
    ["yao", "摇", 300],
    ["yao", "腰", 200],
    ["yao", "爻", 1],
    ["da", "大", 950],
    ["da", "打", 800],
    ["da", "达", 400],
    ["da", "龘", 1],
    ["bing", "并", 800],
    ["bing", "病", 700],
    ["bing", "冰", 400],
    ["bing", "靐", 1],
    ["a", "啊", 700],
    ["qu", "去", 900],
    ["hui", "会", 800],
];

const LEXICON = LEXICON_RAW.map(([pinyin, word, freq]) => {
    const syllables = pinyin.split(" ").filter(Boolean);
    return {
        word,
        freq,
        key: syllables.join(""),
        initials: syllables.map((syllable) => syllable[0]).join(""),
    };
});

/** Latin strings that the app's English dictionary resolves directly. */
const LATIN_WORDS = new Map([
    ["hello", 900],
    ["world", 800],
    ["ok", 900],
    ["email", 700],
    ["python", 600],
    ["github", 600],
]);

const EMOJI = new Map([
    ["xs", "🤣"],
    ["xk", "😂"],
    ["hehe", "😄"],
    ["hh", "😄"],
]);

/** Misspelling -> canonical pinyin (the CORRECTION tier). */
const CORRECTIONS = new Map([
    ["hangzou", "hangzhou"],
    ["weixni", "weixin"],
    ["zhongguoo", "zhongguo"],
    ["beijign", "beijing"],
    ["shanghia", "shanghai"],
    ["zhongyuo", "zhongyu"],
]);

/** `previous` is the committed-text suffix that triggers the sentence pick. */
const SENTENCES = [
    { previous: "今天", input: "tianqi", word: "天气不错", freq: 1000 },
    { previous: "明天", input: "tianqi", word: "天气预报", freq: 1000 },
];

// ---------------------------------------------------------------------------
// Ranker (placeholder)
// ---------------------------------------------------------------------------

export function normalizeKey(input) {
    return String(input ?? "")
        .normalize("NFKC")
        .toLowerCase()
        .replace(/[^a-z]/g, "");
}

function baseScore(layer, freq) {
    return LAYER_WEIGHT[layer] + FREQ_SCALE * Math.log10(1 + Math.max(0, freq));
}

export function scoreOf(layer, freq, { exact = false, extraChars = 0 } = {}) {
    return (
        baseScore(layer, freq) +
        (exact ? EXACT_BONUS : 0) -
        EXTRA_CHAR_PENALTY * Math.max(0, extraChars)
    );
}

/** Longest tail of `previousKey` (>= 2 letters) that `key` starts with. */
function overlapLength(previousKey, key) {
    const max = Math.min(previousKey.length, key.length);
    for (let length = max; length >= 2; length--) {
        if (previousKey.endsWith(key.slice(0, length))) return length;
    }
    return 0;
}

function isRare(word) {
    for (const char of word) {
        if (RARE_CHARS.has(char)) return true;
    }
    // A single character below the frequency floor is treated as rare as well.
    return word.length === 1 && LEXICON.find((entry) => entry.word === word)?.freq < RARE_MIN_FREQ;
}

/**
 * Placeholder 26-key ranker, deterministic and dependency free.
 *
 * @param {string} input typed digits or letters (spaces/case ignored)
 * @param {string} [previousText] committed text before the caret
 * @param {{allowRare?: boolean}} [options]
 * @returns {{word: string, layer: string, score: number}[]}
 */
export function rank26Key(input, previousText = "", options = {}) {
    const key = normalizeKey(input);
    if (!key) return [];

    const previous = String(previousText ?? "").trim();
    const best = new Map();

    const add = (word, layer, score) => {
        if (!word) return;
        const current = best.get(word);
        if (!current || score > current.score) best.set(word, { word, layer, score });
    };

    // 1. SENTENCE — a sentence continuation wins the first slot outright.
    for (const rule of SENTENCES) {
        if (rule.input !== key || !previous.endsWith(rule.previous)) continue;
        add(rule.word, "SENTENCE", baseScore("SENTENCE", rule.freq));
    }

    // 2. REMAINDER — only when the whole input has no word of its own: strip the
    //    overlap with the previous word and score the leftover as a full pinyin.
    const prefixMatches = LEXICON.filter((entry) => entry.key.startsWith(key));
    if (prefixMatches.length === 0 && previous) {
        for (const entry of LEXICON) {
            if (!previous.endsWith(entry.word)) continue;
            const overlap = overlapLength(entry.key, key);
            if (!overlap) continue;
            const remainder = key.slice(overlap);
            if (!remainder || remainder.length < 2) continue;
            for (const candidate of LEXICON) {
                if (candidate.key !== remainder) continue;
                add(
                    candidate.word,
                    "REMAINDER",
                    scoreOf("REMAINDER", candidate.freq, {
                        exact: true,
                        extraChars: candidate.key.length - remainder.length,
                    }),
                );
            }
        }
    }

    // 3. PREFIX — full pinyin equal to the input or starting with it.
    for (const entry of prefixMatches) {
        add(
            entry.word,
            "PREFIX",
            scoreOf("PREFIX", entry.freq, {
                exact: entry.key === key,
                extraChars: entry.key.length - key.length,
            }),
        );
    }

    // 4. ABBREV — the input equals the word's syllable initials.
    if (key.length >= 2) {
        for (const entry of LEXICON) {
            if (entry.initials !== key) continue;
            add(entry.word, "ABBREV", baseScore("ABBREV", entry.freq));
        }
    }

    // 5. CORRECTION — a known misspelling, only when nothing else matched.
    if (prefixMatches.length === 0) {
        const canonical = CORRECTIONS.get(key);
        if (canonical) {
            for (const entry of LEXICON) {
                if (entry.key !== canonical) continue;
                add(entry.word, "CORRECTION", baseScore("CORRECTION", entry.freq));
            }
        }
    }

    // 6. LATIN — dictionary words pass through unchanged.
    const latinFreq = LATIN_WORDS.get(key);
    if (latinFreq !== undefined) add(key, "LATIN", baseScore("LATIN", latinFreq));

    // 7. EMOJI — exact abbreviation key mapping.
    const emoji = EMOJI.get(key);
    if (emoji) add(emoji, "EMOJI", baseScore("EMOJI", 0));

    let results = [...best.values()];
    if (!options.allowRare) results = results.filter((hit) => !isRare(hit.word));

    results.sort(
        (left, right) =>
            right.score - left.score ||
            left.word.length - right.word.length ||
            left.word.localeCompare(right.word),
    );

    // EMOJI is a slot-2 overlay: keep the strongest word first, then the emoji.
    const emojiIndex = results.findIndex((hit) => hit.layer === "EMOJI");
    if (emojiIndex >= EMOJI_SLOT - 1 && results.length >= EMOJI_SLOT) {
        const [hit] = results.splice(emojiIndex, 1);
        results.splice(EMOJI_SLOT - 1, 0, hit);
    }

    return results;
}

// ---------------------------------------------------------------------------
// Golden set
// ---------------------------------------------------------------------------

/**
 * @param {string} text golden file content
 * @returns {{input: string, previousText: string, expectedTop1: string|null,
 *            expectedTop3: ({word: string, negative: boolean}|null),
 *            line: number}[]}
 */
export function parseGolden(text) {
    const rows = [];
    const lines = String(text ?? "").replace(/^\uFEFF/, "").split(/\r?\n/);
    lines.forEach((raw, index) => {
        const line = raw.trimEnd();
        if (!line || line.startsWith("#")) return;
        const cells = line.split("\t");
        if (cells.length !== 4) {
            throw new Error(
                `golden-26key.tsv:${index + 1}: expected 4 tab separated columns, got ${cells.length}`,
            );
        }
        const [input, previous, top1, top3] = cells;
        rows.push({
            input,
            previousText: previous === "-" ? "" : previous,
            expectedTop1: top1 === "-" ? null : top1,
            expectedTop3:
                top3 === "-"
                    ? null
                    : top3
                          .split(",")
                          .map((part) => part.trim())
                          .filter(Boolean)
                          .map((part) =>
                              part.startsWith("!")
                                  ? { word: part.slice(1), negative: true }
                                  : { word: part, negative: false },
                          ),
            line: index + 1,
        });
    });
    return rows;
}

// ---------------------------------------------------------------------------
// Evaluation
// ---------------------------------------------------------------------------

export function checkTop1(expected, actualWords) {
    const actual = actualWords[0] ?? null;
    return { pass: expected === actual, actual };
}

export function checkTop3(expected, actualWords) {
    if (!expected) return { pass: true, failures: [] };
    const failures = [];
    const top = actualWords.slice(0, 3);
    expected.forEach((entry, index) => {
        if (entry.negative) {
            if (top.includes(entry.word)) {
                failures.push(`"${entry.word}" must not appear in the top 3`);
            }
            return;
        }
        if (top[index] !== entry.word) {
            failures.push(`slot ${index + 1}: expected "${entry.word}", got "${top[index] ?? ""}"`);
        }
    });
    return { pass: failures.length === 0, failures };
}

/**
 * @param {{rows: ReturnType<typeof parseGolden>, rank: Function,
 *          minTop1?: number, minTop3?: number}} options
 */
export function evaluate({ rows, rank, minTop1 = 0.8, minTop3 = 0.9 }) {
    const results = [];
    for (const row of rows) {
        let actual = [];
        let error = null;
        try {
            const output = rank(row.input, row.previousText) ?? [];
            actual = output.map((hit) => (typeof hit === "string" ? hit : hit?.word)).filter(Boolean);
        } catch (failure) {
            error = failure instanceof Error ? failure.message : String(failure);
        }
        const top1 = checkTop1(row.expectedTop1, actual);
        const top3 = checkTop3(row.expectedTop3, actual);
        results.push({
            row,
            actual,
            error,
            top1,
            top3,
            pass: !error && top1.pass && top3.pass,
        });
    }

    const top1Rows = results;
    const top3Rows = results.filter((result) => result.row.expectedTop3 !== null);
    const top1Hits = top1Rows.filter((result) => result.top1.pass).length;
    const top3Hits = top3Rows.filter((result) => result.top3.pass).length;
    const top1Rate = top1Rows.length ? top1Hits / top1Rows.length : 1;
    const top3Rate = top3Rows.length ? top3Hits / top3Rows.length : 1;
    const passes = top1Rate >= minTop1 && top3Rate >= minTop3;

    return {
        results,
        total: results.length,
        top1: { hits: top1Hits, total: top1Rows.length, rate: top1Rate },
        top3: { hits: top3Hits, total: top3Rows.length, rate: top3Rate },
        thresholds: { minTop1, minTop3 },
        passes,
    };
}

// ---------------------------------------------------------------------------
// CLI
// ---------------------------------------------------------------------------

function parseArgs(argv) {
    const options = {
        golden: DEFAULT_GOLDEN,
        minTop1: 0.8,
        minTop3: 0.9,
        ranker: null,
        allowRare: false,
        verbose: false,
        json: false,
    };
    for (let index = 0; index < argv.length; index++) {
        const arg = argv[index];
        const next = () => {
            const value = argv[++index];
            if (value === undefined) throw new Error(`missing value for ${arg}`);
            return value;
        };
        switch (arg) {
            case "--golden":
                options.golden = next();
                break;
            case "--min-top1":
                options.minTop1 = Number(next());
                break;
            case "--min-top3":
                options.minTop3 = Number(next());
                break;
            case "--ranker":
                options.ranker = next();
                break;
            case "--allow-rare":
                options.allowRare = true;
                break;
            case "--verbose":
                options.verbose = true;
                break;
            case "--json":
                options.json = true;
                break;
            case "--help":
            case "-h":
                options.help = true;
                break;
            default:
                throw new Error(`unknown argument ${arg}`);
        }
    }
    return options;
}

async function loadRanker(spec) {
    if (!spec) {
        return { name: "placeholder(freq)", rank: rank26Key };
    }
    const path = resolve(process.cwd(), spec);
    const module = await import(pathToFileURL(path).href);
    const rank = module.default ?? module.rank ?? module.rank26Key;
    if (typeof rank !== "function") {
        throw new Error(`${spec}: default export must be a rank(input, previousText) function`);
    }
    return { name: spec, rank: (input, previousText) => rank(input, previousText) };
}

function percent(rate) {
    return `${(rate * 100).toFixed(1)}%`;
}

function printReport({ report, rankerName, goldenPath, options }) {
    const { top1, top3, total } = report;
    console.log("");
    console.log("26-key ranking eval");
    console.log(`  golden : ${goldenPath} (${total} rows)`);
    console.log(`  ranker : ${rankerName}`);
    console.log(
        `  top1   : ${top1.hits}/${top1.total} ${percent(top1.rate)} ` +
            `(min ${percent(options.minTop1)})`,
    );
    console.log(
        `  top3   : ${top3.hits}/${top3.total} ${percent(top3.rate)} ` +
            `(min ${percent(options.minTop3)})`,
    );

    const failures = report.results.filter((result) => !result.pass);
    if (failures.length === 0) {
        console.log("  result : PASS");
        console.log("");
        return;
    }

    console.log(`  result : FAIL (${failures.length} rows)`);
    for (const failure of failures) {
        const { row } = failure;
        const previous = row.previousText ? JSON.stringify(row.previousText) : "-";
        console.log("");
        console.log(`  line ${row.line}: input=${JSON.stringify(row.input)} previous=${previous}`);
        if (failure.error) console.log(`    ranker error: ${failure.error}`);
        console.log(`    expected top1: ${row.expectedTop1 ?? "(no candidate)"}`);
        if (row.expectedTop3) {
            const rendered = row.expectedTop3
                .map((entry) => (entry.negative ? `!${entry.word}` : entry.word))
                .join(", ");
            console.log(`    expected top3: ${rendered}`);
        }
        const actual = failure.actual.slice(0, options.verbose ? 8 : 5);
        console.log(`    actual       : [${actual.join(", ")}] (${failure.actual.length} hits)`);
        for (const detail of failure.top3.failures ?? []) console.log(`    - ${detail}`);
    }
    console.log("");
}

async function main(argv) {
    let options;
    try {
        options = parseArgs(argv);
    } catch (failure) {
        console.error(`eval-26key: ${failure.message}`);
        return 2;
    }
    if (options.help) {
        console.log(
            [
                "Usage: node tools/ranking/eval-26key.mjs [options]",
                "",
                "  --golden <path>     golden TSV (default tools/ranking/golden-26key.tsv)",
                "  --min-top1 <rate>   fail below this top-1 hit rate (default 0.8)",
                "  --min-top3 <rate>   fail below this top-3 hit rate (default 0.9)",
                "  --ranker <file.mjs> inject a real ranker (default: frequency placeholder)",
                "  --allow-rare        keep gated rare characters in the candidate list",
                "  --verbose           print more of the actual candidate list",
                "  --json              machine readable report",
            ].join("\n"),
        );
        return 0;
    }

    const goldenPath = resolve(process.cwd(), options.golden);
    let text;
    try {
        text = readFileSync(goldenPath, "utf8");
    } catch (failure) {
        console.error(`eval-26key: cannot read ${goldenPath}: ${failure.message}`);
        return 2;
    }

    let rows;
    try {
        rows = parseGolden(text);
    } catch (failure) {
        console.error(`eval-26key: ${failure.message}`);
        return 2;
    }
    if (rows.length === 0) {
        console.error(`eval-26key: ${goldenPath} has no rows`);
        return 2;
    }

    let ranker;
    try {
        ranker = await loadRanker(options.ranker);
    } catch (failure) {
        console.error(`eval-26key: cannot load ranker: ${failure.message}`);
        return 2;
    }

    const rank = (input, previousText) => {
        const hits = ranker.rank(input, previousText, { allowRare: options.allowRare });
        return hits ?? [];
    };
    const report = evaluate({
        rows,
        rank,
        minTop1: options.minTop1,
        minTop3: options.minTop3,
    });

    if (options.json) {
        console.log(
            JSON.stringify(
                {
                    golden: options.golden,
                    ranker: ranker.name,
                    total: report.total,
                    top1: report.top1,
                    top3: report.top3,
                    thresholds: report.thresholds,
                    passes: report.passes,
                    failures: report.results
                        .filter((result) => !result.pass)
                        .map((result) => ({
                            line: result.row.line,
                            input: result.row.input,
                            previousText: result.row.previousText,
                            expectedTop1: result.row.expectedTop1,
                            expectedTop3: result.row.expectedTop3,
                            actual: result.actual,
                            error: result.error,
                            top3Failures: result.top3.failures,
                        })),
                },
                null,
                2,
            ),
        );
    } else {
        printReport({
            report,
            rankerName: ranker.name,
            goldenPath: options.golden,
            options,
        });
    }

    if (!report.passes) {
        console.error(
            `eval-26key: FAILED thresholds — top1 ${percent(report.top1.rate)} ` +
                `(min ${percent(options.minTop1)}), top3 ${percent(report.top3.rate)} ` +
                `(min ${percent(options.minTop3)})`,
        );
        return 1;
    }
    return 0;
}

const invokedDirectly =
    process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (invokedDirectly) {
    process.exitCode = await main(process.argv.slice(2));
}
