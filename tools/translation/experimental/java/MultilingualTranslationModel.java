/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.translation;

import ai.onnxruntime.*;
import java.io.IOException;
import java.nio.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** Single-pass SMaLL-100 inference. One source encoding, one target decoder; no pivot text. */
public final class MultilingualTranslationModel implements AutoCloseable {
    public interface BoundarySource { ChineseWordBoundaries open() throws IOException; }
    private final OrtEnvironment environment = OrtEnvironment.getEnvironment();
    private final OrtSession encoder, decoder;
    private final MultilingualTokenizer tokenizer;
    private final BoundarySource boundarySource;
    private ChineseWordBoundaries boundaries;

    public MultilingualTranslationModel(String encoderPath, String decoderPath, MultilingualTokenizer tokenizer, BoundarySource boundarySource) throws OrtException {
        this.tokenizer = tokenizer; this.boundarySource = boundarySource;
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.addConfigEntry("session.intra_op.allow_spinning", "0"); options.addConfigEntry("session.inter_op.allow_spinning", "0");
            options.setIntraOpNumThreads(2); options.setInterOpNumThreads(1); options.setMemoryPatternOptimization(false); options.setCPUArenaAllocator(false);
            encoder = environment.createSession(encoderPath, options);
            try { decoder = environment.createSession(decoderPath, options); }
            catch (OrtException error) { encoder.close(); throw error; }
        }
    }

    public static int languageId(String language) {
        switch (language) {
            case "ZH": return 128102;
            case "EN": return 128022;
            case "JA": return 128046;
            case "FR": return 128028;
            case "DE": return 128020;
            case "RU": return 128077;
            case "KO": return 128052;
            default: throw new IllegalArgumentException("不支持的直译语种。");
        }
    }

    private static void check(BooleanSupplier cancelled, long deadline) {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new CancellationException();
        if (System.nanoTime() > deadline) throw new IllegalArgumentException("离线翻译用时过长，请缩短原文后重试。");
    }
    private OnnxTensor integers(long[] values) throws OrtException {
        return OnnxTensor.createTensor(environment, LongBuffer.wrap(values), new long[] {1, values.length});
    }

    public String translate(String text, String source, String target, BooleanSupplier cancelled) throws Exception {
        languageId(source); int targetId = languageId(target);
        if (source.equals(target) || !(source.equals("ZH") || target.equals("ZH"))) throw new IllegalArgumentException("请选择中文与另一语种直接互译。");
        if (text.length() > 2000) throw new IllegalArgumentException("请将原文分成短句翻译。");
        long deadline = System.nanoTime() + 60_000_000_000L; check(cancelled, deadline);
        String prepared = text;
        if (source.equals("ZH")) {
            if (boundaries == null) boundaries = boundarySource.open(); check(cancelled, deadline);
            prepared = boundaries.prepare(text);
        }
        long[] content = tokenizer.encode(prepared); check(cancelled, deadline);
        if (content.length <= 1) throw new IllegalArgumentException("请先输入原文。");
        if (content.length + 1 > 128) throw new IllegalArgumentException("原文超过离线模型的128词元限制，请分成短句翻译。");
        long[] ids = new long[content.length + 1]; ids[0] = targetId; System.arraycopy(content, 0, ids, 1, content.length);
        long[] mask = new long[ids.length]; Arrays.fill(mask, 1L);
        long[] output = new long[192]; int count = 0;
        OrtSession.Result first = null, previous = null;
        try (OnnxTensor input = integers(ids); OnnxTensor attention = integers(mask);
             OnnxTensor empty = OnnxTensor.createTensor(environment, FloatBuffer.allocate(0), new long[] {1, 16, 0, 64});
             OnnxTensor noCache = OnnxTensor.createTensor(environment, new boolean[] {false});
             OnnxTensor useCache = OnnxTensor.createTensor(environment, new boolean[] {true});
             OrtSession.Result encoded = encoder.run(Map.of("input_ids", input, "attention_mask", attention))) {
            OnnxTensor hidden = (OnnxTensor) encoded.get("last_hidden_state").orElseThrow(); long token = 2;
            for (int step = 0; step < output.length; step++) {
                check(cancelled, deadline);
                try (OnnxTensor decoderInput = integers(new long[] {token})) {
                    Map<String, OnnxTensor> feed = new HashMap<>();
                    feed.put("input_ids", decoderInput); feed.put("encoder_attention_mask", attention); feed.put("encoder_hidden_states", hidden);
                    feed.put("use_cache_branch", step == 0 ? noCache : useCache);
                    for (int layer = 0; layer < 3; layer++) for (String side : new String[] {"decoder", "encoder"}) for (String kind : new String[] {"key", "value"}) {
                        String suffix = layer + "." + side + "." + kind; OrtSession.Result owner = side.equals("encoder") ? first : previous;
                        feed.put("past_key_values." + suffix, step == 0 ? empty : (OnnxTensor) owner.get("present." + suffix).orElseThrow());
                    }
                    OrtSession.Result next = decoder.run(feed);
                    if (previous != null && previous != first) previous.close(); previous = next; if (first == null) first = next;
                    FloatBuffer logits = ((OnnxTensor) next.get("logits").orElseThrow()).getFloatBuffer(); float best = -Float.MAX_VALUE; int selected = 2;
                    for (int id = 2; id < 128004; id++) { float score = logits.get(id); if (score > best) { best = score; selected = id; } }
                    token = selected;
                    if (token == 2) {
                        check(cancelled, deadline); String result = tokenizer.decode(Arrays.copyOf(output, count));
                        if (result.isEmpty()) throw new IllegalArgumentException("离线模型未生成译文，请修改原文后重试。"); return result;
                    }
                    output[count++] = token;
                }
            }
            throw new IllegalArgumentException("译文超过离线模型长度限制，请分成短句翻译。");
        } finally { if (previous != null && previous != first) previous.close(); if (first != null) first.close(); }
    }

    @Override public void close() throws OrtException {
        boundaries = null;
        try { decoder.close(); } finally { encoder.close(); }
    }
}
