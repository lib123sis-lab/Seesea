// SPDX-License-Identifier: LGPL-2.1-or-later
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.fcitx.fcitx5.android.input.voice.SpeechEditor;

public final class EvalBridge {
    public static void main(String[] args) throws Exception {
        var decoder = Base64.getDecoder();
        var encoder = Base64.getEncoder();
        try (var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null; ) {
                var input = new String(decoder.decode(line), StandardCharsets.UTF_8);
                var draft = SpeechEditor.INSTANCE.draft(input, true);
                boolean choice = SpeechEditor.INSTANCE.needsChoice(input, draft);
                System.out.println(choice + "\t" + encoder.encodeToString(draft.getBytes(StandardCharsets.UTF_8)));
            }
        }
    }
}

