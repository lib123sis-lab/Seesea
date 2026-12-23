// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.io.*;
import java.nio.*;
import java.nio.charset.Charset;
import java.util.*;
import java.util.zip.*;

/** Local research pipe. Reuse the Android feature extractor for each independent POT member. */
public final class PotFeatures {
    public static void main(String[] args) throws Exception {
        var extract = InkDirections.class.getDeclaredMethod("features", List.class);
        extract.setAccessible(true);
        var gbk = Charset.forName("GBK");
        var stdout = new BufferedOutputStream(System.out, 1024*1024);
        var result = ByteBuffer.allocate(6000 * 649 * 4).order(ByteOrder.LITTLE_ENDIAN);
        Set<Integer> ids = new HashSet<>();
        try (ZipFile zip = new ZipFile(args[0])) {
            for (var entries = zip.entries(); entries.hasMoreElements();) {
                var e = entries.nextElement();
                if (e.isDirectory()) continue;
                if (!e.getName().matches("[0-9]+\\.pot") || e.getSize() > 8_000_000)
                    throw new IOException("Invalid archive entry");
                int id = Integer.parseInt(e.getName().split("\\.")[0]);
                if (!ids.add(id)) throw new IOException("Duplicate writer");
                byte[] bytes;
                try (var input = zip.getInputStream(e)) { bytes = input.readAllBytes(); }
                CRC32 crc = new CRC32();
                crc.update(bytes);
                if (crc.getValue() != e.getCrc()) throw new IOException("Bad POT member");
                var in = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
                result.clear();
                while (in.hasRemaining()) {
                    int end = in.position() + Short.toUnsignedInt(in.getShort());
                    int tag = in.getInt();
                    int n = Short.toUnsignedInt(in.getShort());
                    if (end < in.position()+4 || end > in.limit() || in.getInt(end-4)!=-1)
                        throw new IOException("Invalid POT record");
                    if (tag < 0xb0a1 || tag > 0xf7fe) { in.position(end); continue; }
                    var label = new String(new byte[]{(byte)(tag>>8),(byte)tag}, gbk);
                    if (label.length()!=1 || label.charAt(0)<'一' || label.charAt(0)>0x9fff) {
                        in.position(end); continue;
                    }
                    List<float[][]> strokes = new ArrayList<>();
                    var points = new ArrayList<float[]>();
                    while (in.position() < end-4) {
                        short x=in.getShort(), y=in.getShort();
                        if (x==-1 && y==0) {
                            strokes.add(points.toArray(new float[0][]));
                            points.clear();
                        } else points.add(new float[]{x,y});
                    }
                    in.getInt();
                    if (!points.isEmpty() || n!=strokes.size() || end!=in.position())
                        throw new IOException("Bad stroke count");
                    float[] bins=(float[])extract.invoke(null, strokes);
                    if (bins==null) continue;
                    result.putInt(label.charAt(0));
                    for (float bin:bins) result.putFloat(bin);
                }
                stdout.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(id).putInt(result.position()).array());
                stdout.write(result.array(),0,result.position());
            }
        }
        stdout.flush();
    }
}
