// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.meltype.RomajiDetector;
import dev.mozkey.bridge.QwertyCorrection.Language;
import dev.mozkey.bridge.QwertyCorrection.Match;
import java.nio.file.*;
import java.util.*;

/** Compare the frozen network, exact kana composition, and the complete candidate API. */
public final class NeuralBenchmark {
    static String mutate(String keys,int profile,Random r) {
        int i=r.nextInt(keys.length());
        switch(profile) {
            case 0: return keys.substring(0,i)+JapaneseBenchmark.near(keys.charAt(i),r)+keys.substring(i+1);
            case 1: return JapaneseBenchmark.mutate(keys,0,r);
            case 2: return JapaneseBenchmark.mutate(keys,2,r);
            case 3: return AdaptiveBenchmark.alter(keys,0,r);
            case 4: return keys.substring(0,i)+keys.charAt(i)+keys.substring(i);
            case 5: return JapaneseBenchmark.mutate(keys,1,r);
            default: return keys;
        }
    }
    static boolean has(Match m,String s) { return m!=null && (m.value.equals(s) || s.equals(m.alternative)); }
    public static void main(String[] args) throws Exception {
        RomanNet net=args.length>2 ? new RomanNet(Files.readAllBytes(Paths.get(args[2]))) : RomanWeights.NETWORK;
        RomanNet fallback=args.length>3 ? new RomanNet(Files.readAllBytes(Paths.get(args[3]))) :
                Boolean.getBoolean("staged") ? RomanLargeWeights.NETWORK : null;
        DictionaryLoader data=DictionaryLoader.fromZipFile(Paths.get(args[0]).toFile());
        QwertyCorrection model=fallback==null ? new QwertyCorrection(data,net) :
                new QwertyCorrection(data,net,fallback,Boolean.getBoolean("emptyOnly"));
        ArrayList<String> rows=new ArrayList<>(Files.readAllLines(Paths.get(args[1])));
        Collections.shuffle(rows,new Random(924321));
        int skip=Integer.getInteger("skipRows",0);
        if (skip>0) rows.subList(0,skip).clear();
        String[] labels={"neighbor","missing","gap+neighbor","number-row","repeat","two-neighbors","clean"};
        System.out.println("case,n,networkFirst,networkTop20,withoutML,withML,added,removed,extraMissOnly,autoWrong,firstChoice,otherOffer,autoRight");
        for (int profile=0;profile<labels.length;profile++) {
            Random r=new Random(724903L+profile);
            int total=0,a=0,b=0,first=0,beam=0,gained=0,lost=0,wrong=0,wrongAuto=0;
            int top=0,misses=0,correctAuto=0;
            int inspected=0;
            for(String line:rows) {
                inspected++;
                String[] f=line.split("\t"), variants=f[1].split(" ");
                String target=f[0], clean=variants[0];
                if (clean.length()<6 || clean.length()>16 || target.length()<4) continue;
                String typed=mutate(clean,profile,r);
                if (typed==null) continue;
                String shown=profile==6?target:AdaptiveBenchmark.draft(typed);
                if (target.equals(shown) && profile!=6) continue;
                total++;
                RomanNet.Guess[] guesses=net.decode(typed);
                boolean hit=false;
                for (int j=0;j<guesses.length;j++) {
                    for(String s:variants) if (s.equals(guesses[j].keys)) hit=true;
                    if (hit) {
                        if (j==0) first++;
                        beam++;
                        break;
                    }
                }
                Match base=model.suggest(Language.JAPANESE,shown,true,false,null);
                Match ml=model.suggest(Language.JAPANESE,shown);
                boolean old=has(base,target), now=has(ml,target);
                if (ml!=null && ml.value.equals(target)) {
                    top++;
                    if (ml.confident) correctAuto++;
                }
                if (!now && ml!=null) misses++;
                if(old) a++;
                if(now) b++;
                if(!old && now) gained++;
                if(old && !now) lost++;
                if (!now && base==null && ml!=null) wrong++;
                if (ml!=null && ml.confident && !ml.value.equals(target)) wrongAuto++;
                if (System.getProperty("verbose")!=null && ((gained<=3 && now && !old) ||
                        (wrong<=3 && !now && base==null && ml!=null)))
                    System.err.println(labels[profile]+" "+(now ? "hit":"extra")+" "+typed+" "+shown+" -> "+
                       ml.value+" "+ml.alternative+" ("+target+")");
                if (total==Integer.getInteger("samples",600)) break;
            }
            System.out.println(labels[profile]+","+total+","+first+","+beam+","+a+","+b+","+
                gained+","+lost+","+wrong+","+wrongAuto+","+top+","+misses+","+correctAuto);
            if (System.getProperty("auditRows")!=null)
                System.err.println(labels[profile]+" rows "+skip+".."+(skip+inspected-1));
        }
    }
}
