#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
/**
 * Replays [SentenceDecoder] over the *shipping* bigram/trigram assets to compare the top-1 sentence
 * with and without the 3-gram term, without an Android build.
 *
 * This is a faithful port of `app/src/main/java/org/fcitx/fcitx5/android/data/lm/SentenceDecoder.kt`
 * (same beam, weights, penalties and length penalty) reading `word-bigram.bin` / `word-trigram.bin`
 * with the same record layout as `WordBigram.kt` / `WordTrigram.kt`.
 *
 * Candidate slots come from `t9-full.txt`: the sentence is first segmented with the same
 * maximum-match tokeniser `build_bigram.mjs` uses, then each word's slot is the word list of its
 * nine-key bucket (`weixin` -> `934946`), the intended word guaranteed to stay in the first
 * `--candidates`. That is what a nine-key sentence decode actually chooses between: not
 * orthographic noise, but genuine homophones such as `微信/维新/违心`.
 *
 * Usage:
 *   node tools/lm/report_trigram_decoder.mjs
 *   node tools/lm/report_trigram_decoder.mjs --sentence 我们需要更多的研究和讨论
 *   node tools/lm/report_trigram_decoder.mjs --natural --golden app/src/main/assets/eval/golden-candidates.tsv
 *   --natural keeps dictionary order and reports missing slots without seeding the answer.
 *   Segmentation still uses the reference text; this only evaluates ranking.
 *   node tools/lm/report_trigram_decoder.mjs --char-slots   # per-character homophones instead
 */
import fs from 'node:fs';
import path from 'node:path';

const ROOT = path.resolve(import.meta.dirname, '..', '..');
const BIGRAM = path.join(ROOT, 'app/src/main/assets/ranking/word-bigram.bin');
const TRIGRAM = path.join(ROOT, 'app/src/main/assets/ranking/word-trigram.bin');
const CHARS = path.join(ROOT, 'app/src/main/assets/ninekey/t9-chars.tsv');
const FULL = path.join(ROOT, 'app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt');

const DEFAULT_SENTENCES = [
    '中国政府今天宣布了新的经济政策',
    '这个国家的发展速度非常快',
    '我们需要更多的研究和讨论',
];

const UNSEEN_BIGRAM_PENALTY = -3.0;
const UNSEEN_TRIGRAM_PENALTY = -2.0;
const UNIGRAM_WEIGHT = 0.4;
const TRIGRAM_WEIGHT = 0.5;
const LENGTH_PENALTY = 0.02;
const BEAM = 4;
const CANDIDATES = 16;
const UNKNOWN_UNIGRAM = -7.0;

const END = '\u0000';

function parseArgs(argv) {
    const opts = { sentences: [], charSlots: false, candidates: CANDIDATES };
    for (let i = 2; i < argv.length; i += 1) {
        const arg = argv[i];
        if (arg === '--models') {
            opts.models = argv[++i];
        } else if (arg === '--golden') {
            opts.sentences = fs.readFileSync(argv[++i], 'utf8').split(/\r?\n/)
                .map(line => line.split('\t')[1]).filter(word => word && /^[一-鿿]{4,16}$/.test(word));
        } else if (arg === '--sentence') {
            opts.sentences.push(argv[i + 1]);
            i += 1;
        } else if (arg === '--natural') {
            opts.natural = true;
        } else if (arg === '--char-slots') {
            opts.charSlots = true;
        } else if (arg === '--candidates') {
            opts.candidates = Number(argv[i + 1]);
            i += 1;
        } else {
            throw new Error(`unknown argument: ${arg}`);
        }
    }
    return opts;
}

/* ------------------------------------------------------------------ bigram */

function loadBigram(file) {
    const buffer = fs.readFileSync(file);
    if (buffer.toString('ascii', 0, 4) !== 'WBM1') throw new Error('bigram: not WBM1');
    const V = buffer.readUInt32LE(8);
    const E = buffer.readUInt32LE(12);
    const strOffsetsOffset = buffer.readUInt32LE(16);
    const strBlobOffset = buffer.readUInt32LE(20);
    const unigramOffset = buffer.readUInt32LE(28);
    const edgeOffsetsOffset = buffer.readUInt32LE(32);
    const edgesOffset = buffer.readUInt32LE(36);

    const offsets = new Uint32Array(V + 1);
    for (let i = 0; i <= V; i += 1) offsets[i] = buffer.readUInt32LE(strOffsetsOffset + i * 4);
    const vocab = new Array(V);
    const idOf = new Map();
    for (let i = 0; i < V; i += 1) {
        const word = buffer.toString('utf8', strBlobOffset + offsets[i], strBlobOffset + offsets[i + 1]);
        vocab[i] = word;
        idOf.set(word, i);
    }
    const unigram = new Int16Array(V);
    for (let i = 0; i < V; i += 1) unigram[i] = buffer.readInt16LE(unigramOffset + i * 2);
    const edgeOffsets = new Uint32Array(V + 1);
    for (let i = 0; i <= V; i += 1) edgeOffsets[i] = buffer.readUInt32LE(edgeOffsetsOffset + i * 4);
    const edges = new Map();
    for (let id = 0; id < V; id += 1) {
        for (let i = edgeOffsets[id]; i < edgeOffsets[id + 1]; i += 1) {
            const next = buffer.readUInt32LE(edgesOffset + i * 6);
            const score = buffer.readInt16LE(edgesOffset + i * 6 + 4);
            edges.set(id * V + next, score);
        }
    }
    return { V, E, vocab, idOf, unigram, edges };
}

/* ------------------------------------------------------------------ trigram */

function loadTrigram(file) {
    const buffer = fs.readFileSync(file);
    if (buffer.toString('ascii', 0, 4) !== 'WTM1') throw new Error('trigram: not WTM1');
    const V = buffer.readUInt32LE(8);
    const C = buffer.readUInt32LE(12);
    const E = buffer.readUInt32LE(16);
    const strOffsetsOffset = buffer.readUInt32LE(20);
    const strBlobOffset = buffer.readUInt32LE(24);
    const contextKeysOffset = buffer.readUInt32LE(32);
    const contextOffsetsOffset = buffer.readUInt32LE(36);
    const entriesOffset = buffer.readUInt32LE(40);

    const offsets = new Uint32Array(V + 1);
    for (let i = 0; i <= V; i += 1) offsets[i] = buffer.readUInt32LE(strOffsetsOffset + i * 4);
    const vocab = new Array(V);
    const idOf = new Map();
    for (let i = 0; i < V; i += 1) {
        const word = buffer.toString('utf8', strBlobOffset + offsets[i], strBlobOffset + offsets[i + 1]);
        vocab[i] = word;
        idOf.set(word, i);
    }
    const contextOffsets = new Uint32Array(C + 1);
    for (let i = 0; i <= C; i += 1) contextOffsets[i] = buffer.readUInt32LE(contextOffsetsOffset + i * 4);
    const contextKey = (first, second) => first * 4294967296 + second;

    function contextIndex(firstId, secondId) {
        const probe = contextKey(firstId, secondId);
        let low = 0;
        let high = C - 1;
        while (low <= high) {
            const mid = (low + high) >>> 1;
            const value = contextKey(
                buffer.readUInt32LE(contextKeysOffset + mid * 8),
                buffer.readUInt32LE(contextKeysOffset + mid * 8 + 4),
            );
            if (value < probe) low = mid + 1;
            else if (value > probe) high = mid - 1;
            else return mid;
        }
        return -1;
    }

    function entryScore(firstId, secondId, wordId) {
        const context = contextIndex(firstId, secondId);
        if (context < 0) return null;
        let low = contextOffsets[context];
        let high = contextOffsets[context + 1] - 1;
        while (low <= high) {
            const mid = (low + high) >>> 1;
            const next = buffer.readUInt32LE(entriesOffset + mid * 6);
            if (next < wordId) low = mid + 1;
            else if (next > wordId) high = mid - 1;
            else return buffer.readInt16LE(entriesOffset + mid * 6 + 4);
        }
        return null;
    }

    return { V, C, E, vocab, idOf, entryScore };
}

/* ------------------------------------------------------------------ decoder */

function makeScorer(bigram, trigram) {
    const uni = (word) => {
        const id = bigram.idOf.get(word);
        return id === undefined ? UNKNOWN_UNIGRAM : bigram.unigram[id] / 1000;
    };
    const bigramScore = (prev, word) => {
        const a = bigram.idOf.get(prev);
        const b = bigram.idOf.get(word);
        if (a === undefined || b === undefined) return UNSEEN_BIGRAM_PENALTY;
        const raw = (bigram.edges.get(a * bigram.V + b) ?? 0) / 1000;
        return raw === 0 ? UNSEEN_BIGRAM_PENALTY : raw;
    };
    const trigramScore = (first, second, word) => {
        if (!trigram) return 0;
        const a = trigram.idOf.get(first);
        const b = trigram.idOf.get(second);
        const c = trigram.idOf.get(word);
        if (a === undefined || b === undefined || c === undefined) return 0;
        const raw = trigram.entryScore(a, b, c);
        if (raw === null) return 0;
        return TRIGRAM_WEIGHT * Math.max(0, Math.min(0, raw / 1000) - UNSEEN_TRIGRAM_PENALTY);
    };
    return { uni, bigramScore, trigramScore };
}

function decode(scorer, slots, withTrigram) {
    const n = slots.length;
    let beam = [{ words: new Array(n).fill(null), score: 0, last: null }];
    for (let index = 0; index < n; index += 1) {
        const next = [];
        for (const state of beam) {
            for (const candidate of slots[index]) {
                let incremental = UNIGRAM_WEIGHT * scorer.uni(candidate);
                if (state.last !== null) {
                    incremental += scorer.bigramScore(state.last, candidate);
                    if (withTrigram && index >= 2) {
                        incremental += scorer.trigramScore(state.words[index - 2], state.last, candidate);
                    }
                }
                const words = state.words.slice();
                words[index] = candidate;
                next.push({ words, score: state.score + incremental, last: candidate });
            }
        }
        next.sort((left, right) => right.score - left.score);
        beam = next.slice(0, BEAM);
    }
    const out = [];
    for (const state of beam) {
        let chars = 0;
        for (const word of state.words) chars += word.length;
        out.push({
            text: state.words.join(''),
            score: state.score - LENGTH_PENALTY * Math.max(0, chars - n),
            perWord: state.words.slice(),
        });
    }
    out.sort((left, right) => right.score - left.score);
    return out;
}

/* ------------------------------------------------------------------ slots */

function loadFullTable(file) {
    const buckets = new Map();
    const digitsOfWord = new Map();
    for (const raw of fs.readFileSync(file, 'utf8').split('\n')) {
        const line = raw.trim();
        if (!line) continue;
        const eq = line.indexOf('=');
        if (eq <= 0) continue;
        const key = line.slice(0, eq);
        const tokens = line.slice(eq + 1).split('|');
        const words = [];
        for (let i = 0; i + 1 < tokens.length; i += 2) {
            const word = tokens[i];
            if (!word) continue;
            words.push(word);
            if (!digitsOfWord.has(word)) {
                digitsOfWord.set(word, key);
            }
        }
        buckets.set(key, words);
    }
    return { buckets, digitsOfWord };
}

function loadDictionary(file, maxWordLen) {
    const root = new Map();
    for (const raw of fs.readFileSync(file, 'utf8').split('\n')) {
        const line = raw.trim();
        if (!line) continue;
        const eq = line.indexOf('=');
        if (eq <= 0) continue;
        for (const candidate of line.slice(eq + 1).split('|')) {
            const word = candidate.trim();
            if (!word || word.length > maxWordLen) continue;
            let node = root;
            for (const ch of word) {
                let next = node.get(ch);
                if (!next) {
                    next = new Map();
                    node.set(ch, next);
                }
                node = next;
            }
            node.set(END, true);
        }
    }
    for (const raw of fs.readFileSync(CHARS, 'utf8').split('\n')) {
        const line = raw.trim();
        if (!line) continue;
        const tab = line.indexOf('\t');
        if (tab <= 0 || tab + 1 >= line.length) continue;
        const word = line.slice(tab + 1).trim();
        if (word.length !== 1) continue;
        let node = root.get(word);
        if (!node) {
            node = new Map();
            root.set(word, node);
        }
        node.set(END, true);
    }
    return root;
}

function tokenize(text, root, maxWordLen) {
    const out = [];
    let i = 0;
    while (i < text.length) {
        let node = root;
        let best = 0;
        for (let j = i; j < text.length && j - i < maxWordLen; j += 1) {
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
    return out;
}

function loadCharGroups(file) {
    const charsOf = new Map();
    const codesOf = new Map();
    for (const raw of fs.readFileSync(file, 'utf8').split('\n')) {
        const line = raw.trim();
        if (!line) continue;
        const tab = line.indexOf('\t');
        if (tab <= 0 || tab + 1 >= line.length) continue;
        const code = line.slice(0, tab);
        const word = line.slice(tab + 1).trim();
        if (word.length !== 1) continue;
        if (!charsOf.has(code)) charsOf.set(code, []);
        if (!charsOf.get(code).includes(word)) charsOf.get(code).push(word);
        if (!codesOf.has(word)) codesOf.set(word, []);
        codesOf.get(word).push(code);
    }
    return { charsOf, codesOf };
}

function slotForWord(word, full, limit) {
    const digits = full.digitsOfWord.get(word);
    const bucket = digits ? full.buckets.get(digits) : undefined;
    if (!bucket) return [word];
    const slot = [word];
    for (const candidate of bucket) {
        if (slot.length >= limit) break;
        if (!slot.includes(candidate)) slot.push(candidate);
    }
    return slot;
}

function slotsForSentence(sentence, opts, root, full, groups) {
    if (opts.charSlots && opts.natural) throw new Error('--natural requires word slots');
    if (opts.charSlots) {
        const slots = [];
        for (const ch of sentence) {
            const codes = groups.codesOf.get(ch) ?? [];
            const slot = [ch];
            for (const code of codes) {
                for (const candidate of groups.charsOf.get(code) ?? []) {
                    if (slot.length >= opts.candidates) break;
                    if (!slot.includes(candidate)) slot.push(candidate);
                }
            }
            slots.push(slot);
        }
        return { words: [...sentence], slots };
    }
    const words = tokenize(sentence, root, 6);
    if (opts.natural) {
        const slots = words.map(word => [...new Set(full.buckets.get(full.digitsOfWord.get(word)) ?? [])]
            .slice(0, opts.candidates));
        return { words, slots };
    }
    return { words, slots: words.map((word) => slotForWord(word, full, opts.candidates)) };
}

/* ------------------------------------------------------------------ main */

function main() {
    const opts = parseArgs(process.argv);
    const sentences = opts.sentences.length > 0 ? opts.sentences : DEFAULT_SENTENCES;
    const bigram = loadBigram(opts.models ? path.join(opts.models, path.basename(BIGRAM)) : BIGRAM);
    const trigram = loadTrigram(opts.models ? path.join(opts.models, path.basename(TRIGRAM)) : TRIGRAM);
    const full = loadFullTable(FULL);
    const root = loadDictionary(FULL, 6);
    const groups = loadCharGroups(CHARS);
    const scorer = makeScorer(bigram, trigram);
    console.log(`bigram  ${bigram.V} words, ${bigram.E} edges`);
    console.log(`trigram ${trigram.V} words, ${trigram.C} contexts, ${trigram.E} entries`);
    let contested = 0, contestedHits = 0;
    let same = 0, hits = 0, triHits = 0, missing = 0, omitted = 0;
    for (const sentence of sentences) {
        const { words, slots } = slotsForSentence(sentence, opts, root, full, groups);
        console.log(`\nsentence (${slots.length} slots) ${sentence}`);
        console.log(`  tokens      ${words.join(' / ')}`);
        if (slots.some((slot) => slot.length < 2)) {
            const single = slots.map((slot, index) => (slot.length < 2 ? words[index] : null)).filter(Boolean);
            console.log(`  no rivals   ${single.join('、')} (single-candidate slot)`);
        }
        if (words.join('') !== sentence || !slots.length || slots.some(s => !s.length)) {
            omitted++;
            continue;
        }
        if (words.some((w,i) => !slots[i].includes(w))) missing++;
        const without = decode(scorer, slots, false)[0];
        const withTri = decode(scorer, slots, true)[0];
        if (without.text === sentence) hits++;
        if (withTri.text === sentence) triHits++;
        if (slots.some(slot => slot.length > 1)) {
            contested++;
            if (withTri.text === sentence) contestedHits++;
        }
        console.log(`  bigram-only ${without.text}  (${without.score.toFixed(3)})`);
        console.log(`  +trigram    ${withTri.text}  (${withTri.score.toFixed(3)})`);
        if (without.text === withTri.text) same += 1;
        const changes = without.perWord
            .map((word, index) => (word === withTri.perWord[index] ? null : `${word}->${withTri.perWord[index]}`))
            .filter(Boolean);
        console.log(`  changed     ${changes.length > 0 ? changes.join(' ') : 'none'}`);
    }
    console.log(JSON.stringify({total: sentences.length, hits, triHits, missing, omitted, contested, contestedHits}));
    console.log(`\nsummary: ${same}/${sentences.length - omitted} unchanged top-1`);
}

main();
