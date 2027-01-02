// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import static org.fcitx.fcitx5.android.input.handwriting.offline.InkRasterizer.*;
import android.content.Context;
import org.fcitx.fcitx5.android.input.keyboard.CodeTable;
import android.graphics.*;
import ai.onnxruntime.*;
import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import org.fcitx.fcitx5.android.input.handwriting.HandwritingRerank;
import org.fcitx.fcitx5.android.utils.LogTags;
import timber.log.Timber;

/** Bundled variable-width PP-OCRv5 raster model; automatic glyph/line routing. */
public final class NeuralModel implements AutoCloseable {
    private final OrtEnvironment env;
    private final OrtSession session;
    private final String[] alphabet;
    private final android.content.res.AssetManager assets;
    private final android.content.Context context;
    private InkConsensus consensus;
    private boolean consensusUnavailable;
    private ZinniaModel strokeModel;
    private boolean strokeLoadAttempted;
    private long strokeLoadMillis;
    public final long loadMillis;
    private boolean firstRecognition=true;
    public NeuralModel(Context context) throws Exception {
        long started=System.nanoTime();
        this.context=context.getApplicationContext();assets=this.context.getAssets();
        ArrayList<String> labels=new ArrayList<>();labels.add("");
        env=OrtEnvironment.getEnvironment();
        OrtSession created=null;
        try {
            try(BufferedReader r=new BufferedReader(new InputStreamReader(context.getAssets().open("handwriting/characters.txt"),"UTF-8"))) {
                String line;while((line=r.readLine())!=null)labels.add(line);
            }
            labels.add(" ");
            try(OrtSession.SessionOptions options=new OrtSession.SessionOptions()) {
                options.setIntraOpNumThreads(1);options.setInterOpNumThreads(1);
                options.addConfigEntry("session.intra_op.allow_spinning","0");
                options.addConfigEntry("session.inter_op.allow_spinning","0");
                options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR);
                created=InkConsensus.openAsset(assets, "handwriting/rec.onnx", env, options);
            }
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (Exception|LinkageError failure) {
            Timber.tag(LogTags.HANDWRITING).w(failure, "Raster model unavailable; stroke path stays active");
        }
        alphabet=labels.toArray(new String[0]);
        session=created;
        loadMillis=millis(started);
    }
    public static final class Recognition {
        public final SingleGlyphDecoder.Result decoded;
        public final List<HandwritingDecision.Candidate> candidates,uncertainCandidates;
        public final int views;
        public final boolean suspectTrace;
        public final long loadMillis,preprocessMillis,inferenceMillis,decodeMillis;
        Recognition(SingleGlyphDecoder.Result decoded,List<HandwritingDecision.Candidate> candidates,List<HandwritingDecision.Candidate> uncertainCandidates,int views,boolean suspectTrace,
                long loadMillis,long preprocessMillis,long inferenceMillis,long decodeMillis) {
            this.decoded=decoded;this.candidates=candidates;this.uncertainCandidates=uncertainCandidates;this.views=views;this.suspectTrace=suspectTrace;this.loadMillis=loadMillis;
            this.preprocessMillis=preprocessMillis;this.inferenceMillis=inferenceMillis;this.decodeMillis=decodeMillis;
        }
        public long processingMillis(){return preprocessMillis+inferenceMillis+decodeMillis;}
    }
    /** Result of the two-path pass: stroke candidates are ready before the raster pass finishes. */
    private HandwrittenModel commonModel;
    private boolean commonChecked;

    private void loadCommon() {
        if (commonChecked) return;
        commonChecked = true;
        try {
            commonModel = new HandwrittenModel(assets);
        } catch (Exception | LinkageError unavailable) {
            Timber.tag(LogTags.HANDWRITING).w(unavailable, "Handwritten unavailable, keeping extended recognizer");
        }
    }

    private CommonGlyphs predictCommon(List<float[][]> strokes) {
        loadCommon();
        if (commonModel == null) return null;
        Bitmap ink = null;
        try {
            ink = drawInk(InkGeometry.normalize(strokes), 1f);
            return commonModel.predict(ink);
        } catch (IllegalArgumentException ignored) {
            return null;
        } catch (RuntimeException | LinkageError failure) {
            Timber.tag(LogTags.HANDWRITING).w(failure, "Handwritten failed, keeping extended recognizer");
            commonModel.close();
            commonModel = null;
            return null;
        } finally {
            if (ink != null) ink.recycle();
        }
    }

    private InkCentroids ink;
    private InkDirections directions;
    private boolean directionsChecked;
    private boolean inkFailed;
    private InkStrokeSearch strokeSearch;
    private boolean searchFailed;

    private InkStrokeSearch strokeSearch() {
        if (strokeSearch == null && !searchFailed) {
            try {
                CodeTable table = CodeTable.sharedStrokes(() -> assets.open("keyboards/stroke.bin"));
                RareGlyphShapes shapes = null;
                try (InputStream input = assets.open("handwriting/rare-shape.bin")) {
                    shapes = new RareGlyphShapes(input);
                } catch (IOException missing) {
                    Timber.tag(LogTags.HANDWRITING).w(missing, "Rare shape data unavailable");
                }
                strokeSearch = new InkStrokeSearch(table::exactStroke, shapes);
            } catch (Exception failure) {
                searchFailed = true;
                Timber.tag(LogTags.HANDWRITING).w(failure, "Stroke dictionary unavailable");
            }
        }
        return strokeSearch;
    }
    public static final class Fused {
        public List<String> additional=Collections.emptyList();
        public List<String> extensions = Collections.emptyList();
        public String shapeMatch;
        public List<String> independent = Collections.emptyList();
        public InkDirections.Match directional;
        public CommonGlyphs common;
        public String corroboratedGlyph, repairedGlyph, narrowPair;
        public List<String> lineWords=Collections.emptyList();
        public List<String> manualPairs=Collections.emptyList();
        public final Recognition image;
        public final List<ZinniaModel.Match> track;
        public final boolean shapeLike, rasterOnlyLeader;
        public final long trackMillis,totalMillis;
        Fused(Recognition image,List<ZinniaModel.Match> track,boolean shapeLike,long trackMillis,long totalMillis,boolean rasterOnlyLeader) {
            this.rasterOnlyLeader=rasterOnlyLeader;
            this.image=image;this.track=track;this.shapeLike=shapeLike;this.trackMillis=trackMillis;this.totalMillis=totalMillis;
        }
    }
    /**
     * Stroke order first, raster second. [onTrack] runs on the worker thread and must hand its
     * list back to the UI thread; raster failures degrade to stroke candidates instead of failing.
     */
    public Fused recognizeFused(List<float[][]> strokes,boolean chinese,Consumer<List<ZinniaModel.Match>> onTrack) throws Exception {
        return recognizeFused(strokes, chinese, onTrack, null);
    }

    public List<ZinniaModel.Match> previewTrack(List<float[][]> strokes) {
        RecognitionWorker.checkCurrentJob();
        return trackCandidates(strokes, true, false);
    }

    public Fused recognizeFused(List<float[][]> strokes, boolean chinese,
            Consumer<List<ZinniaModel.Match>> onTrack, List<ZinniaModel.Match> preview) throws Exception {
        try {
            return recognizeFused(strokes, chinese, onTrack, preview, null);
        } finally {
            if (consensus != null) consensus.clearLine();
        }
    }

    private Fused recognizeFused(List<float[][]> strokes, boolean chinese,
            Consumer<List<ZinniaModel.Match>> onTrack, List<ZinniaModel.Match> preview, InkConsensus.LineGlyph lineGlyph) throws Exception {
        boolean allowPair = lineGlyph == null;
        RecognitionWorker.checkCurrentJob();
        if(chinese && JoinedTrace.erratic(strokes)){
            if(onTrack!=null)onTrack.accept(Collections.emptyList());
            Recognition rejected=new Recognition(null,Collections.emptyList(),Collections.emptyList(),0,true,0,0,0,0);
            return new Fused(rejected,Collections.emptyList(),false,0,0,false);
        }
        long started=System.nanoTime();
        List<ZinniaModel.Match> track=Collections.emptyList();
        try {
            track=preview!=null ? preview : trackCandidates(strokes,chinese,false);
        } catch(CancellationException cancelled) {
            throw cancelled;
        } catch(RuntimeException|LinkageError failure) {
            Timber.tag(LogTags.HANDWRITING).w(failure,"Stroke candidates unavailable; raster path remains active");
        }
        long trackMillis=millis(started);
        if(onTrack!=null)onTrack.accept(track);
        RecognitionWorker.checkCurrentJob();
        Recognition image=null;boolean shapeLike=false;
        try {
            image=recognize(strokes,chinese,false);
            shapeLike=shapeLike(strokes);
            // Only retry after line recognition. Never let the early stroke callback
            // displace a recognized phrase or publish a guessed prefix for two glyphs.
            if(chinese && strokes.size()==1 && image.candidates.isEmpty() && !image.suspectTrace
                && new InkLayout.Line(strokes).descendingStem()){
                long retry=System.nanoTime();
                ZinniaModel stroke=strokeModel();
                if(stroke!=null)track=singleHan(stroke.classify(InkGeometry.normalize(strokes),3));
                trackMillis+=millis(retry);
            } else if(chinese && track.isEmpty() && !image.suspectTrace && strokes.size()>=2
                && image.candidates.stream().allMatch(c -> c.text.codePointCount(0,c.text.length())==1)){
                RecognitionWorker.checkCurrentJob();
                long retry=System.nanoTime();
                track=trackCandidates(strokes,true,true);
                trackMillis+=millis(retry);
            }
        } catch(CancellationException cancelled) {
            throw cancelled;
        } catch(IllegalArgumentException tooSmall) {
            if(track.isEmpty())throw tooSmall;
            Timber.tag(LogTags.HANDWRITING).w(tooSmall,"Raster rejected the ink; keeping stroke candidates");
        } catch(Exception|LinkageError failure) {
            Timber.tag(LogTags.HANDWRITING).w(failure,"Raster recognition failed; keeping stroke candidates");
        }
        boolean rasterOnlyLeader=false;
        if(chinese && strokeModel!=null && !track.isEmpty() && image!=null && image.candidates.size()==1){
            String glyph=image.candidates.get(0).text;
            rasterOnlyLeader=glyph.length()==1 && !strokeModel.coversBmp(glyph.charAt(0));
        }
        List<String> extra=Collections.emptyList();
        boolean singleTrace = chinese && image != null && !image.suspectTrace
                && image.candidates.stream().allMatch(c -> c.text.codePointCount(0, c.text.length()) == 1);
        InkLayout.Analysis layout = singleTrace ? InkLayout.analyze(strokes) : null;
        boolean isolated = onTrack != null && layout != null && !layout.multi;
        boolean agreed = isolated && !track.isEmpty() && !image.candidates.isEmpty()
                && track.get(0).text.equals(image.candidates.get(0).text);
        if (isolated && !inkFailed) {
            try {
                RecognitionWorker.checkCurrentJob();
                if (ink==null) ink=new InkCentroids(assets.open("handwriting/ink-centroids.bin"));
                extra=ink.rank(strokes, RecognitionWorker::checkCurrentJob,
                        agreed ? 3 : track.isEmpty() || image.candidates.isEmpty() ? 24 : 10);
            } catch (java.io.IOException failure) {
                inkFailed=true;
                Timber.tag(LogTags.HANDWRITING).w(failure,"Extra handwriting assets unavailable");
            }
        }
        Fused result=new Fused(image,track,shapeLike,trackMillis,millis(started),rasterOnlyLeader);
        result.extensions = extra;
        if (extra.size() > 3) extra = extra.subList(0, 3);
        result.additional=extra;
        if(allowPair && chinese && image!=null && strokes.size()>=3){
            InkLinePath manual = new InkLinePath();
            InkLayout.Line line = new InkLayout.Line(strokes);
            // An empty raster result does not mean the stroke recognizer also missed the glyph.
            boolean missed = image.candidates.isEmpty() && track.isEmpty();
            int[] cuts = (missed || line.multiple()) ? InkLineSegments.ends(strokes) : null;
            // An accepted whole-line result already covers this trace. Only spend
            // the extra per-glyph passes on a new long line that needs recovery.
            if(cuts!=null && cuts.length>InkLineSegments.SHORT_LIMIT &&
                    image.candidates.stream().anyMatch(c -> c.text.codePointCount(0,c.text.length())>1)){
                cuts=null;
            }
            if(cuts!=null && (missed || cuts.length>=3 || line.width>1.68*line.height)){
                try {
                    result.lineWords=readLine(strokes,cuts,false,false,true,manual);
                } catch(CancellationException cancelled){throw cancelled;}
                catch(Exception | LinkageError e){
                    Timber.tag(LogTags.HANDWRITING).w(e,"Separated glyph retry unavailable");
                }
            } else if (cuts != null && cuts.length == 2 && !image.suspectTrace &&
                    image.candidates.stream().noneMatch(c -> c.text.codePointCount(0,c.text.length()) > 1) &&
                    InkLineRepair.compactPair(strokes, cuts[0])) {
                // Two close glyphs can look like a single wide glyph. Keep its accepted
                // reading and allow only strongly attested words as manual alternatives.
                try {
                    java.util.function.ToDoubleBiFunction<String, String> support =
                            HandwritingRerank.readyLinePairs(context);
                    if (support != null) {
                        result.manualPairs = InkLineCompletion.manual(readLine(strokes, cuts, false, true, false, null),
                                support, HandwritingRerank::isLineWord);
                    }
                } catch (CancellationException cancelled) { throw cancelled; }
                catch (Exception | LinkageError e) {
                    Timber.tag(LogTags.HANDWRITING).w(e, "Compact word retry unavailable");
                }
            }
            if (line.width >= 2.8f * line.height && (missed || !result.lineWords.isEmpty())) {
                try {
                    RecognitionWorker.checkCurrentJob();
                    InkLineSegments.Regrouped retry = InkLineSegments.regroup(strokes, cuts);
                    if (retry != null) {
                        List<String> recovered = readLine(retry.ink, retry.ends,
                                missed && result.lineWords.isEmpty(), false, result.lineWords.isEmpty(), manual);
                        if (result.lineWords.isEmpty()) {
                            result.lineWords = recovered;
                        } else {
                            // Keep the original leader and every previously valid alternative.
                            for (String word : recovered) {
                                if (!result.lineWords.contains(word)) {
                                    result.lineWords.add(1, word);
                                    break;
                                }
                            }
                        }
                    }
                } catch (CancellationException cancelled) { throw cancelled; }
                catch (Exception | LinkageError e) {
                    Timber.tag(LogTags.HANDWRITING).w(e, "Late stroke retry unavailable");
                }
            }
            // A short whole-line path can hide a pen-lift partition with one extra glyph.
            // Do not retry single glyphs, existing longer alternatives, or an ordinary successful cut.
            if (cuts == null && result.lineWords.isEmpty() && line.width >= 2.8f * line.height &&
                    line.width < 6f * line.height && !image.candidates.isEmpty()) {
                String leader = image.candidates.get(0).text;
                int count = leader.codePointCount(0, leader.length());
                if (count >= 3 && count < InkLineSegments.SHORT_LIMIT &&
                        image.candidates.stream().allMatch(c -> c.text.codePointCount(0, c.text.length()) <= count)) {
                    try {
                        RecognitionWorker.checkCurrentJob();
                        int[] retry = InkLineSegments.recover(strokes);
                        if (retry != null && retry.length == count + 1) {
                            java.util.function.ToDoubleBiFunction<String, String> pairs =
                                    HandwritingRerank.readyLinePairs(context);
                            if (pairs != null) {
                                String spare = InkLineCompletion.longer(readLine(strokes, retry, true, true, false, null),
                                        retry.length, pairs, HandwritingRerank::isLineWord);
                                if (spare != null) result.lineWords = java.util.Arrays.asList(leader, spare);
                            }
                        }
                    } catch (CancellationException cancelled) { throw cancelled; }
                    catch (Exception | LinkageError failure) {
                        Timber.tag(LogTags.HANDWRITING).w(failure, "Longer line retry unavailable");
                    }
                }
            }
            // Only retry an unanswered trace. Do not turn an accepted wide glyph
            // into a word, or spend another set of model calls on an existing line.
            if (missed && extra.isEmpty() && cuts == null && result.lineWords.isEmpty() &&
                    line.width > InkLineRepair.MIN_PAIR_ASPECT * line.height) {
                try {
                    RecognitionWorker.checkCurrentJob();
                    // A compressed pair can fit a single glyph's bounds. On a
                    // complete miss use only the seam + dictionary check there.
                    int[] recovered = line.multiple() ? InkLineSegments.recoverOrWideGlyph(strokes) : null;
                    if (recovered != null && recovered.length > 1) {
                        result.lineWords = readLine(strokes, recovered, true, true, false, null);
                    } else if (recovered != null && !image.suspectTrace && !consensusUnavailable &&
                            strokes.size() <= 50 && InkLayout.analyze(strokes).lines.size() == 1) {
                        if (consensus == null) consensus = new InkConsensus(assets);
                        String uncertainGlyph = image.uncertainCandidates.isEmpty() ? null
                                : image.uncertainCandidates.get(0).text;
                        result.repairedGlyph = InkWideGlyph.recover(line, uncertainGlyph, consensus::wideView);
                    } else if (recovered == null && !image.suspectTrace && !consensusUnavailable) {
                        int cut = InkLineRepair.touchingCut(strokes);
                        if (cut > 0 && InkLayout.analyze(strokes).lines.size() == 1) {
                            if (consensus == null) consensus = new InkConsensus(assets);
                            String word = consensus.touchingWord(strokes, cut,
                                    HandwritingRerank.readyLinePairs(context), HandwritingRerank::isLineWord);
                            if (word != null) result.lineWords = Collections.singletonList(word);
                        }
                    }
                } catch (CancellationException cancelled) { throw cancelled; }
                catch (Exception | LinkageError e) {
                    Timber.tag(LogTags.HANDWRITING).w(e, "Empty line retry unavailable");
                }
            }
            if (!result.lineWords.isEmpty() && !image.suspectTrace) {
                try {
                    RecognitionWorker.checkCurrentJob();
                    String accepted = image.candidates.isEmpty() ? null : image.candidates.get(0).text;
                    result.lineWords = InkLinePreference.review(result.lineWords, accepted,
                            HandwritingRerank.readyLinePairs(context), HandwritingRerank::isLineWord);
                } catch (CancellationException cancelled) { throw cancelled; }
                catch (Exception | LinkageError e) {
                    Timber.tag(LogTags.HANDWRITING).w(e, "Line ranking unavailable");
                }
            }
            result.lineWords = manual.appendTo(result.lineWords);
            // This route is disjoint from normal line decoding. It must never
            // create a leader or feed a phrase back into the glyph recognizer.
            if (!missed && !image.suspectTrace && !consensusUnavailable && !line.multiple() &&
                    line.width >= line.height && image.candidates.stream().allMatch(
                            c -> c.text.codePointCount(0, c.text.length()) == 1)) {
                int split = InkLineRepair.narrowCut(strokes, line.width, line.height);
                if (split >= 0 && InkLayout.analyze(strokes).lines.size() == 1) {
                    try {
                        RecognitionWorker.checkCurrentJob();
                        java.util.function.ToDoubleBiFunction<String, String> pairs =
                                HandwritingRerank.readyLinePairs(context);
                        if (pairs != null) {
                            if (consensus == null) consensus = new InkConsensus(assets);
                            result.narrowPair = InkLineRepair.narrowPair(strokes, split, consensus::predict,
                                    pairs, HandwritingRerank::isLineWord);
                        }
                    } catch (CancellationException cancelled) { throw cancelled; }
                    catch (Exception | LinkageError e) {
                        Timber.tag(LogTags.HANDWRITING).w(e, "Narrow word retry unavailable");
                    }
                }
            }
        }
        // An exceptionally wide Han character can trip the line-width threshold.
        // Run the dual-view fallback only after line recognition has abstained.
        boolean wide = layout != null && layout.multi && onTrack != null && result.lineWords.isEmpty()
                && result.narrowPair == null && layout.lines.size() == 1 && layout.lines.get(0).compactWideGlyph();
        if ((isolated || wide) && (strokes.size() >= 3 || !track.isEmpty() || !image.candidates.isEmpty())) {
            if (!directionsChecked) {
                directionsChecked=true;
                try {
                    directions = new InkDirections(assets.open("handwriting/directional.bin"));
                } catch (java.io.IOException invalid) {
                    Timber.tag(LogTags.HANDWRITING).w(invalid,"Direction classifier unavailable");
                }
            }
            if (directions != null) {
                result.directional=directions.rank(strokes, RecognitionWorker::checkCurrentJob, extra);
            }
        }
        if (layout != null && (!layout.multi || wide)) {
            RecognitionWorker.checkCurrentJob();
            result.common = predictCommon(strokes);
            if (!track.isEmpty() || !image.candidates.isEmpty() || (wide && result.directional != null)) {
                result.corroboratedGlyph = confirmGlyph(strokes, image, track, lineGlyph,
                        (isolated || wide) && result.lineWords.isEmpty() ? result : null);
            }
            RecognitionWorker.checkCurrentJob();
        }
        if(chinese && strokes.size()==1 && track.isEmpty() && image!=null && !consensusUnavailable
                && result.lineWords.isEmpty()
                && image.candidates.stream().allMatch(c->c.text.codePointCount(0,c.text.length())==1)){
            List<float[][]> split=JoinedTrace.split(strokes);
            if(split!=null){
                try {
                    RecognitionWorker.checkCurrentJob();
                    if(consensus==null)consensus=new InkConsensus(assets);
                    String recovered=consensus.predict(split);
                    if(recovered!=null){
                        if(image.candidates.stream().anyMatch(c -> recovered.equals(c.text)))
                            { if(result.corroboratedGlyph==null) result.corroboratedGlyph=recovered; }
                        else if(!image.suspectTrace || split.size()>=4)
                            result.repairedGlyph=recovered;
                    }
                } catch(CancellationException cancelled){throw cancelled;}
                catch(Exception | LinkageError e){
                    Timber.tag(LogTags.HANDWRITING).w(e,"Joined glyph retry unavailable");
                }
            }
        }
        // Never run the larger search for a line segment, a fast preview or a confirmed word.
        boolean clearDirection = result.directional != null && result.directional.margin >= .05f
                && !track.isEmpty() && track.get(0).text.equals(result.directional.words.get(0));
        if ((isolated || wide) && strokes.size() >= 3 && result.lineWords.isEmpty()) {
            boolean exactOnly = agreed || clearDirection || result.corroboratedGlyph != null;
            RecognitionWorker.checkCurrentJob();
            InkStrokeSearch search = strokeSearch();
            if (search != null) {
                InkStrokeSearch.Result found = search.rank(strokes, result.extensions,
                        track.isEmpty() && image.candidates.isEmpty(), exactOnly, RecognitionWorker::checkCurrentJob);
                result.extensions = found.words;
                if (!exactOnly) result.shapeMatch = found.supported;
            }
        }
        return result;
    }

    private List<String> readLine(List<float[][]> strokes, int[] ends, boolean emptyBeforeRegrouping,
                                  boolean boundedRetry, boolean allowPromotion, InkLinePath manual) throws Exception {
        List<List<String>> groups=new ArrayList<>();
        double[][] costs=ends.length>=2 ? new double[ends.length][3] : null;
        InkLineContext.Pool[] pools = ends.length >= 2 && ends.length <= InkLineSegments.SHORT_LIMIT
                ? new InkLineContext.Pool[ends.length] : null;
        // Keep the two-model evidence aligned even when an independent
        // recognizer changes the order. It may supply a backup, never a leader.
        List<List<String>> visual = pools == null ? null : new ArrayList<>(ends.length);
        double[][] visualCosts = pools == null ? null : new double[ends.length][];
        boolean verifiedChange = false;
        int start=0;
        for(int end:ends){
            RecognitionWorker.checkCurrentJob();
            List<float[][]> glyph=strokes.subList(start,end);
            start=end;
            if(consensus==null)consensus=new InkConsensus(assets);
            int index = groups.size();
            InkLineContext.Pool pool = null;
            boolean endpoint = index == 0 || index == ends.length - 1;
            if (pools != null) {
                pools[index] = pool = ends.length == 2 ? InkLineContext.Pool.forPair()
                        : !endpoint && ends.length == 3 ? new InkLineContext.Pool(13, 4)
                        : new InkLineContext.Pool(endpoint);
            }
            InkConsensus.LineGlyph evidence = consensus.lineGlyph(glyph, costs == null ? null : costs[index],
                    pool, !boundedRetry);
            List<String> words = evidence.words;
            if(words.isEmpty())return Collections.emptyList();
            if(costs!=null && words.size()==1)costs[groups.size()]=null;
            if (pools != null) {
                visual.add(words);
                visualCosts[index] = costs[index];
            }
            if(!boundedRetry && evidence.needsVerification(ends.length)){
                String verified=HandwritingFusion.bestCluster(recognizeFused(glyph,true,null,null,evidence));
                if(verified!=null && !verified.equals(words.get(0)) && words.contains(verified)){
                    if (pools != null) {
                        words = new ArrayList<>(words);
                    }
                    verifiedChange = true;
                    words.remove(verified);
                    words.add(0,verified);
                    // A second recognizer changed the lead. Its order takes precedence;
                    // the original model margins are no longer aligned with this group.
                    if(costs!=null)costs[groups.size()]=null;
                }
            }
            groups.add(words);
        }
        List<String> lines=new ArrayList<>();
        StringBuilder best=new StringBuilder();
        for(List<String> group:groups)best.append(group.get(0));
        lines.add(best.toString());
        for(int rank=1;rank<3;rank++)for(int j=0;j<groups.size() && lines.size()<6;j++){
            if(groups.get(j).size()<=rank)continue;
            StringBuilder next=new StringBuilder();
            for(int k=0;k<groups.size();k++)next.append(groups.get(k).get(k==j?rank:0));
            lines.add(next.toString());
        }
        // Adjacent glyphs may both be ambiguous. Keep one joint alternative
        // without expanding the Cartesian product of a whole line.
        for(int j=1;j<groups.size() && lines.size()<8;j++){
            if(groups.get(j-1).size()<2 || groups.get(j).size()<2)continue;
            StringBuilder pair=new StringBuilder();
            for(int k=0;k<groups.size();k++)pair.append(groups.get(k).get(k==j || k==j-1?1:0));
            lines.add(Math.min(4,lines.size()),pair.toString());
        }
        if (groups.size() < 2 || lines.size() < 2) return lines;
        java.util.function.ToDoubleBiFunction<String, String> support =
                InkLineContext.cached(HandwritingRerank.readyLinePairs(context));
        List<String> ordered=InkLineAlternatives.order(groups, lines, support, costs);
        try {
            RecognitionWorker.checkCurrentJob();
            // When regrouping only supplies a spare line, changing its leader
            // would replace an existing tap choice. Also protect earlier decisions.
            boolean prefer = allowPromotion && !verifiedChange && ordered.get(0).equals(lines.get(0));
            InkLineRepair.Finish revisit = list -> {
                if (boundedRetry || !prefer || pools == null || support == null) return list;
                List<String> result = InkLineCompletion.neighbour(list, visual, visualCosts, pools, support,
                        HandwritingRerank::isLineWord);
                result = InkLinePreference.supported(result, visual, visualCosts, pools, support,
                        HandwritingRerank::isLineWord);
                if (!result.get(0).equals(lines.get(0))) return result;
                RecognitionWorker.checkCurrentJob();
                return InkLineRepair.reopen(strokes, ends, visualCosts, result, consensus::lineChoices, support,
                        HandwritingRerank::isLineWord);
            };
            boolean allowWord = allowPromotion && !boundedRetry && !verifiedChange;
            InkLineRepair.Finish word = list -> allowWord
                    ? InkLinePreference.completeWord(list, visual, visualCosts, pools, support,
                            HandwritingRerank::isLineWord)
                    : list;
            if (groups.size() == 2) {
                if (allowPromotion && !verifiedChange)
                    ordered = InkLinePreference.order(lines, groups, costs, false, support, HandwritingRerank::isLineWord);
                ordered = InkLineCompletion.pairs(ordered, visualCosts, pools, support, HandwritingRerank::isLineWord);
                return word.apply(revisit.apply(ordered));
            }
            List<String> prior = ordered;
            if (!boundedRetry) ordered = InkLineRepair.add(strokes, ends, costs, ordered, consensus::predict, support);
            RecognitionWorker.checkCurrentJob();
            String visualHead = prior.get(0);
            if (verifiedChange && visual != null) {
                StringBuilder raw = new StringBuilder();
                for (List<String> glyph : visual) raw.append(glyph.get(0));
                visualHead = raw.toString();
            }
            if (!boundedRetry && ordered == prior && pools != null)
                ordered = InkLineRepair.join(strokes, ends, visualCosts, visualHead, ordered, consensus::lineChoices,
                        support, HandwritingRerank::isLineWord);
            List<String> contextual = InkLineContext.add(ordered, groups, costs, pools, support, emptyBeforeRegrouping);
            if (pools == null || support == null) return contextual;
            InkLineRepair.Finish complete = list -> {
                List<String> result = InkLineCompletion.add(list, visual, visualCosts, pools, support,
                        HandwritingRerank::isLineWord);
                if (result == list)
                    result = InkLineCompletion.isolated(list, visualCosts, pools, support, HandwritingRerank::isLineWord);
                if (!boundedRetry && allowPromotion && manual != null)
                    manual.collect(result, visual, visualCosts, pools, support, HandwritingRerank::isLineWord);
                result = revisit.apply(result);
                if (prefer && !boundedRetry)
                    result = InkLinePreference.connected(result, visual, pools, support, HandwritingRerank::isLineWord);
                return word.apply(result);
            };
            if (contextual != prior) return complete.apply(prefer && ordered == prior
                    ? InkLinePreference.order(contextual, groups, costs, false, support, HandwritingRerank::isLineWord)
                    : contextual);
            List<String> source = ordered;
            if (verifiedChange) {
                source = Collections.singletonList(visualHead);
                contextual = InkLineContext.add(source, visual, visualCosts, pools, support, emptyBeforeRegrouping);
            }
            boolean separated = false;
            if (contextual == source && !boundedRetry) {
                contextual = InkLineRepair.separatedPair(strokes, ends, visualCosts, source,
                        consensus::lineChoices, support, visual, pools, HandwritingRerank::isLineWord);
                separated = contextual != source;
            }
            if (contextual == source)
                contextual = InkLineContext.endpoint(source, visual, visualCosts, pools, support);
            if (contextual == source)
                contextual = InkLineContext.phrase(source, visual, visualCosts, pools, support, HandwritingRerank::isLineWord);
            if (!verifiedChange) return complete.apply(prefer
                    ? InkLinePreference.order(contextual, groups, costs, separated, support, HandwritingRerank::isLineWord)
                    : contextual);
            if (contextual.size() > 1 && !ordered.contains(contextual.get(1))) {
                ordered = new ArrayList<>(ordered);
                ordered.add(Math.min(2, ordered.size()), contextual.get(1));
            }
            return complete.apply(ordered);
        } catch(CancellationException cancelled){throw cancelled;}
        catch(Exception | LinkageError failure){
            Timber.tag(LogTags.HANDWRITING).w(failure,"Optional line repair unavailable");
            return ordered;
        }
    }

    private String confirmGlyph(List<float[][]> strokes, Recognition image, List<ZinniaModel.Match> track,
                                InkConsensus.LineGlyph lineGlyph, Fused standalone) {
        if (strokes.isEmpty() || strokes.size()>50) return null;
        for (float[][] stroke : strokes) if (stroke.length==0) return null;
        if(!consensusUnavailable) {
            try {
                if(consensus==null) consensus=new InkConsensus(assets);
                // The same segment already ran both models immediately before
                // this independent recognition pass. Preserve abstention and fallback.
                if (standalone != null && lineGlyph == null) {
                    lineGlyph = consensus.standalone(strokes);
                    standalone.independent = lineGlyph.words;
                }
                String agreed = lineGlyph == null ? consensus.predict(strokes) : lineGlyph.vote;
                if(agreed!=null) return agreed;
            } catch(CancellationException e) {
                throw e;
            } catch(IllegalArgumentException invalid) {
                return null;
            } catch(Exception | LinkageError e) {
                consensusUnavailable=true;
                Timber.tag(LogTags.HANDWRITING).w(e,"Additional handwriting pass unavailable");
            }
        }
        if(strokeModel==null || image.candidates.isEmpty() || strokes.size()>24) return null;
        String glyph=image.candidates.get(0).text;
        if(!track.isEmpty()) return glyph.equals(track.get(0).text) ? glyph : null;
        return StrokeRepair.agrees(strokes,strokeModel,glyph) ? glyph : null;
    }

    /** Loads the optional stroke model before the first submission so the fast path stays fast. */
    public void warmUp() {
        RecognitionWorker.checkCurrentJob();
        strokeModel();
        RecognitionWorker.checkCurrentJob();
        loadCommon();
    }
    /** Immutable dp traces. Clear input uses one view; uncertain ink gets a second, smaller view. */
    public Recognition recognize(List<float[][]> strokes,boolean chinese) throws Exception {
        return recognize(strokes,chinese,true);
    }
    private Recognition recognize(List<float[][]> strokes,boolean chinese,boolean strokeEvidence) throws Exception {
        RecognitionWorker.checkCurrentJob();
        if(session==null)throw new IllegalStateException("Raster model unavailable");
        long coldLoad=firstRecognition?loadMillis:0,strokeLoadBefore=strokeLoadMillis;
        long routingStarted=System.nanoTime();
        InkLayout.Analysis layout=InkLayout.analyze(strokes);
        long routingMillis=millis(routingStarted);
        Recognition r;
        if(layout.multi&&layout.lines.size()==1){
            Recognition glyph=recognizeGlyph(strokes,chinese,strokeEvidence);
            // Preserve a strong EXACT single-glyph CTC result before trying ambiguous width.
            // Width alone cannot distinguish 八/心/左右结构 from two actual written characters.
            if(!glyph.candidates.isEmpty()&&((glyph.candidates.get(0).ctcProbability!=null&&glyph.candidates.get(0).ctcProbability>=.85)
                    || (chinese && !SymbolEvidence.inspect(strokes).isEmpty())))r=glyph;
            else {
                Recognition text=recognizeText(layout,chinese,strokeEvidence,glyph);
                List<HandwritingDecision.Candidate> manual=text.uncertainCandidates;
                if(text.candidates.isEmpty()&&manual.isEmpty())manual=glyph.candidates.isEmpty()?glyph.uncertainCandidates:glyph.candidates;
                r=new Recognition(text.decoded,text.candidates,manual,text.views+glyph.views,text.suspectTrace||glyph.suspectTrace,
                    glyph.loadMillis,text.preprocessMillis+glyph.preprocessMillis,text.inferenceMillis+glyph.inferenceMillis,text.decodeMillis+glyph.decodeMillis);
            }
        } else r=layout.multi?recognizeText(layout,chinese,strokeEvidence,null):recognizeGlyph(strokes,chinese,strokeEvidence);
        firstRecognition=false;
        return new Recognition(r.decoded,r.candidates,r.uncertainCandidates,r.views,r.suspectTrace,
            coldLoad+strokeLoadMillis-strokeLoadBefore,r.preprocessMillis+routingMillis,r.inferenceMillis,r.decodeMillis);
    }
    private Recognition recognizeGlyph(List<float[][]> strokes,boolean chinese,boolean strokeEvidence) throws Exception {
        RecognitionWorker.checkCurrentJob();
        long started=System.nanoTime();
        float[][][] normalized=InkGeometry.normalize(strokes);
        InkEvidence evidence=InkEvidence.inspect(normalized);
        FloatBuffer input=raster(normalized,1f);
        long preprocessing=millis(started);started=System.nanoTime();
        float[][] output=infer(input);
        long inference=millis(started);started=System.nanoTime();
        SingleGlyphDecoder.Result decoded=SingleGlyphDecoder.decode(output,alphabet,chinese),secondary=null;
        long decoding=millis(started);int views=1;
        if(HandwritingDecision.needsSecond(decoded,evidence)) {
            started=System.nanoTime();input=raster(normalized,.65f/.8f);preprocessing+=millis(started);
            started=System.nanoTime();output=infer(input);inference+=millis(started);
            started=System.nanoTime();secondary=SingleGlyphDecoder.decode(output,alphabet,chinese);decoding+=millis(started);views=2;
        }
        started=System.nanoTime();
        List<HandwritingDecision.Candidate> candidates=HandwritingDecision.chooseWithSymbols(decoded,secondary,evidence,chinese,strokes);
        List<HandwritingDecision.Candidate> uncertain=candidates.isEmpty()
            ? HandwritingDecision.manualCandidates(decoded.candidates.isEmpty()&&secondary!=null?secondary:decoded)
            : Collections.emptyList();
        decoding+=millis(started);
        started=System.nanoTime();boolean strokeEligible=StrokeCandidates.eligible(strokes,evidence,chinese);decoding+=millis(started);
        if(strokeEvidence&&strokeEligible){
            RecognitionWorker.checkCurrentJob();
            ZinniaModel stroke=strokeModel();
            if(stroke!=null){
                RecognitionWorker.checkCurrentJob();
                started=System.nanoTime();List<ZinniaModel.Match> matches=stroke.classify(normalized,10);inference+=millis(started);
                started=System.nanoTime();
                // Uncalibrated stroke margins never cross the existing rejection boundary.
                if(candidates.isEmpty())uncertain=StrokeCandidates.merge(uncertain,matches);
                else candidates=StrokeCandidates.merge(candidates,matches);
                decoding+=millis(started);
            }
        }
        return new Recognition(decoded,candidates,uncertain,views,evidence.suspect,0,preprocessing,inference,decoding);
    }
    private float[][] infer(FloatBuffer input) throws OrtException {
        return infer(input,48);
    }
    private float[][] infer(FloatBuffer input,int width) throws OrtException {
        RecognitionWorker.checkCurrentJob();
        try(OnnxTensor tensor=OnnxTensor.createTensor(env,input,new long[]{1,3,48,width});
                OrtSession.Result result=session.run(Collections.singletonMap("x",tensor))) {
            RecognitionWorker.checkCurrentJob();
            return ((float[][][])result.get(0).getValue())[0];
        }
    }
    private Recognition recognizeText(InkLayout.Analysis layout,boolean chinese,boolean strokeEvidence,
                                      Recognition wholeGlyph) throws Exception {
        if(layout.lines.size()>6)throw new IllegalArgumentException("Too many text rows; use continuation");
        long load=0;
        long preprocess=0,inference=0,decode=0;int views=0;boolean suspect=false;
        List<HandwritingDecision.Candidate> combined=new ArrayList<>();
        combined.add(HandwritingDecision.sequence("",1,1));
        List<HandwritingDecision.Candidate> uncertainCombined=new ArrayList<>(combined);
        for(InkLayout.Line line:layout.lines){
            RecognitionWorker.checkCurrentJob();
            // Compact rows retain the established single-glyph rejection policy.
            if(!line.multiple()){
                Recognition single=recognizeGlyph(line.strokes,chinese,strokeEvidence);
                preprocess+=single.preprocessMillis;inference+=single.inferenceMillis;decode+=single.decodeMillis;views+=single.views;suspect|=single.suspectTrace;
                combined=join(combined,single.candidates);uncertainCombined=join(uncertainCombined,single.candidates.isEmpty()?single.uncertainCandidates:single.candidates);
                continue;
            }
            long start=System.nanoTime();
            boolean noisy=InkEvidence.inspect(InkGeometry.normalize(line.strokes)).suspect;suspect|=noisy;
            Raster primary=rasterLine(line,1f);preprocess+=millis(start);start=System.nanoTime();
            float[][] output=infer(primary.buffer,primary.width);inference+=millis(start);start=System.nanoTime();
            SequenceDecoder.Result a=SequenceDecoder.decode(output,alphabet,chinese);decode+=millis(start);views++;
            if (!TextRecognitionPolicy.needsConfirmation(a, noisy)) {
                combined = Collections.emptyList();
                uncertainCombined = join(uncertainCombined, TextRecognitionPolicy.manual(a));
                continue;
            }
            start=System.nanoTime();Raster secondary=rasterLine(line,.8125f);preprocess+=millis(start);start=System.nanoTime();
            output=infer(secondary.buffer,secondary.width);inference+=millis(start);start=System.nanoTime();
            SequenceDecoder.Result b=SequenceDecoder.decode(output,alphabet,chinese);decode+=millis(start);views++;
            List<HandwritingDecision.Candidate> accepted=TextRecognitionPolicy.confirm(a,b,noisy),manual=TextRecognitionPolicy.manual(a);
            // Wide 八/心 and joined words overlap geometrically. Only restore the glyph path
            // when both real line views agree on ONE glyph and the glyph policy confirms it.
            if(accepted.isEmpty()&&!a.candidates.isEmpty()&&!b.candidates.isEmpty()){
                SequenceDecoder.Candidate ca=a.candidates.get(0),cb=b.candidates.get(0);
                if(ca.text.codePointCount(0,ca.text.length())==1&&ca.text.equals(cb.text)&&Math.min(ca.score,cb.score)>=TextRecognitionPolicy.SINGLE_CONFIRM){
                    // The single-row route already ran this exact crop.
                    Recognition single = wholeGlyph;
                    if (single == null) {
                        single = recognizeGlyph(line.strokes, chinese, strokeEvidence);
                        preprocess+=single.preprocessMillis;inference+=single.inferenceMillis;
                        decode+=single.decodeMillis;views+=single.views;
                    }
                    if(!single.candidates.isEmpty()&&single.candidates.get(0).text.equals(ca.text))accepted=single.candidates;
                    if(manual.isEmpty())manual=single.uncertainCandidates;
                }
            }
            combined=join(combined,accepted);uncertainCombined=join(uncertainCombined,accepted.isEmpty()?manual:accepted);
        }
        return new Recognition(null,combined,combined.isEmpty()?uncertainCombined:Collections.emptyList(),views,suspect,load,preprocess,inference,decode);
    }
    private static List<HandwritingDecision.Candidate> join(List<HandwritingDecision.Candidate> before,List<HandwritingDecision.Candidate> after){
        List<HandwritingDecision.Candidate> out=new ArrayList<>();
        for(HandwritingDecision.Candidate a:before)for(HandwritingDecision.Candidate b:after){
            out.add(HandwritingDecision.sequence(a.text+b.text,Math.min(a.score,b.score),
                (a.ctcProbability==null?0:a.ctcProbability)*(b.ctcProbability==null?0:b.ctcProbability)));
        }
        out.sort(Comparator.comparingDouble((HandwritingDecision.Candidate c)->c.score).reversed());
        return out.size()>10?new ArrayList<>(out.subList(0,10)):out;
    }
    /** Cheap first screen: normalise once, ask the ordered-stroke SVM, keep single Han labels. */
    private List<ZinniaModel.Match> trackCandidates(List<float[][]> strokes,boolean chinese,boolean wideRetry) {
        if(!chinese||strokes==null||strokes.size()<2||strokes.size()>50)return Collections.emptyList();
        float[][][] normalized=InkGeometry.normalize(strokes);
        InkEvidence evidence=InkEvidence.inspect(normalized);
        if(evidence.suspect||evidence.pathRatio>strokes.size()*1.2)return Collections.emptyList();
        InkLayout.Analysis layout=InkLayout.analyze(strokes);
        if(wideRetry ? layout.lines.size()!=1 || !layout.lines.get(0).compactWideGlyph() : layout.multi)
            return Collections.emptyList();
        ZinniaModel model=strokeModel();
        if(model==null)return Collections.emptyList();
        return singleHan(model.classify(normalized,10));
    }
    private static List<ZinniaModel.Match> singleHan(List<ZinniaModel.Match> matches) {
        List<ZinniaModel.Match> out=new ArrayList<>();
        for(ZinniaModel.Match match:matches) {
            if(match.text.isEmpty()||match.text.codePointCount(0,match.text.length())!=1)continue;
            int cp=match.text.codePointAt(0);
            if(cp>=0x3400&&cp<=0x9fff||cp>=0x20000&&cp<=0x323af)out.add(match);
        }
        return out;
    }
    /** Shape-confusable pairs (人/入, 干/千) get the tighter H4 confidence gate. */
    private static boolean shapeLike(List<float[][]> strokes) {
        // Structural hints only exist for two- and three-stroke pairs. Avoid
        // repeating simplification and crossing detection for long connected ink.
        if(strokes.size()!=2 && strokes.size()!=3)return false;
        InkEvidence evidence=InkEvidence.inspect(InkGeometry.normalize(strokes));
        return evidence.favored!=null&&evidence.competitor!=null;
    }
    private static long millis(long start){return (System.nanoTime()-start)/1_000_000;}
    private ZinniaModel strokeModel(){
        if(!strokeLoadAttempted){
            strokeLoadAttempted=true;long start=System.nanoTime();
            try {strokeModel=new ZinniaModel(context.getAssets().open("handwriting/handwriting-zh_CN.model"));}
            catch(IOException|RuntimeException e){Timber.tag(LogTags.HANDWRITING).w(e,"Optional stroke model unavailable; raster recognition remains active");}
            finally {strokeLoadMillis+=millis(start);}
        }
        return strokeModel;
    }
    @Override public void close() throws OrtException {
        strokeModel = null;
        if (commonModel != null) commonModel.close();
        commonModel = null;
        try { if (consensus != null) consensus.close(); }
        finally { if (session != null) session.close(); }
    }
}
