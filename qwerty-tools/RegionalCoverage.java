// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;
import dev.mozkey.bridge.meltype.*;
import dev.mozkey.bridge.QwertyCorrection.*;
import java.nio.file.*;
import java.util.*;

/** Same clean centre taps and ideal centre traces for every representative.
 * Enumerate all 20 forms per group, including repeated vowels and short words. */
public final class RegionalCoverage {
    public static void main(String[] args)throws Exception {
        QwertyCorrection model=new QwertyCorrection(DictionaryLoader.fromZipFile(Paths.get(args[0]).toFile()),
                RomanWeights.NETWORK,RomanLargeWeights.NETWORK,false);
        boolean inspect=Boolean.getBoolean("inspect");
        Set<String> unique=new HashSet<>();
        int row=0,idx=0;
        System.out.println("group,n,spellings,unwantedOnExact,tapExactOrOffered,tapAutoWrong,longMarks,longTapHit,traceHits,traceAutoWrong,traceOnCorrect,traceChangedCorrect,alternateOnExactTaps");
        for(String line:Files.readAllLines(Paths.get(args[1]))) {
            String[] fields=line.split(" ");
            if (fields.length!=21) throw new AssertionError();
            int[] sums=new int[12];
            row++;
            for (int i=1;i<fields.length;i++) {
                String word=fields[i];
                unique.add(word);
                sums[0]++;
                if(model.suggest(Language.JAPANESE,word)!=null)sums[2]++;
                String keys=RegionalJapanese.spelling(word,false);
                if(keys==null || !keys.matches("[a-z]+")){if(inspect)System.err.println("no path "+word);continue;}
                sums[1]++;
                String shown=AdaptiveBenchmark.draft(keys);
                TouchEvidence taps=new TouchEvidence();
                for(char c:keys.toCharArray())taps.tap(c,(char)0);
                Match hit=model.suggest(Language.JAPANESE,shown,true,true,null,false,RegionalJapanese.ALL,taps);
                boolean handled=word.equals(shown) || NeuralBenchmark.has(hit,word);
                if(word.equals(shown) && hit!=null) sums[11]++;
                if(handled)sums[3]++;
                else if(inspect)System.err.println("tap "+word+" "+keys+" "+shown+" "+TouchBenchmark.describe(hit));
                if(hit!=null && hit.confident && !word.equals(hit.value))sums[4]++;
                if(word.indexOf('ー')>=0) {
                    sums[5]++;
                    if(handled)sums[6]++;
                }
                float[] centers=TraceBenchmark.centers(idx++);
                float[] stroke=TraceBenchmark.stroke(keys,0,centers,new Random(135137L+keys.hashCode()));
                Match g=JapaneseGlide.predict(model,"にほんご",null,stroke,centers);
                if(NeuralBenchmark.has(g,word))sums[7]++;
                else if(inspect) System.err.println("trace "+word+" "+keys+" "+TouchBenchmark.describe(g));
                if(g!=null&&g.confident&& !g.value.equals(word))sums[8]++;
                Match right=JapaneseGlide.predict(model,word,new String[]{word},stroke,centers);
                if(right!=null && !word.equals(right.value)) {
                    sums[9]++;
                    if(right.confident)sums[10]++;
                }
            }
            System.out.print(fields[0]);
            for(int x:sums)System.out.print(","+x);
            System.out.println();
        }
        if (row!=47)throw new AssertionError();
        System.err.println("unique="+unique.size());
    }
}
