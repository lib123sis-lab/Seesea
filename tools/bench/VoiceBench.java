// SPDX-License-Identifier: LGPL-2.1-or-later
import com.k2fsa.sherpa.onnx.*;
import java.nio.file.*;
import java.nio.*;
import android.os.*;
import android.content.res.*;
import android.content.res.loader.*;

/** Run with the synthetic 16 kHz mono WAV. Never touches the microphone or editor. */
public final class VoiceBench {
    public static void main(String[] args) throws Exception {
        int threads = Integer.parseInt(args[0]);
        String dir = args[1];
        byte[] wav = Files.readAllBytes(Paths.get(dir, "g113-integer.wav"));
        ByteBuffer data = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        data.position(12);
        while (data.getInt() != 0x61746164) {
            int n = data.getInt();
            data.position(data.position() + n + (n & 1));
        }
        float[] audio = new float[data.getInt()/2];
        for (int i = 0; i < audio.length; i++) audio[i] = data.getShort()/32768f;
        AssetManager assets = null;
        if (args.length == 3) {
            Resources sys = Resources.getSystem();
            Resources res = new Resources(sys.getAssets(), sys.getDisplayMetrics(), sys.getConfiguration());
            ResourcesLoader loader = new ResourcesLoader();
            loader.addProvider(ResourcesProvider.loadFromApk(ParcelFileDescriptor.open(
                new java.io.File(args[2]), ParcelFileDescriptor.MODE_READ_ONLY)));
            res.addLoaders(loader);
            assets = res.getAssets();
            dir = "voice/sensevoice";
            assets.open(dir+"/tokens.txt").close();
        }
        OfflineRecognizerConfig cfg = new OfflineRecognizerConfig();
        cfg.getFeatConfig().setFeatureDim(80);
        cfg.getFeatConfig().setSampleRate(16000);
        OfflineSenseVoiceModelConfig model = new OfflineSenseVoiceModelConfig();
        model.setModel(dir+"/model.int8.onnx");
        model.setLanguage("auto");
        model.setUseInverseTextNormalization(true);
        cfg.getModelConfig().setTokens(dir+"/tokens.txt");
        cfg.getModelConfig().setNumThreads(threads);
        cfg.getModelConfig().setSenseVoice(model);
        long t = SystemClock.elapsedRealtime();
        OfflineRecognizer r = new OfflineRecognizer(assets,cfg);
        System.out.println("threads="+threads+" loadMs="+(SystemClock.elapsedRealtime()-t));
        try {
            for (int i = 0; i < 4; ++i) {
                long start = SystemClock.elapsedRealtime();
                OfflineStream s = r.createStream();
                try {
                    s.acceptWaveform(audio,16000);
                    r.decode(s);
                    System.out.println("decodeMs="+(SystemClock.elapsedRealtime()-start)+" text="+r.getResult(s).getText());
                } finally { s.release(); }
            }
            Files.readAllLines(Paths.get("/proc/self/status")).stream()
                .filter(line -> line.startsWith("VmHWM")).forEach(System.out::println);
        } finally { r.release(); }
    }
}
