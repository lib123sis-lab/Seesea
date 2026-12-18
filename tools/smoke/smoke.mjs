#!/usr/bin/env node
// SPDX-License-Identifier: LGPL-2.1-or-later
//
// Text-driven device smoke test. It never guesses screen coordinates: every tap is derived
// from `uiautomator dump` bounds for a text/content-desc match. Screenshots are captured for
// every flow; a failed flow sets the exit code but never throws.
//
// Usage:
//   node tools/smoke/smoke.mjs --apk-installed [--serial SERIAL] [--out DIR] [--adb PATH]
//
// Flows:
//   1. open settings search, type 249 with the nine-key IME, commit the top candidate and
//      expect 不好用;
//   2. tap the expand-candidates control, expect at least five candidate rows;
//   3. long-press a key, release, and expect the popup to disappear after ~1.5 s;
//   4. switch to the 26-key layout, tap a letter key, and expect it to commit to the field;
//   5. open the voice entry and expect the IME process to stay alive (no crash dialog).

import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const EXPECTED_WORD = '不好用';
const PACKAGES = ['org.fcitx.fcitx5.android.debug', 'org.fcitx.fcitx5.android'];
const ACTIVITY = '.ui.main.MainActivity';

const args = process.argv.slice(2);
let serial = process.env.ANDROID_SERIAL || '';
let outDir = '';
let adbPath = process.env.ADB || '';
let apkInstalled = false;
for (let i = 0; i < args.length; i++) {
    const arg = args[i];
    if (arg === '--apk-installed') apkInstalled = true;
    else if (arg === '--serial') serial = args[++i] || '';
    else if (arg === '--out') outDir = args[++i] || '';
    else if (arg === '--adb') adbPath = args[++i] || '';
    else if (arg === '-h' || arg === '--help') {
        console.log('node tools/smoke/smoke.mjs --apk-installed [--serial SERIAL] [--out DIR] [--adb PATH]');
        process.exit(0);
    } else {
        console.error(`unknown argument: ${arg}`);
        process.exit(2);
    }
}
if (!apkInstalled) {
    console.error('smoke: this script only checks an installed build; pass --apk-installed');
    process.exit(2);
}

const CANDIDATES = [adbPath, 'adb'].filter(Boolean);
const adb = CANDIDATES.find((candidate) => {
    try {
        if (candidate.includes('/') || candidate.includes('\\')) return existsSync(candidate);
        execFileSync(candidate, ['version'], { stdio: 'ignore', timeout: 5000 });
        return true;
    } catch {
        return false;
    }
});

if (!adb) {
    console.log('SMOKE SKIP: adb not found (set ADB or --adb)');
    process.exit(0);
}

const stamp = new Date().toISOString().replace(/[-:]/g, '').replace('T', '-').slice(0, 15);
outDir = outDir ? resolve(outDir) : join(ROOT, 'docs/development-v058/smoke', stamp);
mkdirSync(outDir, { recursive: true });

const results = [];
let targetSerial = serial;

function adbArgs(extra) {
    const prefix = targetSerial ? ['-s', targetSerial] : [];
    return [...prefix, ...extra];
}

function run(extra, options = {}) {
    try {
        const output = execFileSync(adb, adbArgs(extra), {
            encoding: 'utf8',
            stdio: ['ignore', 'pipe', 'pipe'],
            timeout: options.timeout ?? 30000,
            maxBuffer: 32 * 1024 * 1024,
        });
        return String(output || '').replace(/\r/g, '');
    } catch (error) {
        if (options.ignoreError) return '';
        throw error;
    }
}

function shell(command, options = {}) {
    return run(['shell', command], options);
}

function sleep(ms) {
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
}

function screenshot(name) {
    const file = join(outDir, name);
    try {
        const bytes = execFileSync(adb, adbArgs(['exec-out', 'screencap', '-p']), {
            encoding: 'buffer',
            stdio: ['ignore', 'pipe', 'pipe'],
            timeout: 30000,
            maxBuffer: 64 * 1024 * 1024,
        });
        writeFileSync(file, bytes);
        return file;
    } catch (error) {
        writeFileSync(file, `screenshot failed: ${error.message}`);
        return file;
    }
}

function devices() {
    return run(['devices', '-l'], { ignoreError: true })
        .split('\n')
        .slice(1)
        .map((line) => line.trim())
        .filter((line) => line.split(/\s+/)[1] === 'device')
        .map((line) => line.split(/\s+/)[0]);
}

function dumpNodes() {
    shell('uiautomator dump /sdcard/penguin-smoke.xml', { ignoreError: true });
    const xml = shell('cat /sdcard/penguin-smoke.xml', { ignoreError: true });
    return parseNodes(xml);
}

function parseNodes(xml) {
    const nodes = [];
    const regex = /<node\b([^>]*)\/?>/g;
    let match;
    while ((match = regex.exec(xml)) !== null) {
        const attrs = match[1];
        const attr = (name) => {
            const found = attrs.match(new RegExp(`${name}="([^"]*)"`));
            return found ? decodeXml(found[1]) : '';
        };
        const boundsMatch = attrs.match(/bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/);
        if (!boundsMatch) continue;
        nodes.push({
            text: attr('text'),
            desc: attr('content-desc'),
            cls: attr('class'),
            clickable: attr('clickable') === 'true',
            bounds: {
                x1: Number(boundsMatch[1]),
                y1: Number(boundsMatch[2]),
                x2: Number(boundsMatch[3]),
                y2: Number(boundsMatch[4]),
            },
        });
    }
    return nodes;
}

function decodeXml(value) {
    return value
        .replace(/&quot;/g, '"')
        .replace(/&apos;/g, "'")
        .replace(/&lt;/g, '<')
        .replace(/&gt;/g, '>')
        .replace(/&amp;/g, '&');
}

function center(node) {
    const { x1, y1, x2, y2 } = node.bounds;
    return [Math.round((x1 + x2) / 2), Math.round((y1 + y2) / 2)];
}

function tap(node) {
    const [x, y] = center(node);
    shell(`input tap ${x} ${y}`);
    sleep(600);
}

function find(nodes, pattern, predicate = () => true) {
    return nodes.find((node) => predicate(node) && (pattern.test(node.text) || pattern.test(node.desc)));
}

function record(flow, ok, detail, shot) {
    results.push({ flow, ok, detail, shot });
    console.log(`${ok ? 'PASS' : 'FAIL'} ${flow}: ${detail}${shot ? ` (${shot})` : ''}`);
}

function failEnvironment(message) {
    console.log(`SMOKE SKIP: ${message}`);
    writeReport();
    process.exit(0);
}

function writeReport() {
    const lines = ['# Penguin IME smoke', '', `- time: ${new Date().toISOString()}`, `- adb: ${adb}`, `- out: ${outDir}`];
    for (const result of results) {
        lines.push(`- ${result.ok ? 'PASS' : 'FAIL'} ${result.flow}: ${result.detail}${result.shot ? ` [${result.shot}]` : ''}`);
    }
    writeFileSync(join(outDir, 'report.md'), `${lines.join('\n')}\n`);
    writeFileSync(join(outDir, 'report.json'), JSON.stringify({ results, outDir }, null, 2));
}

// --- environment ---------------------------------------------------------------------------

const attached = devices();
if (!targetSerial) {
    if (attached.length === 0) failEnvironment('no adb device attached');
    targetSerial = attached[0];
}
console.log(`smoke: adb=${adb} serial=${targetSerial} out=${outDir}`);

let pkg = '';
for (const candidate of PACKAGES) {
    if (run(['shell', 'pm', 'path', candidate], { ignoreError: true }).includes('package:')) {
        pkg = candidate;
        break;
    }
}
if (!pkg) {
    record('env', false, 'installed Fcitx package not found (debug/release)');
    writeReport();
    process.exit(1);
}
console.log(`smoke: package=${pkg}`);

shell(`am force-stop ${pkg}`, { ignoreError: true });
run(['shell', 'am', 'start', '-W', '-n', `${pkg}/${pkg}${ACTIVITY}`], { ignoreError: true });
sleep(2500);

// --- flow 1: settings search -> type 249 -> expect 不好用 ---------------------------------

try {
    let nodes = dumpNodes();
    const search = find(nodes, /搜索设置|搜尋設定|Search settings/i, (node) => node.clickable) ||
        find(nodes, /搜索设置|搜尋設定|Search settings/i);
    if (!search) {
        record('1-search-249', false, 'settings search entry not found in uiautomator dump');
    } else {
        tap(search);
        sleep(1000);
        nodes = dumpNodes();
        const field = nodes.find((node) => /EditText/i.test(node.cls)) ||
            find(nodes, /设置名称、功能或关键词|設定名稱、功能或關鍵詞/);
        if (!field) {
            record('1-search-249', false, 'settings search EditText not found');
        } else {
            tap(field);
            sleep(1000);
            if (!shell('dumpsys input_method', { ignoreError: true }).includes('mInputShown=true')) {
                record('1-search-249', false, 'IME not shown after focusing the search field');
            } else {
                shell('input text 249');
                sleep(900);
                shell('input keyevent 62'); // SPACE commits the top candidate
                sleep(900);
                const after = dumpNodes();
                const hit = after.find((node) => node.text.includes(EXPECTED_WORD));
                const shot = screenshot('01-search-249.png');
                record('1-search-249', Boolean(hit),
                    hit ? `candidate committed: ${hit.text}` : `field does not contain ${EXPECTED_WORD}; nine-key layout + T9 corpus required`,
                    shot);
            }
        }
    }
} catch (error) {
    record('1-search-249', false, `exception: ${error.message}`, screenshot('01-search-249-error.png'));
}

// --- flow 2: expand candidates -> at least five rows --------------------------------------

try {
    let nodes = dumpNodes();
    const expand = find(nodes, /展开候选|展開候選|expand candidates/i, (node) => node.clickable) ||
        find(nodes, /展开|expand/i, (node) => node.clickable && /候选|candidate/i.test(`${node.text} ${node.desc}`));
    if (!expand) {
        record('2-expand-candidates', false, 'expand-candidates control not found in uiautomator dump');
    } else {
        tap(expand);
        sleep(1500);
        nodes = dumpNodes();
        const rows = nodes.filter((node) =>
            /TextView/i.test(node.cls) &&
            node.text.trim().length > 0 &&
            node.bounds.y1 > 200 &&
            !/拼音|搜索|取消|确定/.test(node.text));
        const shot = screenshot('02-expanded-candidates.png');
        record('2-expand-candidates', rows.length >= 5, `candidate rows in dump=${rows.length}`, shot);
    }
} catch (error) {
    record('2-expand-candidates', false, `exception: ${error.message}`, screenshot('02-expanded-candidates-error.png'));
}

// --- flow 3: long-press a key -> popup disappears after ~1.5 s ---------------------------

try {
    let nodes = dumpNodes();
    const key = nodes.find((node) => node.clickable && /^[a-z0-9]$/i.test(node.text.trim())) ||
        nodes.find((node) => node.clickable && /^[a-z0-9]{2,4}$/i.test(node.text.trim()));
    if (!key) {
        record('3-longpress-key', false, 'no single-character key node found in uiautomator dump');
    } else {
        const [x, y] = center(key);
        const before = nodes.filter((node) => node.text === key.text).length;
        shell(`input swipe ${x} ${y} ${x} ${y} 900`);
        sleep(500);
        const duringShot = screenshot('03-longpress-popup.png');
        const during = dumpNodes();
        const popupDuring = during.find((node) => /粘贴|复制|全选|选择输入法|Paste|Copy|Select all/i.test(node.text));
        sleep(1500);
        nodes = dumpNodes();
        const after = nodes.filter((node) => node.text === key.text).length;
        const menu = nodes.find((node) => /粘贴|复制|全选|选择输入法|Paste|Copy|Select all/i.test(node.text));
        const shot = screenshot('03-longpress-after.png');
        const ok = after === before && !menu;
        record('3-longpress-key', ok,
            `key=${key.text} duringPopup=${Boolean(popupDuring)} before=${before} after=${after}` +
            `${menu ? ` residue=${menu.text}` : ''}`, shot);
        if (duringShot) {
            console.log(`  popup snapshot: ${duringShot}`);
        }
    }
} catch (error) {
    record('3-longpress-key', false, `exception: ${error.message}`, screenshot('03-longpress-key-error.png'));
}

// --- flow 4: 26-key layout, tap a letter -> text reaches the field -----------------------

try {
    let nodes = dumpNodes();
    let qKey = nodes.find((node) => node.clickable && node.text.trim().toLowerCase() === 'q');
    // Nine-key shows ABC/DEF; cycle the layout/language key until a real QWERTY is visible.
    for (let attempt = 0; !qKey && attempt < 3; attempt++) {
        const switchNode = nodes.find((node) =>
            node.clickable && /语言|語言|中\/英|ABC|拼音|globe|language|switch/i.test(`${node.text} ${node.desc}`));
        if (!switchNode) break;
        tap(switchNode);
        sleep(900);
        nodes = dumpNodes();
        qKey = nodes.find((node) => node.clickable && node.text.trim().toLowerCase() === 'q');
    }
    if (!qKey) {
        record('4-tap-26key', false, '26-key letter q not found (layout switch failed)');
    } else {
        tap(qKey);
        sleep(500);
        shell('input keyevent 62'); // space: commit the raw letter when no candidate is chosen
        sleep(700);
        const after = dumpNodes();
        const field = after.find((node) => /EditText/i.test(node.cls));
        const text = field ? field.text : '';
        const shot = screenshot('04-26key-tap.png');
        record('4-tap-26key', /q/i.test(text), `field="${text.slice(0, 40)}"`, shot);
    }
} catch (error) {
    record('4-tap-26key', false, `exception: ${error.message}`, screenshot('04-26key-tap-error.png'));
}

// --- flow 5: voice entry -> IME process alive, no crash dialog ----------------------------

try {
    const nodes = dumpNodes();
    const voice = nodes.find((node) =>
        node.clickable && /语音|語音|voice|mic|麦克风|麥克風/i.test(`${node.text} ${node.desc}`));
    if (!voice) {
        record('5-voice-entry', false, 'voice entry not found in uiautomator dump');
    } else {
        tap(voice);
        sleep(1500);
        const pid = shell(`pidof ${pkg}`, { ignoreError: true }).trim();
        const windows = shell('dumpsys window windows', { ignoreError: true });
        const crash = /应用无响应|已停止|keeps stopping|has stopped|Application Not Responding/i.test(windows);
        const shot = screenshot('05-voice-entry.png');
        record('5-voice-entry', pid.length > 0 && !crash,
            `pid=${pid || 'missing'} crashDialog=${crash}`, shot);
        shell('input keyevent 4'); // leave the voice UI for the next run
        sleep(400);
    }
} catch (error) {
    record('5-voice-entry', false, `exception: ${error.message}`, screenshot('05-voice-entry-error.png'));
}

writeReport();
const failed = results.filter((result) => !result.ok).length;
console.log(`smoke: ${results.length - failed}/${results.length} passed; report=${join(outDir, 'report.md')}`);
process.exit(failed === 0 ? 0 : 1);
