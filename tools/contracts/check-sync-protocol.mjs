#!/usr/bin/env node
// PAT-4: cross-check the clipboard sync wire contract between Android, the
// Windows desktop peer and the protocol document. This does not test sockets;
// it pins the byte-level constants and version gates that both ends rely on.
//
// Usage: node tools/contracts/check-sync-protocol.mjs [--json]
// Exit codes: 0 = ok, 1 = contract violation, 2 = missing input.

import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const ROOT = path.resolve(HERE, '..', '..')
const JSON_OUT = process.argv.includes('--json')

const ANDROID_CIPHER = 'app/src/main/java/org/fcitx/fcitx5/android/data/clipboard/sync/ClipboardCipher.java'
const ANDROID_RELAY = 'app/src/main/java/org/fcitx/fcitx5/android/data/clipboard/sync/RelayEnvelope.java'
const ANDROID_CAPS = 'app/src/main/java/org/fcitx/fcitx5/android/data/clipboard/sync/LinkProfile.java'
const ANDROID_FILE = 'app/src/main/java/org/fcitx/fcitx5/android/data/clipboard/sync/FileTransferWire.java'
const ANDROID_PAIRING = 'app/src/main/java/org/fcitx/fcitx5/android/data/clipboard/sync/PairingShare.kt'
const ANDROID_ATTEMPT = 'app/src/main/java/org/fcitx/fcitx5/android/data/clipboard/sync/PairingAttempt.kt'
const ANDROID_TEST = 'app/src/test/java/org/fcitx/fcitx5/android/data/clipboard/sync/LinkTransferProtocolTest.kt'
const WIN_PROTOCOL = 'desktop/clipboard-sync/src/Protocol.cs'
const WIN_FILE = 'desktop/clipboard-sync/src/FileTransfer.cs'
const WIN_SYNC = 'desktop/clipboard-sync/src/SyncNode.cs'
const DOC = 'docs/development-v058/multi-device-link-20261107/CROSS_DEVICE_PROTOCOL_20261114.md'

const FRAME_TYPES = [
  [1, 'TEXT', 'Text'],
  [2, 'ACK', 'Ack'],
  [3, 'PAIR', 'Pair'],
  [4, 'PAIRED', 'Paired'],
  [5, 'IMAGE', 'Image'],
  [6, 'RELAY', 'Relay'],
  [7, 'CAPABILITIES', 'Capabilities'],
  [8, 'DEVICE_INFO', 'DeviceInfo'],
  [9, 'FILE_OFFER', 'FileOffer'],
  [10, 'FILE_CHUNK', 'FileChunk'],
  [11, 'FILE_END', 'FileEnd'],
  [12, 'FILE_STATUS', 'FileStatus'],
  [13, 'FILE_ACK', 'FileAck'],
  [14, 'CAPS', 'Caps']
]

const failures = []
const stats = { frameTypes: 0, constants: 0, crossChecks: 0 }

function fail(message) {
  failures.push(message)
}

function ok(condition, message) {
  if (!condition) fail(message)
}

function read(relative) {
  const absolute = path.join(ROOT, relative)
  if (!fs.existsSync(absolute)) {
    fail(`missing file: ${relative}`)
    return null
  }
  return fs.readFileSync(absolute, 'utf8')
}

function toInt(text) {
  return Number(text.replaceAll('_', ''))
}

function intConstant(source, label, name, expected) {
  const pattern = new RegExp(`\\b${name}\\s*=\\s*([0-9_]+)[fFlL]?`)
  const match = source.match(pattern)
  if (!match) {
    fail(`${label}: ${name} not found`)
    return
  }
  stats.constants += 1
  const actual = toInt(match[1])
  if (actual !== expected) fail(`${label}: ${name} expected ${expected}, got ${actual}`)
  return actual
}

function requireText(source, label, text) {
  if (!source.includes(text)) fail(`${label}: missing ${JSON.stringify(text)}`)
}

const cipher = read(ANDROID_CIPHER)
const relay = read(ANDROID_RELAY)
const caps = read(ANDROID_CAPS)
const file = read(ANDROID_FILE)
const pairing = read(ANDROID_PAIRING)
const attempt = read(ANDROID_ATTEMPT)
const androidTest = read(ANDROID_TEST)
const winProtocol = read(WIN_PROTOCOL)
const winFile = read(WIN_FILE)
const winSync = read(WIN_SYNC)
const doc = read(DOC)

// 1. Frame type numbering must be identical on both ends.
function androidFrameTypes(source) {
  const result = new Map()
  const known = new Set(FRAME_TYPES.map(item => item[1]))
  for (const statement of source.matchAll(/public static final int ([^;]+);/g)) {
    for (const match of statement[1].matchAll(/\b([A-Z_]+)\s*=\s*(\d+)/g)) {
      if (known.has(match[1])) result.set(match[1], Number(match[2]))
    }
  }
  return result
}

function windowsFrameTypes(source) {
  const result = new Map()
  const start = source.indexOf('public const int Text=')
  const end = start >= 0 ? source.indexOf(';', start) : -1
  if (start < 0 || end < 0) return result
  for (const match of source.slice(start, end).matchAll(/\b([A-Z]\w*)\s*=\s*(\d+)/g)) {
    result.set(match[1], Number(match[2]))
  }
  return result
}

if (cipher !== null) {
  const actual = androidFrameTypes(cipher)
  for (const [number, androidName] of FRAME_TYPES) {
    stats.frameTypes += 1
    if (actual.get(androidName) !== number) {
      fail(`ClipboardCipher.java: ${androidName} expected ${number}, got ${actual.get(androidName)}`)
    }
  }
  const known = new Set(FRAME_TYPES.map(item => item[1]))
  for (const name of actual.keys()) {
    if (!known.has(name)) fail(`ClipboardCipher.java: unexpected frame constant ${name}`)
  }
}

if (winProtocol !== null) {
  const actual = windowsFrameTypes(winProtocol)
  for (const [number, , windowsName] of FRAME_TYPES) {
    if (actual.get(windowsName) !== number) {
      fail(`Protocol.cs: ${windowsName} expected ${number}, got ${actual.get(windowsName)}`)
    }
  }
  if (actual.size !== FRAME_TYPES.length) {
    fail(`Protocol.cs: expected ${FRAME_TYPES.length} frame types, parsed ${actual.size}`)
  }
}

// 2. Clipboard envelope.
if (cipher !== null) {
  intConstant(cipher, 'ClipboardCipher.java', 'MAX_TEXT', 65536)
  intConstant(cipher, 'ClipboardCipher.java', 'HEADER_BYTES', 90)
  requireText(cipher, 'ClipboardCipher.java', 'MAGIC = "FCITXCLIP1".getBytes')
  requireText(cipher, 'ClipboardCipher.java', 'HEADER_BYTES + 12 + 4 + 5 + MAX_BODY + 16')
  requireText(cipher, 'ClipboardCipher.java', 'LinkProfile.parse')
  requireText(cipher, 'ClipboardCipher.java', 'RelayEnvelope.isCapability')
  requireText(cipher, 'ClipboardCipher.java', 'RelayEnvelope.open')
  requireText(cipher, 'ClipboardCipher.java', 'FileTransferWire.validate')
  requireText(cipher, 'ClipboardCipher.java', 'Unsupported protocol')
}
if (winProtocol !== null) {
  const clipboardConstants = winProtocol.slice(winProtocol.indexOf('public const int MaxText'))
  intConstant(clipboardConstants, 'Protocol.cs', 'MaxText', 65536)
  intConstant(clipboardConstants, 'Protocol.cs', 'HeaderBytes', 90)
  // MaxFrame is an expression (MaxBody+127), not a literal.
  requireText(winProtocol, 'Protocol.cs', 'MaxFrame=MaxBody+127')
  requireText(winProtocol, 'Protocol.cs', 'GetBytes("FCITXCLIP1")')
  requireText(winProtocol, 'Protocol.cs', 'CopyTo(header,10)')
  requireText(winProtocol, 'Protocol.cs', 'CopyTo(header,46)')
  requireText(winProtocol, 'Protocol.cs', 'WriteInt64BigEndian(header.AsSpan(82),sequence)')
}
ok(90 + 12 + 4 + 5 + 16 === 127, 'clipboard header budget must equal the Windows +127 shorthand')

// 3. Relay envelope.
if (relay !== null) {
  intConstant(relay, 'RelayEnvelope.java', 'HEADER_BYTES', 89)
  intConstant(relay, 'RelayEnvelope.java', 'MAX_HOPS', 8)
  requireText(relay, 'RelayEnvelope.java', 'MAGIC="FCITXRELAY1"')
  requireText(relay, 'RelayEnvelope.java', 'CAPABILITY="PENGUIN-HUB1"')
  ok(11 + 36 + 36 + 1 + 1 + 4 === 89, 'relay header layout must sum to 89 bytes')
}
if (winProtocol !== null) {
  intConstant(winProtocol, 'Protocol.cs', 'MaxHops', 8)
  requireText(winProtocol, 'Protocol.cs', 'GetBytes("FCITXRELAY1")')
  requireText(winProtocol, 'Protocol.cs', 'GetBytes("PENGUIN-HUB1")')
  requireText(winProtocol, 'Protocol.cs', 'HeaderBytes=89,MaxHops=8')
}

// 4. Capability / LinkProfile v2.
if (caps !== null) {
  intConstant(caps, 'LinkProfile.java', 'VERSION', 2)
  intConstant(caps, 'LinkProfile.java', 'FIXED_BYTES', 21)
  intConstant(caps, 'LinkProfile.java', 'MAX_WINDOW', 8)
  intConstant(caps, 'LinkProfile.java', 'DEFAULT_WINDOW', 8)
  intConstant(caps, 'LinkProfile.java', 'MAX_NAME_BYTES', 128)
  intConstant(caps, 'LinkProfile.java', 'MAX_RATE_KBPS', 10_000_000)
  for (const [name, expected] of [['FEATURE_WINDOW', 1], ['FEATURE_RATE', 2], ['FEATURE_WEBP', 4], ['FEATURE_THUMBNAIL', 8], ['FEATURE_RESUME', 16]]) {
    intConstant(caps, 'LinkProfile.java', name, expected)
  }
  requireText(caps, 'LinkProfile.java', 'ALL_FEATURES = FEATURE_WINDOW | FEATURE_RATE | FEATURE_WEBP')
  ok(1 + 2 + 4 + 8 + 16 === 31, 'LinkProfile feature bits must cover 0..4 and OR to 31')
  requireText(caps, 'LinkProfile.java', 'Unsupported capability version')
  requireText(caps, 'LinkProfile.java', "put(MAGIC).put((byte) VERSION)")
  requireText(caps, 'LinkProfile.java', '.putShort((short) port)')
  requireText(caps, 'LinkProfile.java', '.putInt(maxChunk).put((byte) window).put((byte) 0)')
  requireText(caps, 'LinkProfile.java', '.putShort((short) encoded.length)')
}
if (winProtocol !== null) {
  intConstant(winProtocol, 'Protocol.cs', 'Version', 2)
  intConstant(winProtocol, 'Protocol.cs', 'FixedBytes', 21)
  intConstant(winProtocol, 'Protocol.cs', 'MaxWindow', 8)
  intConstant(winProtocol, 'Protocol.cs', 'MaxNameBytes', 128)
  requireText(winProtocol, 'Protocol.cs', 'MaxRateKbps=10000000')
  requireText(winProtocol, 'Protocol.cs', 'GetBytes("PLNK")')
  requireText(winProtocol, 'Protocol.cs', 'body[4]=(byte)Version')
  requireText(winProtocol, 'Protocol.cs', 'AsSpan(5)')
  requireText(winProtocol, 'Protocol.cs', 'AsSpan(7)')
  requireText(winProtocol, 'Protocol.cs', 'AsSpan(9)')
  requireText(winProtocol, 'Protocol.cs', 'body[13]=(byte)Window;body[14]=0')
  requireText(winProtocol, 'Protocol.cs', 'AsSpan(15)')
  requireText(winProtocol, 'Protocol.cs', 'AsSpan(19)')
}
ok(4 + 1 + 2 + 2 + 4 + 1 + 1 + 4 + 2 === 21, 'link profile fixed layout must sum to 21 bytes')

// 5. File transfer envelope.
if (file !== null) {
  intConstant(file, 'FileTransferWire.java', 'VERSION', 1)
  intConstant(file, 'FileTransferWire.java', 'PREFIX_BYTES', 12)
  requireText(file, 'FileTransferWire.java', 'CHUNK_SIZE = 4 * 1024 * 1024')
  requireText(file, 'FileTransferWire.java', 'LEGACY_CHUNK_SIZE = 1024 * 1024')
  intConstant(file, 'FileTransferWire.java', 'MAX_NAME_BYTES', 255)
  intConstant(file, 'FileTransferWire.java', 'ACK_BYTES', 16)
  intConstant(file, 'FileTransferWire.java', 'MAX_CONTROL_BODY', 4096)
  requireText(file, 'FileTransferWire.java', "'F', 'C', 'I', 'T', 'X', 'F', 'I', 'L', 'E', '1', 0")
  requireText(file, 'FileTransferWire.java', 'STATUS_OK')
  requireText(file, 'FileTransferWire.java', 'STATUS_DONE')
  requireText(file, 'FileTransferWire.java', 'STATUS_REJECT')
}
if (winFile !== null) {
  intConstant(winFile, 'FileTransfer.cs', 'Version', 1)
  intConstant(winFile, 'FileTransfer.cs', 'PrefixBytes', 12)
  requireText(winFile, 'FileTransfer.cs', 'ChunkSize=4*1024*1024')
  requireText(winFile, 'FileTransfer.cs', 'LegacyChunkSize=1024*1024')
  intConstant(winFile, 'FileTransfer.cs', 'MaxNameBytes', 255)
  intConstant(winFile, 'FileTransfer.cs', 'AckBytes', 16)
  intConstant(winFile, 'FileTransfer.cs', 'MaxControlBody', 4096)
  requireText(winFile, 'FileTransfer.cs', 'MaxFileSize=2L*1024*1024*1024')
  requireText(winFile, 'FileTransfer.cs', '"FCITXFILE1\\0"')
  requireText(winFile, 'FileTransfer.cs', 'StatusOk=0')
  requireText(winFile, 'FileTransfer.cs', 'StatusDone=1')
  requireText(winFile, 'FileTransfer.cs', 'StatusReject=2')
}

// 6. Pairing card.
if (pairing !== null) {
  intConstant(pairing, 'PairingShare.kt', 'MAX_TEXT', 350)
  intConstant(pairing, 'PairingShare.kt', 'MAX_ADDRESSES', 8)
  requireText(pairing, 'PairingShare.kt', '"FCITXLAN1"')
  requireText(pairing, 'PairingShare.kt', 'FCITXPAIR1:')
  requireText(pairing, 'PairingShare.kt', '"CODE"')
  requireText(pairing, 'PairingShare.kt', '"BT"')
}
if (winSync !== null) {
  requireText(winSync, 'SyncNode.cs', 'MaxConnectionInfoLength=512')
  requireText(winSync, 'SyncNode.cs', '"FCITXLAN1"')
  requireText(winSync, 'SyncNode.cs', 'FCITXPAIR1:')
  requireText(winSync, 'SyncNode.cs', '4..6')
}
ok(350 <= 512, 'Android pairing card limit must fit the Windows 512-byte connection-info limit')

// 7. Version-rejection paths stay wired.
if (attempt !== null) {
  requireText(attempt, 'PairingAttempt.kt', 'capability version')
  requireText(attempt, 'PairingAttempt.kt', 'protocol version')
  requireText(attempt, 'PairingAttempt.kt', 'unsupported version')
}
if (androidTest !== null) {
  requireText(androidTest, 'LinkTransferProtocolTest.kt', 'capsRejectsUnknownVersionOrMagic')
  requireText(androidTest, 'LinkTransferProtocolTest.kt', 'legacy')
}
if (doc !== null) {
  for (const text of ['FCITXCLIP1', 'FCITXFILE1', 'FCITXLAN1', 'FILE_OFFER']) {
    requireText(doc, 'CROSS_DEVICE_PROTOCOL_20261114.md', text)
  }
}

// 8. Cross-end numeric equality (beyond the per-file literals).
const numbers = (source, pattern) => {
  const match = source?.match(pattern)
  return match ? toInt(match[1]) : null
}
const androidMaxText = numbers(cipher, /MAX_TEXT\s*=\s*([0-9_]+)/)
const windowsMaxText = numbers(winProtocol, /MaxText\s*=\s*([0-9_]+)/)
if (androidMaxText !== null && windowsMaxText !== null) {
  stats.crossChecks += 1
  ok(androidMaxText === windowsMaxText, `MAX_TEXT mismatch: Android ${androidMaxText}, Windows ${windowsMaxText}`)
}
const androidHeader = numbers(cipher, /HEADER_BYTES\s*=\s*([0-9_]+)/)
const windowsHeader = numbers(winProtocol, /MaxText=65536[^;]*HeaderBytes\s*=\s*([0-9_]+)/)
if (androidHeader !== null && windowsHeader !== null) {
  stats.crossChecks += 1
  ok(androidHeader === windowsHeader, `clipboard header mismatch: ${androidHeader} vs ${windowsHeader}`)
}
const androidChunk = numbers(file, /CHUNK_SIZE\s*=\s*([0-9_]+)/)
const windowsChunk = numbers(winFile, /ChunkSize\s*=\s*([0-9_]+)/)
if (androidChunk !== null && windowsChunk !== null) {
  stats.crossChecks += 1
  ok(androidChunk === windowsChunk, `file chunk mismatch: ${androidChunk} vs ${windowsChunk}`)
}

const result = {
  ok: failures.length === 0,
  stats,
  failures
}

if (JSON_OUT) {
  console.log(JSON.stringify(result, null, 2))
} else if (failures.length === 0) {
  console.log(
    `OK: ${stats.frameTypes} frame types aligned, ${stats.constants} constants pinned, ` +
    `${stats.crossChecks} cross-end checks; LinkProfile v2 / FileTransfer v1 / FCITXLAN1 pairing`
  )
} else {
  for (const message of failures) console.error(`FAIL: ${message}`)
  console.error(`sync protocol contract: ${failures.length} violation(s)`)
}

process.exit(failures.length === 0 ? 0 : 1)
