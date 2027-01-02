// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** CTC distribution restricted to one glyph (a base and optional ideographic selector). */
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
        if(frames.length==0) {
            Result empty=new Result(new ArrayList<>(),1,0);
            return chinese?new Result(empty,empty):empty;
        }
        double blank=1, total=0, hanTotal=0;
        for (float[] row : frames) blank *= row[0];
        ArrayList<Candidate> ranked=new ArrayList<>();
        ArrayList<Candidate> han=chinese?new ArrayList<>():null;
        for(int c=1;c<alphabet.length;c++) {
            String label=alphabet[c];
            if(label==null || label.isEmpty())continue;
            int cp=label.codePointAt(0);
            boolean ideograph=chinese && InkCodePoints.isHan(cp);
            int baseLength=Character.charCount(cp);
            if(label.length()!=baseLength) {
                if(!ideograph)continue;
                int selector=label.codePointAt(baseLength);
                if(baseLength+Character.charCount(selector)!=label.length() ||
                        !(selector>=0xfe00 && selector<=0xfe0f || selector>=0xe0100 && selector<=0xe01ef))continue;
            }
            if (chinese) {
                if (!ideograph && (cp>=0x3400 && cp<0xff00 || cp>0xffef ||
                        !RecognitionAlphabet.chinese(cp))) continue;
            } else if (cp<33 || cp>126) continue;
            // Three states: leading blanks, one contiguous label run, trailing blanks.
            // A label following a trailing blank would decode to two glyphs and is excluded.
            // Exact CTC forward recurrence in probability space. There is no
            // subtraction, and a path below double precision cannot affect
            // the minimum accepted mass (.015) on these short glyph crops.
            double before=1, inside=0, after=0;
            for (float[] row : frames) {
                after = (inside + after) * row[0];
                inside = (before + inside) * row[c];
                before *= row[0];
            }
            double probability=inside+after;
            total+=probability;
            if(ideograph) hanTotal+=probability;
            if(probability>=MIN_CANDIDATE_PROBABILITY) {
                Candidate score=new Candidate(label,probability);
                ranked.add(score);
                if(ideograph) han.add(score);
            }
        }
        Result all=rank(ranked,blank,total);
        return chinese?new Result(all,rank(han,blank,hanTotal)):all;
    }

    // Keep the original independent rejection thresholds, even with a dominant symbol.
    private static Result rank(ArrayList<Candidate> ranked,double blank,double total) {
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
}
