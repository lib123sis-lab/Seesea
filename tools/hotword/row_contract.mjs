// SPDX-License-Identifier: GPL-3.0-or-later
export const CATEGORIES = ['地名', '品牌', 'App', '人名', '网络', '文娱', '综合'];
const WEIGHT = /^[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]+)?$/;

export function isValidWord(word) {
    return word.length > 0 && word.length <= 64 && [...word].length <= 32 &&
        !/[\u0000-\u001f\u007f-\u009f]/.test(word);
}

export function isValidPinyin(pinyin) {
    return /^[a-z]{1,60}$/.test(pinyin);
}

/** Parse a single data row of the v1 wire format. */
export function parsePackRow(line) {
    const fields = line.split('\t').map(field => field.trim());
    if (fields.length !== 4) return null;
    const [word, pinyin, rawWeight, category] = fields;
    if (!isValidWord(word) || !isValidPinyin(pinyin) || !WEIGHT.test(rawWeight) || !CATEGORIES.includes(category)) {
        return null;
    }
    const weight = Number(rawWeight);
    if (!Number.isFinite(weight) || weight < 0 || weight > 100) return null;
    return { word, pinyin, weight, category };
}
