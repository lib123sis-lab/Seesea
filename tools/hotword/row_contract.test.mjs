// SPDX-License-Identifier: GPL-3.0-or-later
import assert from 'node:assert/strict';
import test from 'node:test';
import { parsePackRow } from './row_contract.mjs';

test('accepts 32 supplementary characters and 60 lowercase pinyin letters', () => {
    const word = '𠀀'.repeat(32);
    const pinyin = 'a'.repeat(60);
    assert.deepEqual(parsePackRow(`${word}\t${pinyin}\t1.2\t综合`),
        { word, pinyin, weight: 1.2, category: '综合' });
});

test('rejects a row outside the shared field limits or with malformed syntax', () => {
    for (const line of [
        `${'𠀀'.repeat(33)}\ta\t1.2\t综合`,
        `词\t${'a'.repeat(61)}\t1.2\t综合`,
        '词\tCi\t1.2\t综合',
        '词\tci\t100.0000001\t综合',
        '词\tci\t1f\t综合',
        '词\tci\t0x01\t综合',
        '词\tci\t1.2\t未知',
        '词\tci\t1.2',
        '测试\u0000词\tceshici\t1.2\t综合',
    ]) {
        assert.equal(parsePackRow(line), null, line);
    }
});

test('retains the runtime weight range for user packages', () => {
    assert.equal(parsePackRow('词\tci\t0\t综合').weight, 0);
    assert.equal(parsePackRow('词\tci\t1e2\t综合').weight, 100);
});
