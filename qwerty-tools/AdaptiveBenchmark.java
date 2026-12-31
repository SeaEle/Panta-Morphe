// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.meltype.RomajiDetector;
import java.io.File;
import java.util.*;

/** Fixed mutations in key space followed by the same kana composer in both builds. */
public final class AdaptiveBenchmark {
    static final String TOP = "qwertyuiop", DIGITS = "1234567890";
    static final String[] ROWS = {TOP,"asdfghjkl","zxcvbnm"};
    static final String[] CASES = {"digit","wide-digit","digit-and-gap","digit-diagonal","two-gaps",
        "vowel-gaps","four-right","gap-and-two-adjacent","clean"};
    static final RomajiDetector roman = new RomajiDetector();

    static String draft(String keys) {
        RomajiDetector.TokenizedInput t = roman.tokenize(keys, false);
        StringBuilder s = new StringBuilder();
        for (RomajiDetector.CompositionUnit unit : t.units) s.append(unit.kana);
        return s.append(t.pending).toString();
    }

    static String alter(String keys, int k, Random rng) {
        char[] letters = keys.toCharArray();
        ArrayList<Integer> indices = new ArrayList<>();
        for (int i=0; i<letters.length; i++) indices.add(i);
        Collections.shuffle(indices, rng);
        if (k < 4) {
            indices.removeIf(i -> TOP.indexOf(letters[i]) < 0);
            if (indices.isEmpty()) return null;
            int i=indices.get(0), x=TOP.indexOf(letters[i]);
            if (k==3) x+= x==0 || (x<9 && rng.nextBoolean()) ? 1 : -1;
            letters[i]=(char)(DIGITS.charAt(x)+(k==1 ? 0xfee0 : 0));
            if (k==2) {
                int skip=rng.nextInt(letters.length-1);
                letters[skip>=i ? skip+1 : skip]=0;
            }
        } else if (k==4 || k==5) {
            if (k==5) indices.removeIf(i -> "aiueo".indexOf(letters[i]) < 0);
            if (indices.size()<2) return null;
            letters[indices.get(0)]=0;
            letters[indices.get(1)]=0;
        } else if (k==6 || k==7) {
            int n=k==6?4:2;
            if (k==7) letters[indices.remove(0)]=0;
            for (int i:indices) {
                for (String row:ROWS) {
                    int x=row.indexOf(letters[i]);
                    if (x<0 || (k==6 && x+1==row.length())) continue;
                    int d=k==6 || x==0 || (x+1<row.length() && rng.nextBoolean()) ? 1 : -1;
                    letters[i]=row.charAt(x+d);
                    n--;
                    break;
                }
                if (n==0) break;
            }
            if (n>0) return null;
        }
        return new String(letters).replace("\0","");
    }

    public static void main(String[] args) throws Exception {
        DictionaryLoader data=DictionaryLoader.fromZipFile(new File(args[0]));
        QwertyCorrection model=new QwertyCorrection(data);
        TreeSet<String> words=new TreeSet<>(DictionaryLoader.parseWords(data.read("japanese.txt")));
        System.out.println("case,total,first,inChoices,autoCorrect,autoWrong,otherOffer");
        for (int k=0; k<CASES.length; k++) {
            int n=0,first=0,hits=0,auto=0,wrong=0,other=0;
            Random rng=new Random(512871L+(k==1 ? 0 : k));
            for (String s:words) {
                if (s.length()<(k<4 || k==8 ? 6 : 8) || s.length()>24 || !s.matches("[a-z]+")) continue;
                String target=JapaneseBenchmark.kana(s);
                if (!target.matches("[ぁ-ゖ]+")) continue;
                String bad=alter(s,k,rng);
                if (bad==null) continue;
                String shown=draft(bad);
                if (k!=8 && shown.equals(target)) continue;
                if (k==8) shown=target;
                n++;
                QwertyCorrection.Match m=model.suggest(QwertyCorrection.Language.JAPANESE,shown);
                if (m==null) continue;
                if (target.equals(m.value)) first++;
                if (target.equals(m.value) || target.equals(m.alternative)) hits++;
                else other++;
                if (m.confident) {
                    if (target.equals(m.value)) auto++;
                    else {
                        wrong++;
                        if (System.getProperty("inspect")!=null)
                            System.err.println(CASES[k]+" "+s+" "+shown+" -> "+m.value);
                    }
                }
            }
            System.out.println(CASES[k]+","+n+","+first+","+hits+","+auto+","+wrong+","+other);
        }
    }
}
