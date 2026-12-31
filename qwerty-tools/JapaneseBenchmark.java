// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.meltype.RomajiDetector;
import java.io.File;
import java.util.*;

/** Fixed, synthetic paired benchmark. Same program runs against both extension JARs. */
public final class JapaneseBenchmark {
    static final RomajiDetector roman = new RomajiDetector();
    static final String[] rows = {"qwertyuiop","asdfghjkl","zxcvbnm"};
    static String kana(String keys) {
        RomajiDetector.RomajiAnalysis a = roman.analyzeWord(keys);
        return a.isValid && a.partial.isEmpty() ? a.kana : roman.convertLenient(keys, true);
    }
    static char near(char c, Random rng) {
        for (String row : rows) {
            int x = row.indexOf(c);
            if (x >= 0) return row.charAt(x == 0 || (x + 1 < row.length() && rng.nextBoolean()) ? x+1 : x-1);
        }
        throw new AssertionError();
    }
    static String mutate(String keys, int kind, Random rng) {
        StringBuilder b = new StringBuilder(keys);
        int p = rng.nextInt(b.length());
        if (kind == 0 || kind == 2) b.deleteCharAt(p);
        if (kind == 3) b.insert(p,b.charAt(p));
        int changes = kind == 1 ? 2 : kind == 2 ? 1 : kind == 4 ? 3 : 0;
        Set<Integer> used = new HashSet<>();
        while (used.size() < changes) {
            int i = rng.nextInt(b.length());
            if (used.add(i)) b.setCharAt(i, near(b.charAt(i),rng));
        }
        return b.toString();
    }
    public static void main(String[] args) throws Exception {
        DictionaryLoader d = DictionaryLoader.fromZipFile(new File(args[0]));
        QwertyCorrection q = new QwertyCorrection(d);
        Set<String> lex = new TreeSet<>(DictionaryLoader.parseWords(d.read("japanese.txt")));
        String[] label = {"missing","two-neighbors","missing-and-neighbor","duplicate","three-neighbors","clean"};
        System.out.println("case,total,first,inChoices,autoCorrect,autoWrong,otherOffer");
        for (int k = 0; k < label.length; k++) {
            Random rng = new Random(8392L + k);
            int total=0, first=0, shown=0, automatic=0, wrong=0, other=0;
            for (String s : lex) {
                if (s.length() < (k == 4 ? 10 : 6) || s.length() > 24) continue;
                String target = kana(s);
                if (!target.matches("[ぁ-ゖ]+")) continue;
                String input = kana(mutate(s, k, rng));
                if (k != 5 && input.equals(target)) continue;
                total++;
                QwertyCorrection.Match m = q.suggest(QwertyCorrection.Language.JAPANESE, input);
                if (m == null) continue;
                if (m.value.equals(target)) first++;
                if (m.value.equals(target) || target.equals(m.alternative)) shown++;
                else other++;
                if (m.confident) {
                    if (m.value.equals(target)) automatic++;
                    else {
                        wrong++;
                        if (System.getProperty("inspect") != null)
                            System.err.println(label[k]+" "+s+" "+input+" -> "+m.value);
                    }
                }
            }
            System.out.println(label[k]+","+total+","+first+","+shown+","+automatic+","+wrong+","+other);
        }
    }
}
