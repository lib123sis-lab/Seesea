#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
/**
 * Build the word-bigram quantised table consumed by
 * `org.fcitx.fcitx5.android.data.lm.WordBigram`.
 *
 * Corpus reality on this machine (checked 2026-11-28):
 *   - `work/t9-binary-20261125/t9-all.txt`   is `digits=word|word|...`, i.e. a key -> words index,
 *     it carries no word *sequence*, so it cannot produce bigrams;
 *   - `app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt` is the same shape (pinyin -> words);
 *   - `work/corpus/zhwiki.jsonl` (254k lines, 520 MB, one JSON object per line with a Chinese
 *     `completion`) is the only local corpus with running text.
 *
 * So this script tokenises `zhwiki.jsonl` with a maximum-match segmenter built from `t9-full.txt`
 * and counts unigram/bigram statistics from the resulting word stream. Every number in the output
 * therefore comes from local data only; nothing is downloaded.
 *
 * Output layout (little endian, all sections back to back, see `WORD_BIGRAM_FORMAT.md`):
 *
 *   header 64B | strOffsets (V+1)*u32 | strBlob (V strings, UTF-8, byte-sorted)
 *   | unigram V*i16 (log10 p * 1000) | edgeOffsets (V+1)*u32 | edges E*(u32 nextId, i16 qScore)
 *
 * Usage:
 *   node tools/lm/build_bigram.mjs                  # default corpus/budget
 *   node tools/lm/build_bigram.mjs --max-mb 64      # more corpus
 *   node tools/lm/build_bigram.mjs --corpus <file>  # any JSONL with .completion or plain text
 */
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import readline from 'node:readline';

const ROOT = path.resolve(import.meta.dirname, '..', '..');

const DEFAULTS = {
    dict: path.join(ROOT, 'app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt'),
    // t9-full.txt carries no single characters; they live in the nine-key character table.
    chars: path.join(ROOT, 'app/src/main/assets/ninekey/t9-chars.tsv'),
    // Repo lives in <project>/work/repo-v058, so the shared corpora are two levels up.
    corpus: path.resolve(ROOT, '../../work/corpus/zhwiki.jsonl'),
    out: path.join(ROOT, 'app/src/main/assets/ranking/word-bigram.bin'),
    meta: path.join(ROOT, 'app/src/main/assets/ranking/word-bigram.meta.json'),
    maxMb: 32,
    minWordCount: 30,
    minEdgeCount: 4,
    maxSuccessors: 12,
    maxVocab: 60000,
    maxWordLen: 6,
    // Curated everyday phrases; each one also contributes character-level counts so colloquial
    // continuations (行->吧, 好->吧) exist even though Wikipedia barely writes them.
    phrases: path.join(ROOT, 'app/src/main/assets/ranking/common-phrases.tsv'),
    phraseWeight: 12,
};

// Hand-curated continuations get p ~= 0.8 (log10 -0.097) because the phrase table is deliberately
// limited to everyday collocations; they still sort after statistically stronger successors of the
// same word, they are only guaranteed to exist.
const CURATED_PRIOR = 0.8;
const CURATED_MAX_SUCCESSORS = 6;

const FLAG = 0x01; // bit 0: scores are log10 probabilities (documentation flag)

const END = '\u0000';

function parseArgs(argv) {
    const opts = { ...DEFAULTS };
    for (let i = 2; i < argv.length; i += 2) {
        const key = argv[i].replace(/^--/, '').replace(/-([a-z])/g, (_, c) => c.toUpperCase());
        const value = argv[i + 1];
        if (value === undefined) throw new Error(`missing value for --${key}`);
        opts[key] = key === 'maxMb' || key.endsWith('Count') || key === 'maxSuccessors' || key === 'maxVocab' || key === 'maxWordLen' || key === 'phraseWeight'
            ? Number(value)
            : value;
    }
    return opts;
}

function isCjk(ch) {
    const code = ch.codePointAt(0);
    return (code >= 0x4e00 && code <= 0x9fff) || (code >= 0x3400 && code <= 0x4dbf);
}

function isCjkWord(word) {
    if (word.length < 1) return false;
    for (const ch of word) if (!isCjk(ch)) return false;
    return true;
}

function log10(value) {
    return Math.log(value) / Math.LN10;
}

function q16(score) {
    const clamped = Math.max(-7, Math.min(0, score));
    return Math.round(clamped * 1000);
}

/* ------------------------------------------------------------------ dictionary */

function loadDictionary(file, maxWordLen) {
    const root = new Map();
    let words = 0;
    const lines = fs.readFileSync(file, 'utf8').split('\n');
    for (const raw of lines) {
        const line = raw.trim();
        if (!line || line.startsWith('#')) continue;
        const eq = line.indexOf('=');
        if (eq <= 0) continue;
        for (const candidate of line.slice(eq + 1).split('|')) {
            const word = candidate.trim();
            if (!word || word.length > maxWordLen || !isCjkWord(word)) continue;
            let node = root;
            let duplicate = false;
            for (const ch of word) {
                let next = node.get(ch);
                if (!next) {
                    next = new Map();
                    node.set(ch, next);
                }
                node = next;
            }
            if (node.has(END)) duplicate = true;
            node.set(END, true);
            if (!duplicate) words += 1;
        }
    }
    return { root, words };
}

/**
 * t9-full.txt only carries multi-character words, so a tokeniser built from it alone silently drops
 * every single character (`的`, `行`, `吧` ...) and the table ends up knowing no sentence glue at all.
 * The curated single characters live in ninekey/t9-chars.tsv as `digit-key<TAB>char`; insert them into
 * the same trie so the forward maximum match can keep them.
 */
function loadSingleCharacters(file, root) {
    if (!fs.existsSync(file)) {
        console.warn(`[warn] single-character table missing: ${file}`);
        return 0;
    }
    let added = 0;
    for (const raw of fs.readFileSync(file, 'utf8').split('\n')) {
        const line = raw.trim();
        if (!line) continue;
        const tab = line.indexOf('\t');
        if (tab <= 0 || tab + 1 >= line.length) continue;
        const word = line.slice(tab + 1).trim();
        if (word.length !== 1 || !isCjkWord(word)) continue;
        let node = root.get(word);
        if (!node) {
            node = new Map();
            root.set(word, node);
        }
        if (!node.has(END)) {
            node.set(END, true);
            added += 1;
        }
    }
    return added;
}

/* ------------------------------------------------------------------ tokenise */

function tokenize(text, root, maxWordLen, out) {
    let i = 0;
    const n = text.length;
    while (i < n) {
        let node = root;
        let best = 0;
        for (let j = i; j < n && j - i < maxWordLen; j += 1) {
            node = node.get(text[j]);
            if (!node) break;
            if (node.has(END)) best = j - i + 1;
        }
        if (best > 0) {
            out.push(text.slice(i, i + best));
            i += best;
        } else {
            i += 1;
        }
    }
}

/* ------------------------------------------------------------------ corpus */

async function readCorpus(file, maxBytes, onText) {
    const stat = fs.statSync(file);
    const limit = Math.min(maxBytes, stat.size);
    const stream = fs.createReadStream(file, { encoding: 'utf8', start: 0, end: limit - 1 });
    const rl = readline.createInterface({ input: stream, crlfDelay: Infinity });
    let bytes = 0;
    let lines = 0;
    for await (const line of rl) {
        bytes += Buffer.byteLength(line, 'utf8') + 1;
        if (bytes > limit) break;
        lines += 1;
        const text = extractText(line);
        if (text) onText(text);
    }
    rl.close();
    stream.destroy();
    return { bytes, lines, truncated: stat.size > limit };
}

function extractText(line) {
    const trimmed = line.trim();
    if (!trimmed) return null;
    if (trimmed.startsWith('{')) {
        try {
            const parsed = JSON.parse(trimmed);
            for (const key of ['completion', 'text', 'content', 'body']) {
                if (typeof parsed[key] === 'string') return parsed[key];
            }
            return null;
        } catch {
            return null;
        }
    }
    return trimmed;
}

/**
 * Reads `pinyin<TAB>word` lines (the 26-key everyday phrase table) and yields the words.
 * Blank lines, comments and malformed rows are skipped.
 */
function loadPhrases(file) {
    if (!file || !fs.existsSync(file)) return [];
    const words = [];
    for (const raw of fs.readFileSync(file, 'utf8').split('\n')) {
        const line = raw.trim();
        if (!line || line.startsWith('#')) continue;
        const tab = line.indexOf('\t');
        if (tab <= 0 || tab + 1 >= line.length) continue;
        const word = line.slice(tab + 1).trim();
        if (word.length >= 1 && word.length <= 8 && isCjkWord(word)) words.push(word);
    }
    return words;
}

/* ------------------------------------------------------------------ build */

async function main() {
    const opts = parseArgs(process.argv);
    const maxBytes = opts.maxMb * 1024 * 1024;

    const started = Date.now();
    const { root, words: dictWords } = loadDictionary(opts.dict, opts.maxWordLen);
    const charWords = loadSingleCharacters(opts.chars, root);
    const dictionaryWords = dictWords + charWords;
    console.log(`[dict] ${dictWords} words + ${charWords} single characters = ${dictionaryWords} entries`);

    const unigram = new Map();
    const bigrams = new Map();
    let tokens = 0;
    const buffer = [];

    const corpus = await readCorpus(opts.corpus, maxBytes, (text) => {
        buffer.length = 0;
        tokenize(text, root, opts.maxWordLen, buffer);
        if (buffer.length === 0) return;
        tokens += buffer.length;
        let prev = null;
        for (const word of buffer) {
            unigram.set(word, (unigram.get(word) ?? 0) + 1);
            if (prev !== null) {
                let row = bigrams.get(prev);
                if (!row) {
                    row = new Map();
                    bigrams.set(prev, row);
                }
                row.set(word, (row.get(word) ?? 0) + 1);
            }
            prev = word;
        }
    });

    // Curated phrase prior: character-level counts with a fixed weight so a phrase seen once still
    // survives the edge-frequency floor.
    const curated = new Map();
    const phrases = loadPhrases(opts.phrases);
    const phraseWeight = opts.phraseWeight;
    for (const phrase of phrases) {
        let prev = null;
        for (const ch of phrase) {
            if (!isCjk(ch)) {
                prev = null;
                continue;
            }
            if (prev !== null) {
                let curatedRow = curated.get(prev);
                if (!curatedRow) {
                    curatedRow = new Set();
                    curated.set(prev, curatedRow);
                }
                curatedRow.add(ch);
            }
            unigram.set(ch, (unigram.get(ch) ?? 0) + phraseWeight);
            if (prev !== null) {
                let row = bigrams.get(prev);
                if (!row) {
                    row = new Map();
                    bigrams.set(prev, row);
                }
                row.set(ch, (row.get(ch) ?? 0) + phraseWeight);
            }
            prev = ch;
        }
    }
    console.log(`[phrases] ${phrases.length} phrases, weight ${phraseWeight}`);

    // Prune the vocabulary: frequent first, then byte-sorted so the reader can binary search.
    const frequent = [...unigram.entries()]
        .filter(([, count]) => count >= opts.minWordCount)
        .sort((a, b) => b[1] - a[1])
        .slice(0, opts.maxVocab);
    const vocab = frequent.map(([word]) => word).sort((a, b) => Buffer.compare(Buffer.from(a), Buffer.from(b)));
    const idOf = new Map();
    vocab.forEach((word, id) => idOf.set(word, id));

    const vocabCount = vocab.length;

    // Keep only edges whose both ends survived pruning; one row per surviving word, ids ascending.
    const rows = new Array(vocabCount);
    const CURATED_SCORE = q16(log10(CURATED_PRIOR)); // fixed floor for hand-curated continuations
    let curatedKept = 0;
    for (let id = 0; id < vocabCount; id += 1) {
        const word = vocab[id];
        const total = unigram.get(word);
        const source = bigrams.get(word);
        const kept = [];

        if (source && total) {
            for (const [next, count] of source) {
                if (count < opts.minEdgeCount) continue;
                const nextId = idOf.get(next);
                if (nextId === undefined) continue;
                kept.push([nextId, count]);
            }
            kept.sort((a, b) => b[1] - a[1] || a[0] - b[0]);
        }
        const top = kept.slice(0, opts.maxSuccessors)
            .sort((a, b) => a[0] - b[0])
            .map(([nextId, count]) => [nextId, q16(log10(count / total))]);

        // Curated pairs are appended after the statistical successors so a common phrase such as
        // 行吧 cannot be pushed out by Wikipedia's twelve favourite continuations of 行.
        const extra = [];
        const topIds = new Set(top.map(([nextId]) => nextId));
        const curatedRow = curated.get(word);
        if (curatedRow) {
            for (const next of curatedRow) {
                const nextId = idOf.get(next);
                if (nextId === undefined || topIds.has(nextId)) continue;
                extra.push([nextId, CURATED_SCORE]);
            }
            extra.sort((a, b) => a[0] - b[0]);
            curatedKept += Math.min(extra.length, CURATED_MAX_SUCCESSORS);
        }
        rows[id] = top.concat(extra.slice(0, CURATED_MAX_SUCCESSORS))
            .sort((a, b) => a[0] - b[0]);
    }
    console.log(`[curated] ${curatedKept} hand-curated continuations kept`);

    // Sections.
    const strBuffers = [];
    const strOffsets = new Int32Array(vocabCount + 1);
    let blobBytes = 0;
    for (let id = 0; id < vocabCount; id += 1) {
        strOffsets[id] = blobBytes;
        const buf = Buffer.from(vocab[id], 'utf8');
        strBuffers.push(buf);
        blobBytes += buf.length;
    }
    strOffsets[vocabCount] = blobBytes;

    const unigramScores = new Int16Array(vocabCount);
    for (let id = 0; id < vocabCount; id += 1) {
        const count = unigram.get(vocab[id]);
        unigramScores[id] = q16(log10(count / tokens));
    }

    const edgeOffsets = new Int32Array(vocabCount + 1);
    let actualEdgeCount = 0;
    for (let id = 0; id < vocabCount; id += 1) {
        edgeOffsets[id] = actualEdgeCount;
        actualEdgeCount += rows[id].length;
    }
    edgeOffsets[vocabCount] = actualEdgeCount;

    const edgeBuffer = Buffer.alloc(actualEdgeCount * 6);
    {
        let offset = 0;
        for (let id = 0; id < vocabCount; id += 1) {
            for (const [nextId, score] of rows[id]) {
                edgeBuffer.writeUInt32LE(nextId, offset);
                edgeBuffer.writeInt16LE(score, offset + 4);
                offset += 6;
            }
        }
        if (offset !== edgeBuffer.length) throw new Error('edge write mismatch');
    }

    const HEADER = 64;
    const strOffsetsBytes = (vocabCount + 1) * 4;
    const blob = Buffer.concat(strBuffers, blobBytes);
    const unigramBytes = vocabCount * 2;
    const edgeOffsetsBytes = (vocabCount + 1) * 4;
    const totalBytes = HEADER + strOffsetsBytes + blobBytes + unigramBytes + edgeOffsetsBytes + edgeBuffer.length;

    const out = Buffer.alloc(totalBytes);
    out.write('WBM1', 0, 'ascii');
    out.writeUInt16LE(1, 4);           // version
    out.writeUInt16LE(FLAG, 6);        // flags
    out.writeUInt32LE(vocabCount, 8);
    out.writeUInt32LE(actualEdgeCount, 12);
    out.writeUInt32LE(HEADER, 16);                                  // strOffsets
    out.writeUInt32LE(HEADER + strOffsetsBytes, 20);                // strBlob
    out.writeUInt32LE(blobBytes, 24);
    out.writeUInt32LE(HEADER + strOffsetsBytes + blobBytes, 28);    // unigram
    out.writeUInt32LE(HEADER + strOffsetsBytes + blobBytes + unigramBytes, 32); // edgeOffsets
    out.writeUInt32LE(HEADER + strOffsetsBytes + blobBytes + unigramBytes + edgeOffsetsBytes, 36); // edges
    out.writeUInt32LE(edgeBuffer.length, 40);
    out.writeUInt32LE(tokens >>> 0, 44);
    out.writeUInt32LE(totalBytes, 48);
    out.writeUInt32LE(0, 52);
    out.writeUInt32LE(0, 56);
    out.writeUInt32LE(0, 60);

    let cursor = HEADER;
    for (let id = 0; id <= vocabCount; id += 1) {
        out.writeUInt32LE(strOffsets[id], cursor);
        cursor += 4;
    }
    blob.copy(out, cursor);
    cursor += blobBytes;
    for (let id = 0; id < vocabCount; id += 1) {
        out.writeInt16LE(unigramScores[id], cursor);
        cursor += 2;
    }
    for (let id = 0; id <= vocabCount; id += 1) {
        out.writeUInt32LE(edgeOffsets[id], cursor);
        cursor += 4;
    }
    edgeBuffer.copy(out, cursor);
    cursor += edgeBuffer.length;
    if (cursor !== totalBytes) throw new Error(`wrote ${cursor} of ${totalBytes} bytes`);

    fs.mkdirSync(path.dirname(opts.out), { recursive: true });
    fs.writeFileSync(opts.out, out);
    const sha256 = crypto.createHash('sha256').update(out).digest('hex');

    const meta = {
        format: 'WBM1',
        version: 1,
        flags: FLAG,
        vocab: vocabCount,
        edges: actualEdgeCount,
        tokens,
        dictionary: {
            file: path.relative(ROOT, opts.dict).replaceAll('\\', '/'),
            words: dictionaryWords,
        },
        phrases: { file: (path.relative(ROOT, opts.phrases) || opts.phrases).split(path.sep).join('/'), words: phrases.length, weight: phraseWeight },
        corpus: {
            file: path.relative(ROOT, opts.corpus).replaceAll('\\', '/'),
            bytesRead: corpus.bytes,
            lines: corpus.lines,
            truncated: corpus.truncated,
            bytesBudget: maxBytes,
        },
        pruning: {
            minWordCount: opts.minWordCount,
            minEdgeCount: opts.minEdgeCount,
            maxSuccessors: opts.maxSuccessors,
            maxVocab: opts.maxVocab,
            maxWordLen: opts.maxWordLen,
        },
        bytes: totalBytes,
        sha256,
        builtAt: new Date().toISOString(),
        builtInMs: Date.now() - started,
        notes: [
            'scores are quantised log10 probabilities (i16, score*1000)',
            'words are byte-sorted (UTF-8) so the reader can binary search without loading the string blob',
            'edges are sorted by nextId within each word',
        ],
    };
    fs.writeFileSync(opts.meta, `${JSON.stringify(meta, null, 2)}\n`);

    console.log(`corpus  ${meta.corpus.file}: ${corpus.lines} lines, ${(corpus.bytes / 1048576).toFixed(1)} MB` +
        (corpus.truncated ? ' (truncated)' : ''));
    console.log(`tokens  ${tokens}`);
    console.log(`vocab   ${vocabCount} words, ${actualEdgeCount} edges`);
    console.log(`output  ${path.relative(ROOT, opts.out).replaceAll('\\', '/')}: ${(totalBytes / 1048576).toFixed(2)} MB`);
    console.log(`sha256  ${sha256}`);
    console.log(`elapsed ${Date.now() - started} ms`);
}

main().catch((error) => {
    console.error(error);
    process.exitCode = 1;
});
