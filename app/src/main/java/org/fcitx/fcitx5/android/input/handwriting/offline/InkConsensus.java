// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import android.content.res.AssetManager;
import android.content.res.AssetFileDescriptor;
import ai.onnxruntime.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.util.*;
import java.io.*;

/** Worker-local. Evidence may reorder accepted alternatives, never un-reject a trace. */
final class InkConsensus implements AutoCloseable {
    private static final int SIZE=8497;
    private final OrtEnvironment env=OrtEnvironment.getEnvironment();
    private final AssetManager assets;
    private final int[] labels;
    private final float[] bias=new float[SIZE];
    private OrtSession path, image;
    InkConsensus(AssetManager assets) throws IOException {
        this.assets=assets;
        labels=InkCodePoints.of(new String(read("chars.txt"), java.nio.charset.StandardCharsets.UTF_8));
        ByteBuffer.wrap(read("prior.data")).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(bias);
        if(labels.length<SIZE) throw new IOException("Incomplete handwriting alphabet");
    }
    private byte[] read(String name) throws IOException {
        try(DataInputStream f=new DataInputStream(assets.open("handwriting/youmo/"+name))){
            byte[] bytes=new byte[f.available()];
            f.readFully(bytes);
            return bytes;
        }
    }
    // Both callers load fixed, uncompressed APK assets. FileChannel.map uses
    // absolute offsets, including when the asset stream starts inside base.apk.
    // ORT's default CreateSessionFromArray copies the data it needs on return.
    static OrtSession openAsset(AssetManager assets, String path, OrtEnvironment env,
                                OrtSession.SessionOptions options) throws IOException, OrtException {
        try (AssetFileDescriptor fd = assets.openFd(path);
             FileInputStream stream = fd.createInputStream()) {
            long size = fd.getLength();
            if (size <= 0 || size > Integer.MAX_VALUE) throw new IOException("Invalid model length");
            ByteBuffer mapped = stream.getChannel().map(FileChannel.MapMode.READ_ONLY,
                    fd.getStartOffset(), size);
            RecognitionWorker.checkCurrentJob();
            return env.createSession(mapped, options);
        }
    }

    private OrtSession open(String name) throws Exception {
        try(OrtSession.SessionOptions o=new OrtSession.SessionOptions()){
            o.setIntraOpNumThreads(1);
            o.setInterOpNumThreads(1);
            o.addConfigEntry("session.intra_op.allow_spinning","0");
            o.addConfigEntry("session.inter_op.allow_spinning","0");
            o.addConfigEntry("session.load_model_format","ORT");
            return openAsset(assets, "handwriting/youmo/" + name, env, o);
        }
    }
    private float[] infer(OrtSession model,float[] x,long... shape) throws Exception {
        RecognitionWorker.checkCurrentJob();
        try(OnnxTensor t=OnnxTensor.createTensor(env,FloatBuffer.wrap(x),shape);
            OrtSession.Result r=model.run(Collections.singletonMap(model.getInputNames().iterator().next(),t))){
            FloatBuffer data=((OnnxTensor)r.get(0)).getFloatBuffer();
            if(data.remaining()!=SIZE) throw new IOException("Unexpected handwriting output");
            float[] y=new float[SIZE];data.get(y);
            return y;
        }
    }
    String predict(List<float[][]> strokes) throws Exception {
        return inferGlyph(strokes, null, null, null, false, false);
    }

    // Segmentation retries reuse the very same immutable stroke arrays. Cache
    // only this request's raw evidence. Re-score each caller's shortlist and
    // margins independently, including any non-Han competing labels.
    private final InkLineScores lineScores = new InkLineScores();

    // Class membership is fixed by the alphabet, not by the current glyph.
    // On Android Character.isIdeographic may cross into ICU for every label.
    private boolean[] han;

    static boolean[] ideographs(int[] labels) {
        boolean[] result = new boolean[labels.length];
        for (int i = 0; i < labels.length; i++) result[i] = Character.isIdeographic(labels[i]);
        return result;
    }

    void clearLine() { lineScores.clear(); }

    // One short-lived result per segment. An absent vote is a real abstention,
    // not a request to run the two independent networks a second time.
    static final class LineGlyph {
        final List<String> words;
        final String vote;
        LineGlyph(List<String> words, String vote) {
            this.words = words;
            this.vote = vote;
        }

        // A vote requires independent path and image winners, including
        // non-Han competitors, with a fused margin of at least two.
        // A pair has the same independent glyph evidence as a longer short line.
        boolean needsVerification(int length) {
            return words.size() > 1 && (length < 2 || length > InkLineSegments.SHORT_LIMIT
                    || !words.get(0).equals(vote));
        }
    }

    LineGlyph lineGlyph(List<float[][]> strokes, double[] costs, InkLineContext.Pool pool,
                        boolean confirm) throws Exception {
        List<String> words = new ArrayList<>(3);
        String vote = inferGlyph(strokes, words, costs, pool, false, confirm);
        return new LineGlyph(words, vote);
    }

    // Reuse both inferences and their original margins. A missing vote
    // alone is never evidence for a different or lower-ranked glyph.
    String touchingWord(List<float[][]> strokes, int cut,
                         java.util.function.ToDoubleBiFunction<String, String> support,
                         java.util.function.Predicate<String> known) throws Exception {
        if (support == null || cut < 1 || cut >= strokes.size()) return null;
        double[] leftCosts = new double[3], rightCosts = new double[3];
        LineGlyph left = lineGlyph(strokes.subList(0, cut), leftCosts, null, true);
        if (left.words.isEmpty()) return null;
        LineGlyph right = lineGlyph(strokes.subList(cut, strokes.size()), rightCosts, null, true);
        if (left.vote == null && right.vote == null && left.words.size() > 1 && right.words.size() > 1) {
            return InkLineRepair.exclusivePair(left.words, leftCosts[1], right.words, rightCosts[1], support, known);
        }
        return InkLineRepair.touchingWord(left.words, left.vote, right.words, right.vote, support, known);
    }

    List<String> lineChoices(List<float[][]> strokes, double[] costs, InkLineContext.Pool pool) throws Exception {
        List<String> choices=new ArrayList<>(3);
        inferGlyph(strokes, choices, costs, pool, false, false);
        return choices;
    }

    InkWideGlyph.View wideView(List<float[][]> strokes) throws Exception {
        List<String> choices = new ArrayList<>(3);
        double[] margins = new double[3];
        String pathLeader = inferGlyph(strokes, choices, margins, null, true, false);
        return new InkWideGlyph.View(choices, pathLeader, choices.size() == 1 ? 4 : margins[1]);
    }

    // Standalone ink needs runner-ups even when no glyph earns a consensus vote.
    // Reuse the same logits, without changing the margin cutoff for line segmentation.
    LineGlyph standalone(List<float[][]> strokes) throws Exception {
        List<String> choices = new ArrayList<>(3);
        String vote = inferGlyph(strokes, choices, null, null, false, true, true);
        return new LineGlyph(choices, vote);
    }

    private String inferGlyph(List<float[][]> strokes,List<String> choices,double[] costs,
                              InkLineContext.Pool pool, boolean includePath, boolean confirm) throws Exception {
        return inferGlyph(strokes, choices, costs, pool, includePath, confirm, false);
    }

    private String inferGlyph(List<float[][]> strokes,List<String> choices,double[] costs,
                              InkLineContext.Pool pool, boolean includePath, boolean confirm, boolean standalone) throws Exception {
        if (choices != null && han == null) han = ideographs(labels);
        InkLineScores.Scores saved = lineScores.get(strokes);
        if (saved != null) return scoreGlyph(saved.path, saved.image, bias, labels, han, choices, costs, pool,
                includePath, confirm, standalone);
        InkPlanes ink=new InkPlanes(strokes);
        float[] features=ink.path();
        if(path==null) path=open("char_path.ort");
        float[] seq=infer(path,features,1,features.length/7,7);
        RecognitionWorker.checkCurrentJob();
        if(image==null) image=open("char_image.ort");
        float[] raster=infer(image,ink.image(),1,9,64,64);
        if (choices != null || !lineScores.isEmpty()) lineScores.put(strokes, seq, raster);
        return scoreGlyph(seq, raster, bias, labels, han, choices, costs, pool, includePath, confirm, standalone);
    }

    static String scoreGlyph(float[] seq, float[] raster, float[] bias, int[] labels, boolean[] han,
                             List<String> choices, double[] costs, InkLineContext.Pool pool,
                             boolean includePath, boolean confirm) {
        return scoreGlyph(seq, raster, bias, labels, han, choices, costs, pool, includePath, confirm, false);
    }

    private static String scoreGlyph(float[] seq,float[] raster,float[] bias,int[] labels,boolean[] han,
                             List<String> choices, double[] costs, InkLineContext.Pool pool,
                             boolean includePath, boolean confirm, boolean standalone) {
        if(choices!=null){
            double frequentScore = Double.NEGATIVE_INFINITY;
            int frequent = -1;
            double[] best={-1e30,-1e30,-1e30};
            int[] ids={-1,-1,-1};
            for(int j=0;j<seq.length;j++){
                if(!han[j])continue;
                double value=.7*raster[j]+.3*seq[j]+.2*bias[j];
                if(!Double.isFinite(value))return null;
                // A second prior for running text. Never change the original
                // shortlist, individual votes or their confidence margins.
                if (pool != null && value + .4 * bias[j] > frequentScore) {
                    frequentScore = value + .4 * bias[j];
                    frequent = j;
                }
                for(int k=0;k<3;k++)if(value>best[k]){
                    for(int a=2;a>k;a--){best[a]=best[a-1];ids[a]=ids[a-1];}
                    ids[k]=j;best[k]=value;break;
                }
            }
            for(int k=0;k<3 && ids[k]>=0 && (standalone || best[k]>=best[0]-4);k++){
                choices.add(new String(Character.toChars(labels[ids[k]])));
                if(costs!=null)costs[k]=best[0]-best[k];
            }
            if (pool != null && frequent >= 0 && frequent != ids[0]) {
                double raw = .7*raster[frequent] + .3*seq[frequent] + .2*bias[frequent];
                if (best[0] - raw <= 3) pool.frequent = labels[frequent];
            }
            // Reuse both score vectors only for a tightly clustered top three.
            if (pool != null && best[2] >= best[0] - pool.maxDeficit && pool.collect(best[0] - best[1])) {
                for (int j = 0; j < seq.length; j++) {
                    if (j == ids[0] || j == ids[1] || j == ids[2]) continue;
                    double deficit = best[0] - (.7 * raster[j] + .3 * seq[j] + .2 * bias[j]);
                    if (deficit <= pool.maxDeficit && han[j]) pool.offer(labels[j], deficit);
                }
            }
            if (includePath) {
                int first = 0;
                for (int i = 1; i < seq.length; i++) if (seq[i] > seq[first]) first = i;
                return new String(Character.toChars(labels[first]));
            }
            // A non-Han rival can only reduce a Han winner's margin. Skip
            // the full alphabet rescan if the Han runner-up already vetoes it.
            if (!confirm || choices.size() < 2 || best[0] - best[1] < 2) return null;
        }
        // Use all original logits, including non-Han rivals. The displayed
        // shortlist and its margins alone cannot reproduce this decision.
        return choose(seq,raster,bias,labels);
    }
    static String choose(float[] seq,float[] raster,float[] prior,int[] labels){
        int p=0,r=0,leader=0;
        double best=Double.NEGATIVE_INFINITY, second=best;
        // The log-softmax constants cancel in both ordering and margin.
        for(int j=0;j<seq.length;j++){
            if(seq[j]>seq[p])p=j;
            if(raster[j]>raster[r])r=j;
            double value=.7*raster[j]+.3*seq[j]+.2*prior[j];
            if(!Double.isFinite(value)) return null;
            if(value>best){ second=best; best=value; leader=j; }
            else if(value>second)second=value;
        }
        return p==r && p==leader && best-second>=2 && Character.isIdeographic(labels[p])
            ? new String(Character.toChars(labels[p])) : null;
    }
    @Override public void close() throws OrtException {
        try {if(path!=null)path.close();} finally {if(image!=null)image.close();}
    }
}
