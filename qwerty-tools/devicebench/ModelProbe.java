// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.res.AssetManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Debug;
import android.os.SystemClock;
import dev.mozkey.bridge.QwertyCorrection.Match;
import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.meltype.RomajiDetector;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import org.json.JSONObject;

/** One model configuration per fresh, permissionless instrumentation process. */
public final class ModelProbe extends Instrumentation {
    private String mode;
    private AssetManager assets;
    private final RomajiDetector roman = new RomajiDetector();
    private static volatile float blackhole;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        mode = args.getString("mode");
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            assets = getTargetContext().getAssets();
            result.putString("aggregate", benchmark().toString());
        } catch (Throwable error) {
            // Keep exception details out of the result. Only our code location is relevant.
            String location = "";
            for (StackTraceElement frame : error.getStackTrace()) {
                if (frame.getClassName().startsWith("dev.mozkey.bridge.")) {
                    location = " " + frame;
                    break;
                }
            }
            result.putString("failure", error.getClass().getName() + location);
        }
        finish(Activity.RESULT_OK, result);
    }

    private RomanNet candidate(String asset) throws Exception {
        try (DataInputStream in = new DataInputStream(assets.open(asset))) {
            int bytes = in.available(); // AssetInputStream returns the remaining asset size.
            if (bytes < 8 || bytes > 30_000_000) throw new IllegalArgumentException();
            byte[] raw = new byte[bytes];
            in.readFully(raw);
            return new RomanNet(raw);
        }
    }

    /** Same draft and touch hints as BlindEval. Only synthetic taps enter this process. */
    private final class Sample {
        final String target, draft;
        final TouchEvidence hints;
        final boolean exact, control;

        Sample(String line) {
            String[] parts = line.split("\\t");
            String kind = parts[0], keys = parts[3];
            target = parts[1];
            control = kind.equals("prefix") || kind.equals("clean-taps")
                    || kind.equals("clean") || kind.equals("compound");
            if (kind.equals("clean") || kind.equals("compound")) {
                draft = target;
                hints = null;
            } else {
                RomajiDetector.TokenizedInput t = roman.tokenize(keys, false);
                StringBuilder s = new StringBuilder();
                for (RomajiDetector.CompositionUnit unit : t.units) s.append(unit.kana);
                draft = s.append(t.pending).toString();
                hints = new TouchEvidence();
                for (int i = 0; i < keys.length(); i++) hints.tap(keys.charAt(i), (char)0);
            }
            exact = kind.equals("prefix") || draft.equals(target);
        }

        Match query(QwertyCorrection model, boolean lite) {
            return model.suggest(QwertyCorrection.Language.JAPANESE, draft, true, true,
                    null, lite, RegionalJapanese.ALL, hints);
        }
    }

    private static final class Counts {
        int need, first, hit, autoWrong, exact, changed, extra;
        void add(Sample sample, Match m) {
            if (!sample.control && !sample.exact) {
                need++;
                if (m == null) return;
                boolean correct = sample.target.equals(m.value);
                if (correct) first++;
                if (correct || sample.target.equals(m.alternative)) hit++;
                if (!correct && m.confident) autoWrong++;
            } else if (sample.control && sample.exact) {
                exact++;
                if (m != null) {
                    extra++;
                    if (m.confident && !sample.draft.equals(m.value)) changed++;
                }
            }
        }
        JSONObject results() throws Exception {
            return new JSONObject().put("need", need).put("first", first).put("hit", hit)
                    .put("autoWrong", autoWrong).put("controlExact", exact)
                    .put("extra", extra).put("changed", changed);
        }
    }

    private static final class Timer {
        final long[] wall, cpu;
        int count;
        long start, cpuStart;
        Timer(int size) {
            wall = new long[size];
            cpu = new long[size];
        }
        void begin() {
            cpuStart = Debug.threadCpuTimeNanos();
            start = SystemClock.elapsedRealtimeNanos();
        }
        void end() {
            wall[count] = SystemClock.elapsedRealtimeNanos() - start;
            cpu[count] = Debug.threadCpuTimeNanos() - cpuStart;
            count++;
        }
        private JSONObject stats(long[] values) throws Exception {
            if (count != values.length) throw new IllegalStateException();
            Arrays.sort(values);
            return new JSONObject().put("p50_us", values[(count - 1) / 2] / 1000)
                    .put("p95_us", values[(count * 95 - 1) / 100] / 1000)
                    .put("max_us", values[count - 1] / 1000);
        }
        JSONObject results() throws Exception {
            int slow = 0;
            for (long v : wall) if (v > 35_000_000L) slow++;
            return new JSONObject().put("count", count).put("above35ms", slow)
                    .put("wall", stats(wall)).put("cpu", stats(cpu));
        }
    }

    private static JSONObject forward(RomanNet net) throws Exception {
        // Probe the specific stage separately even when the candidate path can skip it.
        String[] inputs = {"konnichiwa", "arigatougo", "ohayougoza", "yoroshikup"};
        Timer timer = new Timer(32);
        for (int i = -8; i < 32; i++) {
            if (i >= 0) timer.begin();
            float[] scores = net.scores(inputs[i & 3]);
            if (i >= 0) timer.end();
            blackhole = scores[0];
        }
        return timer.results().put("arm64", net.usesArm64());
    }

    private JSONObject benchmark() throws Exception {
        JSONObject out = new JSONObject().put("mode", mode).put("sdk", Build.VERSION.SDK_INT)
                .put("heapMiB", Runtime.getRuntime().maxMemory() / (1024 * 1024));
        ArrayList<Sample> samples = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                assets.open("samples.tsv"), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) samples.add(new Sample(line));
        }
        final int warm = 52;
        boolean lite = mode.equals("lite");
        out.put("baselinePssKiB", Debug.getPss());
        long cold = SystemClock.elapsedRealtimeNanos();
        RomanNet primary = lite ? RomanLiteWeights.NETWORK
                : mode.equals("light") ? candidate("lite.bin") : RomanWeights.NETWORK;
        RomanNet second = mode.equals("full") ? RomanLargeWeights.NETWORK
                : mode.equals("next") ? candidate("full.bin") : null;
        if (primary == null || (mode.equals("full") && second == null)) throw new IllegalStateException();
        long weights = SystemClock.elapsedRealtimeNanos();
        QwertyCorrection model;
        try (InputStream in = assets.open("meltype_dict.zip")) {
            model = new QwertyCorrection(DictionaryLoader.fromZipStream(in), primary, second, false);
        }
        samples.get(0).query(model, lite);
        out.put("weightsLoad_us", (weights - cold) / 1000)
                .put("coldFirst_us", (SystemClock.elapsedRealtimeNanos() - cold) / 1000);
        for (int i = 1; i < warm; i++) samples.get(i).query(model, lite);
        out.put("warmPssKiB", Debug.getPss());
        Timer timer = new Timer(samples.size() - warm);
        Counts count = new Counts();
        for (int i = warm; i < samples.size(); i++) {
            Sample sample = samples.get(i);
            timer.begin();
            Match m = sample.query(model, lite);
            timer.end();
            count.add(sample, m);
        }
        out.put("endPssKiB", Debug.getPss());
        out.put("quality", count.results()).put("query", timer.results());
        out.put("primary", forward(primary));
        if (second != null) out.put("secondary", forward(second));
        return out;
    }
}
