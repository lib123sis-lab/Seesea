#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
/**
 * Build the word-trigram quantised table consumed by
 * `org.fcitx.fcitx5.android.data.lm.WordTrigram`.
 *
 * Inputs (all local, nothing is downloaded):
 *   - `app/src/main/assets/ranking/word-bigram.bin`: its 60k-word vocabulary supplies the ids, and
 *     its bigram edges supply the *context whitelist* `(a,b)` for which trigrams are counted. That
 *     keeps the counting pass inside one corpus read and bounds memory: trigrams that can never be
 *     reached by a bigram walk of the same vocabulary are not worth 40 MB of APK.
 *   - `work/corpus/zhwiki.jsonl` (first `--max-mb`, default 256 MB): the running text, tokenised with
 *     the same maximum-match segmenter as `build_bigram.mjs` (t9-full.txt + ninekey/t9-chars.tsv).
 *
 * Output: `app/src/main/assets/ranking/word-trigram.bin` + `word-trigram.meta.json`.
 *
 * Layout (little endian, all sections back to back):
 *
 *   header 80B
 *   | strOffsets (V+1)*u32 | strBlob (V byte-sorted UTF-8 words)
 *   | contextKeys C*u64 ((a<<32)|b, ascending)
 *   | contextOffsets (C+1)*u32 (entry index into the entry array)
 *   | entries E*(u32 c, i16 qScore), c ascending inside a context
 *
 * Scores are log10 P(c | a,b) quantised to i16 (score * 1000, clamped to [-7, 0]).
 *
 * Pruning to the byte budget happens by global trigram count: entries are visited highest-count
 * first, at most `--max-successors` per context survive, and the pass stops once the next entry
 * would cross `--budget-mb` (default 39, so the file stays below the 40 MB target).
 *
 * Usage:
 *   node tools/lm/build_trigram.mjs
 *   node tools/lm/build_trigram.mjs --max-mb 256 --budget-mb 39
 *   node tools/lm/build_trigram.mjs --corpus <file> --out <file> --dry-run
 */
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import readline from 'node:readline';

const ROOT = path.resolve(import.meta.dirname, '..', '..');

const DEFAULTS = {
    bigram: path.join(ROOT, 'app/src/main/assets/ranking/word-bigram.bin'),
    dict: path.join(ROOT, 'app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt'),
    chars: path.join(ROOT, 'app/src/main/assets/ninekey/t9-chars.tsv'),
    corpus: path.resolve(ROOT, '../../work/corpus/zhwiki.jsonl'),
    out: path.join(ROOT, 'app/src/main/assets/ranking/word-trigram.bin'),
    meta: path.join(ROOT, 'app/src/main/assets/ranking/word-trigram.meta.json'),
    maxMb: 256,
    budgetMb: 39,
    maxWordLen: 6,
    minContextCount: 5,
    minTrigramCount: 2,
    maxSuccessors: 16,
    maxTrigramKeys: 5_000_000,
    sampleLimit: 12,
};

const HEADER_BYTES = 80;
const CONTEXT_KEY_BYTES = 8;
const ENTRY_BYTES = 6;
const FLAG_LOG10 = 0x01;
const MAGIC = 'WTM1';
const VERSION = 1;

const END = '\u0000';

function parseArgs(argv) {
    const opts = { ...DEFAULTS };
    const numeric = new Set([
        'maxMb', 'budgetMb', 'maxWordLen', 'minContextCount', 'minTrigramCount',
        'maxSuccessors', 'maxTrigramKeys', 'sampleLimit',
    ]);
    for (let i = 2; i < argv.length; i += 1) {
        const arg = argv[i];
        if (!arg.startsWith('--')) throw new Error(`unknown argument: ${arg}`);
        const key = arg.slice(2).replace(/-([a-z])/g, (_, c) => c.toUpperCase());
        if (key === 'dryRun') {
            opts.dryRun = true;
            continue;
        }
        const value = argv[i + 1];
        if (value === undefined) throw new Error(`missing value for --${key}`);
        opts[key] = numeric.has(key) ? Number(value) : value;
        i += 1;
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

function mb(bytes) {
    return `${(bytes / 1048576).toFixed(2)} MB`;
}

/* ------------------------------------------------------------------ dictionary */

function loadDictionary(file, maxWordLen) {
    const root = new Map();
    let words = 0;
    for (const raw of fs.readFileSync(file, 'utf8').split('\n')) {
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

/* ------------------------------------------------------------------ bigram asset */

/**
 * Reads the vocabulary (byte-sorted) and the edge lists of the packaged WBM1 table.
 * Returns `{ vocab, edges }` where `edges[id]` is a `Uint32Array` of successor ids.
 */
function readBigramAsset(file) {
    const buffer = fs.readFileSync(file);
    if (buffer.toString('ascii', 0, 4) !== 'WBM1') throw new Error(`${file}: not a WBM1 table`);
    const version = buffer.readUInt16LE(4);
    if (version !== 1) throw new Error(`${file}: unsupported WBM1 version ${version}`);
    const vocabCount = buffer.readUInt32LE(8);
    const edgeCount = buffer.readUInt32LE(12);
    const strOffsetsOffset = buffer.readUInt32LE(16);
    const strBlobOffset = buffer.readUInt32LE(20);
    const edgeOffsetsOffset = buffer.readUInt32LE(32);
    const edgesOffset = buffer.readUInt32LE(36);

    const offsets = new Uint32Array(vocabCount + 1);
    for (let i = 0; i <= vocabCount; i += 1) {
        offsets[i] = buffer.readUInt32LE(strOffsetsOffset + i * 4);
    }
    const vocab = new Array(vocabCount);
    for (let i = 0; i < vocabCount; i += 1) {
        vocab[i] = buffer.toString('utf8', strBlobOffset + offsets[i], strBlobOffset + offsets[i + 1]);
    }

    const edgeOffsets = new Uint32Array(vocabCount + 1);
    for (let i = 0; i <= vocabCount; i += 1) {
        edgeOffsets[i] = buffer.readUInt32LE(edgeOffsetsOffset + i * 4);
    }
    const edges = new Array(vocabCount);
    for (let id = 0; id < vocabCount; id += 1) {
        const start = edgeOffsets[id];
        const end = edgeOffsets[id + 1];
        const row = new Uint32Array(end - start);
        for (let i = start; i < end; i += 1) {
            row[i - start] = buffer.readUInt32LE(edgesOffset + i * ENTRY_BYTES);
        }
        edges[id] = row;
    }
    return { vocab, edges, edgeCount };
}

/* ------------------------------------------------------------------ build */

async function main() {
    const opts = parseArgs(process.argv);
    const started = Date.now();
    const maxBytes = Math.round(opts.maxMb * 1048576);
    const budgetBytes = Math.round(opts.budgetMb * 1048576);
    if (budgetBytes > 40 * 1048576) {
        throw new Error(`--budget-mb ${opts.budgetMb} exceeds the 40 MB target`);
    }

    const bigram = readBigramAsset(opts.bigram);
    const vocab = bigram.vocab;
    const V = vocab.length;
    const idOf = new Map();
    vocab.forEach((word, id) => idOf.set(word, id));
    console.log(`[bigram] vocab ${V} words, ${bigram.edgeCount} edges (context whitelist)`);

    // Context whitelist: every (a,b) pair the bigram table can walk. contexts maps
    // ctx = a*V+b to its occurrence count in the trigram corpus window.
    const contexts = new Map();
    for (let a = 0; a < V; a += 1) {
        const row = bigram.edges[a];
        for (let i = 0; i < row.length; i += 1) {
            contexts.set(a * V + row[i], 0);
        }
    }
    console.log(`[contexts] ${contexts.size} whitelisted bigram contexts`);

    const { root: trie, words: dictWords } = loadDictionary(opts.dict, opts.maxWordLen);
    const charWords = loadSingleCharacters(opts.chars, trie);
    console.log(`[dict] ${dictWords} words + ${charWords} single characters`);

    const trigrams = new Map();
    let tokens = 0;
    let prunes = 0;
    let prunedKeys = 0;
    const buffer = [];

    const pruneIfNeeded = () => {
        if (trigrams.size <= opts.maxTrigramKeys) return;
        const before = trigrams.size;
        for (const [key, count] of trigrams) {
            if (count < opts.minTrigramCount) trigrams.delete(key);
        }
        prunes += 1;
        prunedKeys += before - trigrams.size;
        if (trigrams.size > opts.maxTrigramKeys) {
            throw new Error(`trigram count map still ${trigrams.size} keys after pruning; raise --max-trigram-keys`);
        }
    };

    const corpus = await readCorpus(opts.corpus, maxBytes, (text) => {
        buffer.length = 0;
        tokenize(text, trie, opts.maxWordLen, buffer);
        if (buffer.length === 0) return;
        tokens += buffer.length;
        let a = -1;
        let b = -1;
        for (const word of buffer) {
            const c = idOf.get(word);
            if (c === undefined) {
                a = -1;
                b = -1;
                continue;
            }
            if (a >= 0 && b >= 0) {
                const ctx = a * V + b;
                if (contexts.has(ctx)) {
                    contexts.set(ctx, contexts.get(ctx) + 1);
                    const key = ctx * V + c;
                    trigrams.set(key, (trigrams.get(key) ?? 0) + 1);
                    if (trigrams.size > opts.maxTrigramKeys) pruneIfNeeded();
                }
            }
            a = b;
            b = c;
        }
    });
    console.log(`[corpus] ${corpus.lines} lines, ${mb(corpus.bytes)}${corpus.truncated ? ' (truncated)' : ''}, ${tokens} tokens`);
    if (prunedKeys > 0) console.log(`[prune] dropped ${prunedKeys} singleton trigrams in ${prunes} pass(es)`);

    // Keep contexts that actually occurred, then at most `maxSuccessors` per context. The global
    // count order below decides which entries survive the byte budget, so build one flat candidate
    // list and sort it by count descending.
    let candidateCount = 0;
    for (const [ctx, count] of contexts) {
        if (count >= opts.minContextCount) candidateCount += 1; // at least one trigram per context
    }
    console.log(`[contexts] ${candidateCount} contexts with count >= ${opts.minContextCount}`);

    const ctxKeys = new Float64Array(trigrams.size);
    const cIds = new Uint32Array(trigrams.size);
    const counts = new Uint32Array(trigrams.size);
    let n = 0;
    for (const [key, count] of trigrams) {
        if (count < opts.minTrigramCount) continue;
        const ctx = Math.floor(key / V);
        const c = key - ctx * V;
        const ctxCount = contexts.get(ctx);
        if (!ctxCount || ctxCount < opts.minContextCount) continue;
        ctxKeys[n] = ctx;
        cIds[n] = c;
        counts[n] = count;
        n += 1;
    }
    const total = n;
    console.log(`[trigrams] ${total} candidates (count >= ${opts.minTrigramCount})`);

    // Sort candidate indexes by count descending; ties by context then successor for determinism.
    const order = new Uint32Array(total);
    for (let i = 0; i < total; i += 1) order[i] = i;
    order.sort((left, right) => {
        const diff = counts[right] - counts[left];
        if (diff !== 0) return diff;
        const ctxDiff = ctxKeys[left] - ctxKeys[right];
        if (ctxDiff !== 0) return ctxDiff;
        return cIds[left] - cIds[right];
    });

    const perContext = new Map();
    const entries = [];
    let strBlobBytes = 0;
    for (let i = 0; i < V; i += 1) strBlobBytes += Buffer.byteLength(vocab[i], 'utf8');

    // Greedy fill: walk the count order, cap each context at maxSuccessors, stop at the byte budget.
    for (let i = 0; i < total; i += 1) {
        const index = order[i];
        const ctx = ctxKeys[index];
        const kept = perContext.get(ctx) ?? 0;
        if (kept >= opts.maxSuccessors) continue;
        const current =
            HEADER_BYTES +
            (V + 1) * 4 +
            strBlobBytes +
            perContext.size * CONTEXT_KEY_BYTES +
            (perContext.size + 1) * 4 +
            entries.length * ENTRY_BYTES;
        const next =
            current +
            (kept === 0 ? CONTEXT_KEY_BYTES + 4 : 0) +
            ENTRY_BYTES;
        if (next > budgetBytes) break;
        perContext.set(ctx, kept + 1);
        entries.push({ ctx, c: cIds[index], count: counts[index] });
    }
    console.log(`[prune] kept ${entries.length} trigram entries across ${perContext.size} contexts`);

    // Group entries by context, sort contexts ascending and successors ascending.
    const byContext = new Map();
    for (const entry of entries) {
        let row = byContext.get(entry.ctx);
        if (!row) {
            row = [];
            byContext.set(entry.ctx, row);
        }
        row.push(entry);
    }
    const contextList = [...byContext.keys()].sort((left, right) => left - right);
    const contextOffsets = new Uint32Array(contextList.length + 1);
    for (let i = 0; i < contextList.length; i += 1) {
        contextOffsets[i] = i === 0 ? 0 : contextOffsets[i - 1] + byContext.get(contextList[i - 1]).length;
    }
    contextOffsets[contextList.length] = entries.length;

    // Serialise strings.
    const strOffsets = new Uint32Array(V + 1);
    const strBuffers = [];
    let blobCursor = 0;
    for (let id = 0; id < V; id += 1) {
        strOffsets[id] = blobCursor;
        const buf = Buffer.from(vocab[id], 'utf8');
        strBuffers.push(buf);
        blobCursor += buf.length;
    }
    strOffsets[V] = blobCursor;
    if (blobCursor !== strBlobBytes) throw new Error('string blob size mismatch');

    const strOffsetsOffset = HEADER_BYTES;
    const strBlobOffset = strOffsetsOffset + (V + 1) * 4;
    const contextKeysOffset = strBlobOffset + strBlobBytes;
    const contextOffsetsOffset = contextKeysOffset + contextList.length * CONTEXT_KEY_BYTES;
    const entriesOffset = contextOffsetsOffset + (contextList.length + 1) * 4;
    const totalBytes = entriesOffset + entries.length * ENTRY_BYTES;
    if (totalBytes > 40 * 1048576) throw new Error(`output ${mb(totalBytes)} exceeds the 40 MB target`);

    const out = Buffer.alloc(totalBytes);
    out.write(MAGIC, 0, 'ascii');
    out.writeUInt16LE(VERSION, 4);
    out.writeUInt16LE(FLAG_LOG10, 6);
    out.writeUInt32LE(V, 8);
    out.writeUInt32LE(contextList.length, 12);
    out.writeUInt32LE(entries.length, 16);
    out.writeUInt32LE(strOffsetsOffset, 20);
    out.writeUInt32LE(strBlobOffset, 24);
    out.writeUInt32LE(strBlobBytes, 28);
    out.writeUInt32LE(contextKeysOffset, 32);
    out.writeUInt32LE(contextOffsetsOffset, 36);
    out.writeUInt32LE(entriesOffset, 40);
    out.writeUInt32LE(entries.length * ENTRY_BYTES, 44);
    out.writeUInt32LE(tokens >>> 0, 48);
    out.writeUInt32LE(totalBytes, 52);
    out.writeUInt32LE(corpus.bytes, 56);
    out.writeUInt32LE(0, 60);
    out.writeUInt32LE(0, 64);
    out.writeUInt32LE(0, 68);
    out.writeUInt32LE(0, 72);
    out.writeUInt32LE(0, 76);

    let cursor = strOffsetsOffset;
    for (let id = 0; id <= V; id += 1) {
        out.writeUInt32LE(strOffsets[id], cursor);
        cursor += 4;
    }
    for (const buf of strBuffers) {
        buf.copy(out, cursor);
        cursor += buf.length;
    }
    for (const ctx of contextList) {
        const a = Math.floor(ctx / V);
        const b = ctx - a * V;
        out.writeUInt32LE(a, cursor);
        out.writeUInt32LE(b, cursor + 4);
        cursor += 8;
    }
    for (let i = 0; i <= contextList.length; i += 1) {
        out.writeUInt32LE(contextOffsets[i], cursor);
        cursor += 4;
    }
    const samples = [];
    for (const ctx of contextList) {
        const row = byContext.get(ctx).sort((left, right) => left.c - right.c);
        const ctxCount = contexts.get(ctx);
        const a = Math.floor(ctx / V);
        const b = ctx - a * V;
        for (const entry of row) {
            out.writeUInt32LE(entry.c, cursor);
            const score = q16(log10(entry.count / ctxCount));
            out.writeInt16LE(score, cursor + 4);
            cursor += ENTRY_BYTES;
            if (samples.length < opts.sampleLimit && entry.count >= 50) {
                samples.push({
                    context: `${vocab[a]}${vocab[b]}`,
                    next: vocab[entry.c],
                    count: entry.count,
                    contextCount: ctxCount,
                    score: score / 1000,
                });
            }
        }
    }
    if (cursor !== totalBytes) throw new Error(`wrote ${cursor} of ${totalBytes} bytes`);

    if (opts.dryRun) {
        console.log(`[dry-run] would write ${mb(totalBytes)} to ${opts.out}`);
        return;
    }

    fs.mkdirSync(path.dirname(opts.out), { recursive: true });
    fs.writeFileSync(opts.out, out);
    const sha256 = crypto.createHash('sha256').update(out).digest('hex');

    const meta = {
        format: MAGIC,
        version: VERSION,
        flags: FLAG_LOG10,
        vocab: V,
        contexts: contextList.length,
        entries: entries.length,
        tokens,
        corpus: {
            file: path.relative(ROOT, opts.corpus).split(path.sep).join('/'),
            bytesRead: corpus.bytes,
            bytesBudget: maxBytes,
            lines: corpus.lines,
            truncated: corpus.truncated,
        },
        vocabulary: {
            file: path.relative(ROOT, opts.bigram).split(path.sep).join('/'),
            words: V,
            note: 'ids are shared with word-bigram.bin so the decoder can mix both tables',
        },
        contexts: {
            source: 'word-bigram.bin edges',
            whitelisted: contexts.size,
            kept: contextList.length,
        },
        pruning: {
            minContextCount: opts.minContextCount,
            minTrigramCount: opts.minTrigramCount,
            maxSuccessors: opts.maxSuccessors,
            budgetMb: opts.budgetMb,
            maxTrigramKeys: opts.maxTrigramKeys,
        },
        bytes: totalBytes,
        sha256,
        samples,
        builtAt: new Date().toISOString(),
        builtInMs: Date.now() - started,
        notes: [
            'scores are quantised log10 P(c | a,b) (i16, score*1000)',
            'words are byte-sorted (UTF-8) so the reader can binary search without a string heap',
            'contexts are sorted ascending by (a<<32)|b; successors are sorted by id inside a context',
            'entries were pruned by global count until the byte budget was reached',
        ],
    };
    fs.writeFileSync(opts.meta, `${JSON.stringify(meta, null, 2)}\n`);

    console.log(`corpus   ${meta.corpus.file}: ${corpus.lines} lines, ${mb(corpus.bytes)}`);
    console.log(`vocab    ${V} words, ${contextList.length} contexts, ${entries.length} entries`);
    console.log(`output   ${path.relative(ROOT, opts.out).split(path.sep).join('/')}: ${mb(totalBytes)}`);
    console.log(`sha256   ${sha256}`);
    console.log(`elapsed  ${Date.now() - started} ms`);
    if (samples.length > 0) {
        console.log('[samples] context -> next (count/context, score)');
        for (const sample of samples) {
            console.log(`  ${sample.context} -> ${sample.next}  (${sample.count}/${sample.contextCount}, ${sample.score})`);
        }
    }
}

main().catch((error) => {
    console.error(error);
    process.exitCode = 1;
});
