# SPDX-License-Identifier: LGPL-2.1-or-later
"""Local academic evaluation only. Never package CASIA samples or replay logs."""
import random
import struct
import zlib


def writers(archive, number):
    # Official Pot1.1 archives use ZIP local file headers with known sizes.
    # A prefix suffices. Check each member's size, DEFLATE boundary and CRC.
    with archive.open("rb") as stream:
        for _ in range(number):
            marker, _, flags, method, _, _, crc, packed, size, length, extra = struct.unpack(
                "<4s5H3I2H", stream.read(30))
            if marker != b"PK\x03\x04" or method != 8 or flags or max(size, packed) > 8_000_000:
                raise ValueError("Unsupported POT archive")
            name = stream.read(length).decode("ascii")
            stream.read(extra)
            dec = zlib.decompressobj(-15)
            data = dec.decompress(stream.read(packed), size + 1)
            if not dec.eof or dec.unused_data or len(data) != size or zlib.crc32(data) != crc:
                raise ValueError("Incomplete or corrupt POT member")
            if not name.endswith(".pot"):
                raise ValueError("Expected writer POT file")
            yield int(name[:-4]), data


def samples(data):
    offset = 0
    while offset < len(data):
        length, tag, count = struct.unpack_from("<HIH", data, offset)
        end = offset + length
        if length < 12 or length % 4 or end > len(data) or data[end-4:end] != b"\xff"*4:
            raise ValueError("Invalid POT record")
        if 0xb0a1 <= tag <= 0xf7fe:
            glyph = tag.to_bytes(2, "big").decode("gbk")
            strokes, line = [], []
            for x, y in struct.iter_unpack("<hh", data[offset+8:end-4]):
                if (x, y) == (-1, 0):
                    strokes.append(line)
                    line = []
                else:
                    line.append([x, y])
            if line or len(strokes) != count:
                raise ValueError("Unexpected stroke count")
            if strokes and all(strokes) and "\u4e00" <= glyph <= "\u9fff":
                yield glyph, strokes
        offset = end


def traces(archive, split):
    first, start, stop, n = {
        "train": (1001, 0, 16, 120),
        "test": (1241, 0, 16, 120),
        "extra": (1241, 16, 32, 60),
        "rare": (741, 0, 12, 60),
        "check": (1241, 32, 36, 60),
        "check2": (1241, 36, 40, 60),
        "check_rare": (741, 12, 16, 60),
    }[split]
    for i, (writer, data) in enumerate(writers(archive, stop)):
        if writer != first + i:
            raise ValueError("Wrong train/test split or repeated writer")
        if i < start:
            continue
        selected = random.Random(writer).sample(list(samples(data)), n)
        for glyph, strokes in selected:
            yield "casia-" + split, glyph, strokes
