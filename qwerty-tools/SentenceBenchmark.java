// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;
import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.QwertyCorrection.Match;
import static dev.mozkey.bridge.QwertyCorrection.Language.JAPANESE;
import java.nio.file.*;
import java.util.*;

/** Fixed standalone v. sentence comparison, no editor, learned data, or raw inputs from a phone. */
public final class SentenceBenchmark {
    static final String[][] PREFIX={{"",""},{"今日も","きょうも"},{"明日は","あしたは"},{"私の","わたしの"},
        {"会議では","かいぎでは"},{"来週から","らいしゅうから"},{"はい、","はい、"},{"あしたは","あしたは"},
        {"ともだちに","ともだちに"},{"学校へ","がっこうへ"},{"家族と","かぞくと"},{"じかんが","じかんが"}};
    static final String[] LABELS={"near","missing","gap-side","digit","repeat","two-near","clean"};
    static final class Stats {
        int total,routed,old,now,first,gained,lost,wrongOld,wrong,auto,keep,fail,miss,automaticBefore;
        void record(boolean sentence,String surface,String target,JapaneseTail span,Match before,Match after,boolean clean) {
            total++;
            if (span!=null) routed++;
            boolean a=NeuralBenchmark.has(before,target),b=NeuralBenchmark.has(after,target);
            if (a) old++;
            if (b) now++;
            if(after!=null && after.value.equals(target)) first++;
            if(!a && b) gained++;
            if(a && !b) lost++;
            if(!a && before!=null) wrongOld++;
            if(!b && after!=null) wrong++;
            if(before!=null && before.confident && !target.equals(before.value)) automaticBefore++;
            if(after!=null && after.confident && !target.equals(after.value)) auto++;
            if(sentence && after!=null) {
                if(after.value.startsWith(surface) && (after.alternative==null || after.alternative.startsWith(surface))) keep++;
                else {
                    fail++;
                    if(Boolean.getBoolean("examples"))
                        System.err.println("prefix "+surface+" "+target+" "+(span==null ? "-":span.prefix)+
                            " "+TouchBenchmark.describe(after));
                }
            }
            if (Boolean.getBoolean("examples") && (a && !b || clean && after!=null) && miss++<4)
                System.err.println(target+" "+(span==null ? "-" : span.prefix+"/"+span.reading)+" "+TouchBenchmark.describe(before)+" => "+TouchBenchmark.describe(after));
        }
        public String toString() {
            return total+","+routed+","+old+","+now+","+first+","+gained+","+lost+","+wrongOld+","+wrong+","+automaticBefore+","+auto+","+keep+","+fail;
        }
    }

    public static void main(String[] args) throws Exception {
        QwertyCorrection model=new QwertyCorrection(DictionaryLoader.fromZipFile(Paths.get(args[0]).toFile()),
                RomanWeights.NETWORK,RomanLargeWeights.NETWORK,false);
        List<String> rows=new ArrayList<>(Files.readAllLines(Paths.get(args[1])));
        long seed=Long.getLong("seed",13923109L);
        Collections.shuffle(rows,new Random(seed));
        int samples=Integer.getInteger("samples",360);
        System.out.println("scope,profile,n,routed,baseline,hits,first,gained,lost,wrongBefore,wrongOnly,autoWrongBefore,autoWrong,preserved,unpreserved");
        for (int profile=0;profile<7;profile++) {
            Random rng=new Random(seed+profile);
            Stats solo=new Stats(),mixed=new Stats();
            for(String line:rows) {
                String[] f=line.split("\t");
                String target=f[0],key=f[1].split(" ")[0];
                if(key.length()<6 || key.length()>16 || target.length()<4) continue;
                String typed=NeuralBenchmark.mutate(key,profile,rng);
                if(typed==null) continue;
                String draft=profile==6?target:AdaptiveBenchmark.draft(typed);
                if (target.equals(draft) && profile!=6) continue;
                for(int pass=0;pass<=1;pass++) {
                    int idx=pass==0 ? 0 : 1+mixed.total%(PREFIX.length-1);
                    String surface=PREFIX[idx][0],phonetic=PREFIX[idx][1];
                    String shown=surface+draft,input=phonetic+draft;
                    boolean converted=!input.equals(shown);
                    Match original=model.immediate(JAPANESE,shown,true,true,false,"all",null);
                    Match immediate=converted?model.immediate(JAPANESE,input,true,true,false,"all",null):original;
                    boolean preserved=converted && original!=null && original.value.startsWith(surface);
                    Match baseline=preserved ? new Match(original.value,original.alternative,false) :
                            model.suggest(JAPANESE,input);
                    if (converted && baseline!=null && baseline.confident)
                        baseline=new Match(baseline.value,baseline.alternative,false);
                    JapaneseTail tail=JapaneseTail.locate(model,shown,input,"all",null);
                    Match now=baseline;
                    if (tail!=null && tail.protect()) now=null;
                    else if (tail!=null && !tail.known && !preserved &&
                            (tail.routeFirst(immediate) || immediate==null && baseline==null))
                        now=tail.join(model.suggest(JAPANESE,tail.reading));
                    else tail=null;
                    if (Boolean.getBoolean("examples") && pass!=0 && now!=null && !now.value.startsWith(surface))
                        System.err.println("before "+shown+" "+input+" "+TouchBenchmark.describe(immediate));
                    (pass==0?solo:mixed).record(pass!=0,surface,surface+target,tail,baseline,now,profile==6);
                }
                if(mixed.total>=samples) break;
            }
            if(mixed.total!=samples) throw new AssertionError();
            System.out.println("word,"+LABELS[profile]+","+solo);
            System.out.println("sentence,"+LABELS[profile]+","+mixed);
        }
    }
}
