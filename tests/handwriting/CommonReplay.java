// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import android.content.res.AssetManager;
import android.graphics.*;
import java.io.*;
import java.util.*;

/** Android shell probe. Receives local test ink through stdin and emits counts only. */
public final class CommonReplay {
    private static String readText(DataInputStream in) throws IOException {
        byte[] bytes = new byte[in.readUnsignedShort()];
        in.readFully(bytes);
        return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        AssetManager assets = AssetManager.class.getConstructor().newInstance();
        int id = (int)AssetManager.class.getMethod("addAssetPath", String.class).invoke(assets, args[0]);
        if (id == 0) throw new IOException("Asset path unavailable");
        DataInputStream in = new DataInputStream(new BufferedInputStream(System.in));
        Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        pen.setColor(Color.BLACK);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(9);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        Bitmap bitmap = Bitmap.createBitmap(192,192,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        for (int batch = 0; batch < 3; batch++) {
            int n = in.readInt(), old = 0, hits = 0, five = 0, improved = 0, lost = 0;
            long start = System.nanoTime();
            try (HandwrittenModel model = new HandwrittenModel(assets)) {
                bitmap.eraseColor(Color.WHITE);
                if (model.predict(bitmap) != null) throw new AssertionError("empty");
                for (int trial = 0; trial < n; trial++) {
                    String gold = readText(in), words = readText(in);
                    List<String> base = new ArrayList<>();
                    words.codePoints().forEach(cp -> base.add(new String(Character.toChars(cp))));
                    List<float[][]> ink = new ArrayList<>();
                    for (int i = in.readInt(); i > 0; i--) {
                        float[][] stroke = new float[in.readInt()][2];
                        for (float[] point : stroke) {
                            point[0] = in.readFloat();
                            point[1] = in.readFloat();
                        }
                        ink.add(stroke);
                    }
                    bitmap.eraseColor(Color.WHITE);
                    for (float[][] stroke : InkGeometry.normalize(ink)) {
                        Path path = new Path();
                        path.moveTo(192*stroke[0][0], 192*stroke[0][1]);
                        for (int k=1; k<stroke.length; k++) path.lineTo(192*stroke[k][0], 192*stroke[k][1]);
                        if (stroke.length==1) canvas.drawPoint(192*stroke[0][0],192*stroke[0][1],pen);
                        else canvas.drawPath(path, pen);
                    }
                    CommonGlyphs common = model.predict(bitmap);
                    List<String> result = common == null ? base : common.merge(base);
                    boolean before = words.startsWith(gold);
                    int index = result.indexOf(gold);
                    if (before) old++;
                    if (index == 0) hits++;
                    if (index >= 0 && index < 5) five++;
                    if (index == 0 && !before) improved++;
                    if (before && index != 0) lost++;
                }
            }
            System.out.println("n="+n+" old="+old+" first="+hits+" five="+five+
                " recovered="+improved+" lost="+lost+" elapsedMs="+(System.nanoTime()-start)/1000000);
        }
    }
}