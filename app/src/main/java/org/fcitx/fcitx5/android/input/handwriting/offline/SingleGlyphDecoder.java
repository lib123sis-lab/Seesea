// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** CTC distribution restricted to exactly one Unicode code point, not frame-peak scores. */
public final class SingleGlyphDecoder {
    private SingleGlyphDecoder() {}
    // Conservative initial gates, not a claim of calibrated real-writer confidence.
    private static final double MIN_BEST_PROBABILITY = .05;
    private static final double MIN_CANDIDATE_PROBABILITY = .015;
    private static final double MIN_RELATIVE_PROBABILITY = .05;
    private static final int MAX_CANDIDATES = 12;
    public static final class Candidate {
        public final String text;
        public final double probability;
        Candidate(String text, double probability) { this.text=text; this.probability=probability; }
    }
    public static final class Result {
        public final List<Candidate> candidates;
        public final double blankProbability;
        public final double singleGlyphProbability;
        /** Independent original Han-only distribution; symbol mass cannot change Han rejection. */
        public final Result hanOnly;
        private Result(Result all,Result han) {
            candidates=all.candidates; blankProbability=all.blankProbability;
            singleGlyphProbability=all.singleGlyphProbability; hanOnly=han;
        }
        Result(List<Candidate> candidates, double blankProbability, double singleGlyphProbability) {
            this.candidates=Collections.unmodifiableList(candidates);
            this.blankProbability=blankProbability;
            this.singleGlyphProbability=singleGlyphProbability;
            this.hanOnly=null;
        }
    }
    public static Result decode(float[][] frames, String[] alphabet, boolean chinese) {
        Result all=decodeInternal(frames,alphabet,chinese,false);
        if(!chinese)return all;
        return new Result(all,decodeInternal(frames,alphabet,true,true));
    }
    private static Result decodeInternal(float[][] frames, String[] alphabet, boolean chinese, boolean hanOnly) {
        if (alphabet.length<2 || !"".equals(alphabet[0])) throw new IllegalArgumentException("Missing CTC blank");
        for(float[] row:frames) {
            if(row.length!=alphabet.length) throw new IllegalArgumentException("Model alphabet mismatch");
            double sum=0;
            for(float p:row) {
                if(!Float.isFinite(p)||p<0||p>1) throw new IllegalArgumentException("Invalid model probability");
                sum+=p;
            }
            if(Math.abs(sum-1)>.01) throw new IllegalArgumentException("Model output is not a probability distribution");
        }
        if(frames.length==0) return new Result(new ArrayList<>(),1,0);
        double blankLog=0;
        for(float[] row:frames) blankLog+=Math.log(row[0]);
        double blank=Math.exp(blankLog), total=0;
        ArrayList<Candidate> ranked=new ArrayList<>();
        for(int c=1;c<alphabet.length;c++) {
            String label=alphabet[c];
            if(label==null || label.codePointCount(0,label.length())!=1)continue;
            int cp=label.codePointAt(0);
            if(chinese ? !(hanOnly ? isHan(cp) : RecognitionAlphabet.chinese(cp)) : cp<33 || cp>126)continue;
            // Three states: leading blanks, one contiguous label run, trailing blanks.
            // A label following a trailing blank would decode to two glyphs and is excluded.
            double before=0, inside=Double.NEGATIVE_INFINITY, after=Double.NEGATIVE_INFINITY;
            for(float[] row:frames) {
                double b=Math.log(row[0]), ch=Math.log(row[c]);
                double nextAfter=logAdd(inside,after)+b;
                double nextInside=logAdd(before,inside)+ch;
                before+=b; inside=nextInside; after=nextAfter;
            }
            double probability=Math.exp(logAdd(inside,after));
            total+=probability;
            if(probability>=MIN_CANDIDATE_PROBABILITY) ranked.add(new Candidate(label,probability));
        }
        ranked.sort(Comparator.comparingDouble((Candidate c)->c.probability).reversed());
        if(ranked.isEmpty() || ranked.get(0).probability<MIN_BEST_PROBABILITY ||
                ranked.get(0).probability<=blank*1.2 || total<.1) {
            return new Result(new ArrayList<>(),blank,total);
        }
        double floor=ranked.get(0).probability*MIN_RELATIVE_PROBABILITY;
        ArrayList<Candidate> kept=new ArrayList<>();
        for(Candidate candidate:ranked) {
            if(candidate.probability<floor || kept.size()==MAX_CANDIDATES)break;
            kept.add(candidate);
        }
        return new Result(kept,blank,total);
    }
    private static double logAdd(double a,double b) {
        if(a==Double.NEGATIVE_INFINITY)return b;
        if(b==Double.NEGATIVE_INFINITY)return a;
        double high=Math.max(a,b);
        return high+Math.log1p(Math.exp(Math.min(a,b)-high));
    }
    private static boolean isHan(int cp) {
        return cp>=0x3400 && cp<=0x9fff || cp>=0x20000 && cp<=0x323af;
    }
}
