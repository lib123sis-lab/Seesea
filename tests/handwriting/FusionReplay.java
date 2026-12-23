// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

/** Host probe. Reads simulated pen traces and the two ORT views, never editor contents. */
public final class FusionReplay {
    private static SingleGlyphDecoder.Result read(DataInputStream in, String[] labels) throws IOException {
        int rows = in.readInt();
        if (rows < 1 || rows > 64) throw new IOException("Invalid frame count");
        byte[] bytes = new byte[rows * labels.length * 4];
        in.readFully(bytes);
        FloatBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        float[][] values = new float[rows][labels.length];
        for (float[] frame : values) buffer.get(frame);
        return SingleGlyphDecoder.decode(values, labels, true);
    }

    public static void main(String[] args) throws Exception {
        Path assets = Path.of("app/src/main/assets/handwriting");
        List<String> labels = new ArrayList<>();
        labels.add("");
        labels.addAll(Files.readAllLines(assets.resolve("characters.txt")));
        labels.add(" ");
        String[] alphabet = labels.toArray(new String[0]);
        ZinniaModel model = new ZinniaModel(Files.newInputStream(assets.resolve("handwriting-zh_CN.model")));
        InkCentroids ink = new InkCentroids(Files.newInputStream(assets.resolve("ink-centroids.bin")));
        Path rasterFile = args.length == 0 ? null : Path.of(args[0]).resolveSibling("ink-raster.bin");
        InkCentroids raster = rasterFile != null && Files.isRegularFile(rasterFile)
            ? new InkCentroids(Files.newInputStream(rasterFile)) : null;
        InkDirections directions = args.length == 0 ? null :
            new InkDirections(Files.newInputStream(Path.of(args[0])), raster);
        HandwritingFusion f = HandwritingFusion.INSTANCE;
        DataInputStream in = new DataInputStream(new BufferedInputStream(System.in));
        for (int count; (count = in.readInt()) > 0; ) {
            List<float[][]> strokes = new ArrayList<>();
            for (int j = 0; j < count; j++) {
                float[][] stroke = new float[in.readInt()][2];
                for (float[] point : stroke) {
                    point[0] = in.readFloat();
                    point[1] = in.readFloat();
                }
                strokes.add(stroke);
            }
            float[][][] normalized = InkGeometry.normalize(strokes);
            InkEvidence e = InkEvidence.inspect(normalized);
            boolean multi = InkLayout.analyze(strokes).multi;
            var track = count >= 2 && !e.suspect && e.pathRatio <= count * 1.2 && !multi
                ? model.classify(normalized, 10) : Collections.<ZinniaModel.Match>emptyList();
            var a = read(in, alphabet);
            var b = read(in, alphabet);
            var image = HandwritingDecision.chooseWithSymbols(a,
                HandwritingDecision.needsSecond(a, e) ? b : null, e, true, strokes);
            var extra = !multi && !e.suspect ? ink.rank(strokes, () -> {}) : Collections.<String>emptyList();
            var fused = f.fuse(f.track(track), f.image(image), .55f, .45f, 10);
            var before = f.refine(fused, image, f.connected(strokes), e.suspect);
            var order = f.corroborate(before, f.track(track), f.image(image), extra, e.suspect);
            var additions = extra.stream().map(s -> new HandwritingFusion.Fused(s, 0, 0, 0, 0))
                .collect(Collectors.toList());
            var full = f.supplement(order, additions, HandwritingFusion.Fused::getText);
            var match = directions != null && !multi && !e.suspect && !full.isEmpty()
                ? directions.rank(strokes, () -> {}, extra) : null;
            var words = f.withDirections(full, match, f.image(image)).stream()
                .map(HandwritingFusion.Fused::getText).collect(Collectors.toList());
            System.out.println(String.join("\t", multi ? "multi" : e.suspect ? "suspect" : "single",
                track.stream().map(v -> v.text + ":" + v.score).collect(Collectors.joining(",")),
                f.image(image).stream().map(v -> v.getText() + ":" + v.getProbability()).collect(Collectors.joining(",")),
                String.join("", extra),
                String.join("", f.supplement(before.stream().map(v -> v.getText()).collect(Collectors.toList()), extra, x -> x)),
                String.join("", words)));
        }
    }
}
