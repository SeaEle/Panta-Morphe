// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.QwertyCorrection.Language;
import dev.mozkey.bridge.QwertyCorrection.Match;
import java.io.BufferedOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Paths;

/** Internal runner for compare_generation.py. A byte of flags per synthetic case,
 * with no text or model outputs. The Python driver prints only aggregate counts. */
public final class GenerationEval {
    private static RomanNet primary, secondary;
    private static int flags;

    // Injected only into the evaluation copy of RomanNet.scores().
    static void invoked(RomanNet net) {
        if (net == primary) flags |= 64;
        else if (net == secondary) flags |= 128;
        else throw new IllegalStateException("Unexpected model");
    }

    public static void main(String[] args) throws Exception {
        String mode = args[3];
        boolean lite = "lite".equals(mode);
        primary = lite ? RomanLiteWeights.NETWORK : RomanWeights.NETWORK;
        switch (mode) {
            case "lite": case "standard": break;
            case "full": secondary = RomanLargeWeights.NETWORK; break;
            case "new-lite": primary = new RomanNet(Files.readAllBytes(Paths.get(args[4]))); break;
            case "new-full": secondary = new RomanNet(Files.readAllBytes(Paths.get(args[4]))); break;
            default: throw new IllegalArgumentException(mode);
        }
        if (primary == null || primary.lite && !lite || mode.endsWith("full") &&
                (secondary == null || secondary.lite)) throw new IllegalStateException("Missing model");
        QwertyCorrection model = new QwertyCorrection(
                DictionaryLoader.fromZipFile(new File(args[0])), primary, secondary, false);
        try (BufferedOutputStream output = new BufferedOutputStream(System.out)) {
            for (int set = 1; set <= 2; set++) {
                for (String row : Files.readAllLines(Paths.get(args[set]))) {
                    String[] f = row.split("\t");
                    String label = f[0], target = f[1], taps = f[3];
                    boolean literal = label.equals("clean") || label.equals("compound")
                            || label.startsWith("guard-");
                    String draft = literal ? target : AdaptiveBenchmark.draft(taps);
                    TouchEvidence hints = null;
                    if (!literal) {
                        hints = new TouchEvidence();
                        for (int i = 0; i < taps.length(); i++) hints.tap(taps.charAt(i), (char) 0);
                    }
                    boolean need = !draft.equals(target) && !label.equals("prefix");
                    flags = need ? 1 : 0;
                    Match m = model.suggest(Language.JAPANESE, draft, true, true, null, lite,
                            RegionalJapanese.ALL, hints);
                    if (m != null) {
                        flags |= 2;
                        if (need) {
                            if (target.equals(m.value)) flags |= 4 | 8 | 16;
                            else if (target.equals(m.alternative)) flags |= 8 | 16;
                            else if (target.equals(m.reserve) || target.equals(m.extra)) flags |= 16;
                        }
                        if (m.confident && !m.value.equals(need ? target : draft)) flags |= 32;
                    }
                    output.write(flags);
                }
            }
        }
    }
}
