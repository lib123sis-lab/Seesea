import java.lang.reflect.*;
import java.util.*;

/** Runs the production decoder on an exhaustive CTC path oracle, without Android. */
public final class SingleGlyphDecoderTest {
    private static Class<?> decoder;
    private static int checks;
    private static Object decode(float[][] rows, String[] labels, boolean chinese) throws Exception {
        try { return decoder.getMethod("decode", float[][].class, String[].class, boolean.class)
                .invoke(null, rows, labels, chinese); }
        catch (InvocationTargetException e) { throw (Exception)e.getCause(); }
    }
    private static List<?> candidates(Object result) throws Exception {
        return (List<?>)result.getClass().getField("candidates").get(result);
    }
    private static String text(Object candidate) throws Exception {
        return (String)candidate.getClass().getField("text").get(candidate);
    }
    private static double probability(Object candidate) throws Exception {
        return candidate.getClass().getField("probability").getDouble(candidate);
    }
    private static void check(boolean value, String reason) {
        checks++; if (!value) throw new AssertionError(reason);
    }
    private static double oracle(float[][] rows, int label) {
        return enumerate(rows, label, 0, -1, 0, 1);
    }
    private static double enumerate(float[][] rows, int label, int t, int last, int count, double mass) {
        if (t == rows.length) return count == 1 ? mass : 0;
        double total = 0;
        for (int c = 0; c < rows[t].length; c++) {
            if (c != 0 && c != label) continue;
            int next = count + (c != 0 && c != last ? 1 : 0);
            if (next <= 1) total += enumerate(rows, label, t + 1, c, next, mass * rows[t][c]);
        }
        return total;
    }
    public static void main(String[] args) throws Exception {
        try { decoder = Class.forName("org.fcitx.fcitx5.android.input.handwriting.offline.SingleGlyphDecoder"); }
        catch (ClassNotFoundException e) { throw new AssertionError("Production single-glyph CTC decoder is missing", e); }
        String[] labels = {"", "甲", "乙"};
        float[][] counterexample = {{.021858217f,.64444307f,.3336987f},
            {.63010156f,.001740866f,.36815757f},{.38064483f,.12068236f,.4986728f}};
        List<?> got = candidates(decode(counterexample, labels, true));
        check(text(got.get(0)).equals("乙"), "Sequence probability must rank B above A despite A's larger frame peak");
        for (Object candidate : got) {
            int index = text(candidate).equals("甲") ? 1 : 2;
            check(Math.abs(probability(candidate) - oracle(counterexample,index)) < 1e-7,
                "CTC probability must equal exhaustive path oracle, including repeated labels separated by blank");
            check(text(candidate).codePointCount(0,text(candidate).length()) == 1, "Never return greedy multi-character text");
        }
        check(candidates(decode(new float[][]{{1,0,0},{1,0,0}},labels,true)).isEmpty(), "All blank must reject");
        check(candidates(decode(new float[][]{{.98f,.01f,.01f}},labels,true)).isEmpty(), "Blank-dominated input must reject");
        String[] many = new String[101]; many[0]="";
        float[][] uniform = new float[3][101];
        for(int i=1;i<many.length;i++)many[i]=Character.toString((char)(0x4e00+i));
        for(float[] row:uniform)Arrays.fill(row,1f/101);
        check(candidates(decode(uniform,many,true)).isEmpty(), "Diffuse noise must not synthesize 24 candidates");
        got=candidates(decode(new float[][]{{.01f,.98f,.01f}},labels,true));
        check(got.size()==1 && text(got.get(0)).equals("甲"), "Do not pad low-support alternatives");
        got=candidates(decode(new float[][]{{.01f,.9f,.04f,.05f}},new String[]{"","A","甲","AB"},false));
        check(got.size()==1 && text(got.get(0)).equals("A"), "English mode returns supported single ASCII glyphs only");
        // A Chinese canvas must retain actual model evidence for numbers and symbols.
        for(String symbol : new String[]{"，","。","（","）","《","》","“","”","0","9","+","-","=","×","÷","√","[","}"}) {
            got=candidates(decode(new float[][]{{.02f,.98f}},new String[]{"",symbol},true));
            check(got.size()==1 && text(got.get(0)).equals(symbol), "Chinese canvas rejected model-supported symbol " + symbol);
        }
        check(candidates(decode(new float[][]{{.02f,.98f}},new String[]{"","A"},true)).isEmpty(), "Chinese symbols must not silently enable Latin letters");
        try {decode(new float[][]{{1,0}},labels,true); throw new AssertionError("Alphabet mismatch accepted");}
        catch(IllegalArgumentException expected){checks++;}
        try {decode(new float[][]{{Float.NaN,0,0}},labels,true);throw new AssertionError("NaN accepted");}
        catch(IllegalArgumentException expected){checks++;}
        try {decode(new float[][]{{-.1f,.6f,.5f}},labels,true);throw new AssertionError("Negative probability accepted");}
        catch(IllegalArgumentException expected){checks++;}
        Object mixed = decode(new float[][]{{.01f,.55f,.44f}}, new String[]{"","。","甲"},true);
        Object han = mixed.getClass().getField("hanOnly").get(mixed);
        check(candidates(han).size() == 1 && text(candidates(han).get(0)).equals("甲"),"Han gate is independent");
        check(candidates(mixed).get(1) == candidates(han).get(0), "Both rankings share one immutable score per glyph");
        Object weak = decode(new float[][]{{.01f,.93f,.06f}},new String[]{"","。","甲"},true);
        check(candidates(weak.getClass().getField("hanOnly").get(weak)).isEmpty(), "Symbol mass must not bypass the Han gate");
        Random random=new Random(20261010L);
        for(int example=0;example<100;example++){
            float[][] rows=new float[4][3];
            for(float[] row:rows){float sum=0;for(int c=0;c<3;c++){row[c]=random.nextFloat();sum+=row[c];}for(int c=0;c<3;c++)row[c]/=sum;}
            for(Object candidate:candidates(decode(rows,labels,true))) {
                int c=text(candidate).equals("甲")?1:2;
                check(Math.abs(probability(candidate)-oracle(rows,c))<1e-7,"Random path oracle mismatch");
            }
        }
        System.out.println("SingleGlyphDecoder: " + checks + " checks passed");
    }
}
