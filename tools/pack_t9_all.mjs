#!/usr/bin/env node
/*
 * Pack the whole-dictionary nine-key fallback table (`t9-all.txt`) into the
 * compact binary container `.t9a` (version 1).
 *
 * The text table is `digits=word|word|...` (one key per line, words in rank
 * order). The binary form keeps the same information but drops the ASCII
 * overhead of digits, separators and duplicated characters:
 *
 *   - keys are front-coded against the previous (sorted) key and the suffix is
 *     packed two digits per byte;
 *   - per-key word ranges are stored as a delta of the first word index plus a
 *     one-byte count (at most 6 words in the shipped table);
 *   - the word pool is character-coded: a sorted code-point table, 2-bit word
 *     lengths and one fixed-width code per character. The shipped table only
 *     uses 2-4 character words, so 2 bits are enough for the length.
 *   - both sections are deflated when that is smaller (the common case).
 *
 * Unknown future sections are skipped by size, so the container stays
 * forward-compatible: `flags` records which optional sections are present
 * (pinyin pool, per-word uint16 weights) and the header carries their stored
 * and raw sizes.
 *
 * Layout (little endian):
 *
 *   0  magic  "T9A1"            4  version u16        6  flags u16
 *   8  keyCount u32            12  wordCount u32
 *  16  keyStoredBytes u32      20  poolStoredBytes u32
 *  24  keyRawBytes u32         28  poolRawBytes u32
 *  -- key section (raw layout, optionally deflated) --
 *     per key, sorted: u8 commonPrefixLen, u8 suffixLen,
 *                      ceil(suffixLen/2) bytes of digit nibbles,
 *                      varint(firstWordIndex - previousFirstWordIndex),
 *                      u8 wordCount
 *  -- pool section (raw layout, optionally deflated) --
 *     u8 charBits, u16 charCount, u16*charCount code points,
 *     packed 3-bit word lengths (len-1; 2 bits in version 1),
 *     packed charBits-wide character ids,
 *     [u16*wordCount weights]        when flags bit 3 is set
 *     [pinyin pool: same shape as the word pool]  when flags bit 2 is set
 *
 * Usage:
 *   node tools/pack_t9_all.mjs --in <t9-all.txt> --out <t9-all.t9a>
 *   node tools/pack_t9_all.mjs --in ... --out ... --weights t9-all.weights.tsv --verify --json
 */
import { readFileSync, writeFileSync, statSync } from "node:fs";
import { deflateRawSync, inflateRawSync } from "node:zlib";

const MAGIC = "T9A1";
const VERSION = 3;
const HEADER_SIZE = 32;
const FLAG_KEYS_DEFLATED = 1 << 0;
const FLAG_POOL_DEFLATED = 1 << 1;
const FLAG_HAS_PINYIN = 1 << 2;
const FLAG_HAS_WEIGHTS = 1 << 3;

class BitWriter {
  constructor() {
    this.bytes = [];
    this.acc = 0;
    this.bits = 0;
  }
  write(value, width) {
    this.acc = (this.acc << width) | (value & ((1 << width) - 1));
    this.bits += width;
    while (this.bits >= 8) {
      this.bits -= 8;
      this.bytes.push((this.acc >>> this.bits) & 0xff);
    }
  }
  finish() {
    if (this.bits > 0) {
      this.bytes.push((this.acc << (8 - this.bits)) & 0xff);
      this.bits = 0;
    }
    return Buffer.from(this.bytes);
  }
}

class BitReader {
  constructor(buffer) {
    this.buffer = buffer;
    this.bit = 0;
  }
  read(width) {
    let value = 0;
    for (let i = 0; i < width; i++) {
      const byte = this.buffer[this.bit >>> 3] ?? 0;
      value = (value << 1) | ((byte >>> (7 - (this.bit & 7))) & 1);
      this.bit++;
    }
    return value;
  }
}

function writeVarint(out, value) {
  if (value < 0) throw new Error(`negative varint ${value}`);
  while (value >= 0x80) {
    out.push((value & 0x7f) | 0x80);
    value >>>= 7;
  }
  out.push(value);
}

function readVarint(bytes, cursor) {
  let value = 0;
  let shift = 0;
  for (;;) {
    const byte = bytes[cursor.index++];
    if (byte === undefined) throw new Error("truncated varint");
    value |= (byte & 0x7f) << shift;
    if ((byte & 0x80) === 0) return value;
    shift += 7;
    if (shift > 35) throw new Error("varint too long");
  }
}

function parseText(text) {
  const records = [];
  let maxWord = 0;
  let maxWordsPerKey = 0;
  for (const rawLine of text.split("\n")) {
    const line = rawLine.trim();
    if (line === "") continue;
    const eq = line.indexOf("=");
    if (eq <= 0) throw new Error(`line without key: ${line.slice(0, 40)}`);
    const key = line.slice(0, eq);
    if (!/^[2-9]+$/.test(key)) throw new Error(`bad key ${key}`);
    const list = line.slice(eq + 1).split("|");
    for (const word of list) {
      if (word === "") throw new Error(`empty word for key ${key}`);
      maxWord = Math.max(maxWord, [...word].length);
    }
    maxWordsPerKey = Math.max(maxWordsPerKey, list.length);
    records.push({ key, words: list });
  }
  // The shipped text sorts keys numerically (by length, then value), while the
  // key table must be sorted bytewise for prefix compression. Sort the records
  // first, then lay the word pool out in that same order so the start offsets
  // stay monotonic.
  records.sort((a, b) => (a.key < b.key ? -1 : a.key > b.key ? 1 : 0));
  const keys = [];
  const words = [];
  for (const record of records) {
    keys.push({ key: record.key, start: words.length, count: record.words.length });
    words.push(...record.words);
  }
  return { keys, words, maxWord, maxWordsPerKey };
}

function buildPool(words, weights, version) {
  const codePoints = new Set();
  for (const word of words) for (const ch of word) codePoints.add(ch.codePointAt(0));
  const sorted = [...codePoints].sort((a, b) => a - b);
  if (sorted.length > 0xffff) throw new Error(`too many distinct characters: ${sorted.length}`);
  const id = new Map(sorted.map((cp, index) => [cp, index]));
  const charBits = Math.max(1, Math.ceil(Math.log2(sorted.length || 1)));
  if (charBits > 16) throw new Error(`character id ${charBits} bits does not fit u16 stream`);

  // v2 uses 3 bits per word (length 1-8); v1 used 2 bits (1-4).
  const lengthBits = version === 1 ? 2 : version === 2 ? 3 : 4;
  const maxLength = 1 << lengthBits; // v1:4, v2:8, v3:16
  let maxLen = 0;
  for (const word of words) maxLen = Math.max(maxLen, [...word].length);
  if (maxLen > maxLength) {
    throw new Error(`word longer than ${maxLength} characters (${maxLen}); length packing needs an update`);
  }

  const lens = new BitWriter();
  const codes = new BitWriter();
  for (const word of words) {
    const chars = [...word];
    const value = chars.length - 1;
    if (value < 0 || value >= 1 << lengthBits) throw new Error(`unexpected word length ${chars.length}`);
    lens.write(value, lengthBits);
    for (const ch of chars) codes.write(id.get(ch.codePointAt(0)), charBits);
  }

  // Code points are stored as u32: the table contains a few rare CJK Ext-B
  // characters outside the BMP (e.g. U+28C47), so u16 would truncate them.
  const header = Buffer.alloc(1 + 2 + sorted.length * 4);
  header[0] = charBits;
  header.writeUInt16LE(sorted.length, 1);
  sorted.forEach((cp, index) => header.writeUInt32LE(cp, 3 + index * 4));
  const parts = [header, lens.finish(), codes.finish()];
  if (weights) {
    const weightBytes = Buffer.alloc(weights.length * 2);
    weights.forEach((weight, index) => weightBytes.writeUInt16LE(weight & 0xffff, index * 2));
    parts.push(weightBytes);
  }
  return Buffer.concat(parts);
}

function encode(model, weights) {
  const keyBytes = [];
  let previousKey = "";
  let previousStart = 0;
  for (const record of model.keys) {
    const key = record.key;
    let common = 0;
    while (
      common < previousKey.length &&
      common < key.length &&
      previousKey[common] === key[common]
    ) {
      common++;
    }
    const suffix = key.slice(common);
    if (common > 0xff || suffix.length > 0xff) throw new Error(`key too long: ${key}`);
    keyBytes.push(common, suffix.length);
    const nibbles = [];
    for (let i = 0; i < suffix.length; i += 2) {
      const high = suffix.charCodeAt(i) - 0x30;
      const low = i + 1 < suffix.length ? suffix.charCodeAt(i + 1) - 0x30 : 0x0f;
      nibbles.push((high << 4) | low);
    }
    keyBytes.push(...nibbles);
    writeVarint(keyBytes, record.start - previousStart);
    keyBytes.push(record.count);
    previousKey = key;
    previousStart = record.start;
  }

  const keyRaw = Buffer.from(keyBytes);
  const poolRaw = buildPool(model.words, weights, VERSION);
  const keyStored = pickSmaller(keyRaw);
  const poolStored = pickSmaller(poolRaw);
  const flags =
    (keyStored.deflated ? FLAG_KEYS_DEFLATED : 0) |
    (poolStored.deflated ? FLAG_POOL_DEFLATED : 0) |
    (weights ? FLAG_HAS_WEIGHTS : 0);

  const header = Buffer.alloc(HEADER_SIZE);
  header.write(MAGIC, 0, "ascii");
  header.writeUInt16LE(VERSION, 4);
  header.writeUInt16LE(flags, 6);
  header.writeUInt32LE(model.keys.length, 8);
  header.writeUInt32LE(model.words.length, 12);
  header.writeUInt32LE(keyStored.bytes.length, 16);
  header.writeUInt32LE(poolStored.bytes.length, 20);
  header.writeUInt32LE(keyRaw.length, 24);
  header.writeUInt32LE(poolRaw.length, 28);
  return Buffer.concat([header, keyStored.bytes, poolStored.bytes]);
}

function pickSmaller(raw) {
  const deflated = deflateRawSync(raw, { level: 9 });
  return deflated.length < raw.length
    ? { bytes: deflated, deflated: true }
    : { bytes: raw, deflated: false };
}

function decode(buffer) {
  if (buffer.length < HEADER_SIZE) throw new Error("file shorter than header");
  if (buffer.toString("ascii", 0, 4) !== MAGIC) throw new Error("bad magic");
  const version = buffer.readUInt16LE(4);
  if (version < 1 || version > VERSION) throw new Error(`unsupported version ${version}`);
  const flags = buffer.readUInt16LE(6);
  const keyCount = buffer.readUInt32LE(8);
  const wordCount = buffer.readUInt32LE(12);
  const keyStoredBytes = buffer.readUInt32LE(16);
  const poolStoredBytes = buffer.readUInt32LE(20);
  const keyRaw = inflateSection(
    buffer.subarray(HEADER_SIZE, HEADER_SIZE + keyStoredBytes),
    (flags & FLAG_KEYS_DEFLATED) !== 0,
  );
  const poolRaw = inflateSection(
    buffer.subarray(HEADER_SIZE + keyStoredBytes, HEADER_SIZE + keyStoredBytes + poolStoredBytes),
    (flags & FLAG_POOL_DEFLATED) !== 0,
  );

  const keys = [];
  const starts = [];
  const counts = [];
  let cursor = { index: 0 };
  let previousKey = "";
  let previousStart = 0;
  for (let i = 0; i < keyCount; i++) {
    const common = keyRaw[cursor.index++];
    const suffixLen = keyRaw[cursor.index++];
    let suffix = "";
    for (let j = 0; j < suffixLen; j += 2) {
      const byte = keyRaw[cursor.index++];
      suffix += String(byte >> 4);
      if (j + 1 < suffixLen) suffix += String(byte & 0x0f);
    }
    const key = previousKey.slice(0, common) + suffix;
    const start = previousStart + readVarint(keyRaw, cursor);
    const count = keyRaw[cursor.index++];
    keys.push(key);
    starts.push(start);
    counts.push(count);
    previousKey = key;
    previousStart = start;
  }

  const pool = parsePool(poolRaw, wordCount, version, (flags & FLAG_HAS_WEIGHTS) !== 0);
  const words = pool.words;
  const offsets = new Int32Array(keys.length + 1);
  for (let i = 0; i < keys.length; i++) offsets[i] = starts[i];
  offsets[keys.length] = wordCount;
  return { keys, offsets, words, weights: pool.weights, flags };
}

function inflateSection(bytes, deflated) {
  return deflated ? inflateRawSync(bytes) : Buffer.from(bytes);
}

function parsePool(poolRaw, wordCount, version, hasWeights) {
  const charBits = poolRaw[0];
  const charCount = poolRaw.readUInt16LE(1);
  const chars = [];
  for (let i = 0; i < charCount; i++) {
    chars.push(poolRaw.readUInt32LE(3 + i * 4));
  }
  const charBytes = 3 + charCount * 4;
  const lengthBits = version === 1 ? 2 : version === 2 ? 3 : 4;
  const lensBytes = Math.ceil((wordCount * lengthBits) / 8);
  const lengthReader = new BitReader(poolRaw.subarray(charBytes, charBytes + lensBytes));
  const lengths = [];
  for (let i = 0; i < wordCount; i++) lengths.push(lengthReader.read(lengthBits) + 1);
  const totalChars = lengths.reduce((sum, len) => sum + len, 0);
  const codeBytes = Math.ceil((totalChars * charBits) / 8);
  const codeReader = new BitReader(
    poolRaw.subarray(charBytes + lensBytes, charBytes + lensBytes + codeBytes),
  );
  const words = [];
  for (let i = 0; i < wordCount; i++) {
    let word = "";
    for (let j = 0; j < lengths[i]; j++) word += String.fromCodePoint(chars[codeReader.read(charBits)]);
    words.push(word);
  }
  const weights = [];
  if (hasWeights) {
    const weightOffset = charBytes + lensBytes + codeBytes;
    for (let i = 0; i < wordCount; i++) weights.push(poolRaw.readUInt16LE(weightOffset + i * 2));
  }
  return { words, weights };
}

function loadWeights(path, model) {
  const lines = readFileSync(path, "utf8").split(/\r?\n/);
  const map = new Map();
  for (const line of lines) {
    if (!line || line.startsWith("#")) continue;
    const parts = line.split("\t");
    if (parts.length !== 3) throw new Error(`bad weights line: ${line}`);
    map.set(`${parts[0]}\t${parts[1]}`, Number(parts[2]));
  }
  const weights = new Uint16Array(model.words.length);
  let missing = 0;
  for (const record of model.keys) {
    for (let j = 0; j < record.count; j++) {
      const index = record.start + j;
      const value = map.get(`${record.key}\t${model.words[index]}`);
      if (value === undefined) { missing++; continue; }
      weights[index] = value;
    }
  }
  if (missing > 0) throw new Error(`weights missing for ${missing} words`);
  return weights;
}

function parseArgs(argv) {
  const options = { verify: false, json: false };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--in") options.in = argv[++i];
    else if (arg === "--out") options.out = argv[++i];
    else if (arg === "--weights") options.weights = argv[++i];
    else if (arg === "--verify") options.verify = true;
    else if (arg === "--json") options.json = true;
    else throw new Error(`unknown argument ${arg}`);
  }
  if (!options.in || !options.out) throw new Error("--in and --out are required");
  return options;
}

function main() {
  const options = parseArgs(process.argv.slice(2));
  const text = readFileSync(options.in, "utf8");
  const model = parseText(text);
  if (model.maxWordsPerKey > 0xff) throw new Error("more than 255 words for one key");
  const weights = options.weights ? loadWeights(options.weights, model) : null;
  const binary = encode(model, weights);
  writeFileSync(options.out, binary);

  const result = {
    inputBytes: statSync(options.in).size,
    outputBytes: binary.length,
    ratio: Number((binary.length / statSync(options.in).size).toFixed(3)),
    keyCount: model.keys.length,
    wordCount: model.words.length,
    maxWordLength: model.maxWord,
    maxWordsPerKey: model.maxWordsPerKey,
    weightCount: weights ? weights.length : 0,
  };

  if (options.verify) {
    const decoded = decode(readFileSync(options.out));
    if (decoded.keys.length !== model.keys.length) throw new Error("key count mismatch");
    if (decoded.words.length !== model.words.length) throw new Error("word count mismatch");
    for (let i = 0; i < model.keys.length; i++) {
      if (decoded.keys[i] !== model.keys[i].key) throw new Error(`key mismatch at ${i}: ${decoded.keys[i]} != ${model.keys[i].key}`);
      if (decoded.offsets[i] !== model.keys[i].start) throw new Error(`offset mismatch at ${i}`);
    }
    for (let i = 0; i < model.words.length; i++) {
      if (decoded.words[i] !== model.words[i]) throw new Error(`word mismatch at ${i}: ${decoded.words[i]} != ${model.words[i]}`);
      if (weights && decoded.weights[i] !== weights[i]) throw new Error(`weight mismatch at ${i}: ${decoded.weights[i]} != ${weights[i]}`);
    }
    result.verified = true;
  }

  if (options.json) console.log(JSON.stringify(result, null, 2));
  else {
    console.log(
      `t9-all -> ${options.out}: ${(result.inputBytes / 1e6).toFixed(2)} MB -> ` +
        `${(result.outputBytes / 1e6).toFixed(2)} MB (${(result.ratio * 100).toFixed(1)}%), ` +
        `${result.keyCount} keys / ${result.wordCount} words` +
        (result.verified ? ", roundtrip verified" : ""),
    );
  }
}

try {
  main();
} catch (error) {
  console.error(`pack_t9_all: ${error.message}`);
  process.exit(1);
}
