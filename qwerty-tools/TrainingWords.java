// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.meltype.RomajiDetector;
import java.io.File;
import java.util.*;

/** Prepare only the bundled lexicon. The input is the project's meltype_dict.zip. */
public final class TrainingWords {
    static final RomajiDetector IME=new RomajiDetector();
    static final Map<String,Set<String>> words=new TreeMap<>();
    static void add(String kana,String keys) {
        if(keys==null || keys.length()<4 || keys.length()>24 || !keys.matches("[a-z]+")) return;
        RomajiDetector.RomajiAnalysis parsed=IME.analyzeWord(keys);
        if (!parsed.isValid || !parsed.partial.isEmpty() || !parsed.kana.equals(kana)) return;
        words.computeIfAbsent(kana,unused -> new TreeSet<>()).add(keys);
    }
    public static void main(String[] args) throws Exception {
        DictionaryLoader data=DictionaryLoader.fromZipFile(new File(args[0]));
        for(String name:new String[]{"readings.txt","readings-rare.txt","readings-extra.txt","phrases.txt","katakana.txt"}) {
            for(String s:DictionaryLoader.dataLines(data.read(name))) {
                int cut=s.indexOf('\t');
                String kana=(cut<0 ? s : s.substring(0,cut)).trim();
                if (kana.length()<3 || !kana.matches("[ぁ-ゖ]+")) continue;
                add(kana,RomajiDetector.lettersForReading(kana,false));
                add(kana,RomajiDetector.lettersForReading(kana,true));
            }
        }
        for (String s:DictionaryLoader.parseWords(data.read("japanese.txt"))) add(IME.analyzeWord(s).kana,s);
        for(Map.Entry<String,Set<String>> e:words.entrySet())
            System.out.println(e.getKey()+"\t"+String.join(" ",e.getValue()));
    }
}
