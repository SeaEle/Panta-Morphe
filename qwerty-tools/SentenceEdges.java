// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;
import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.meltype.RomajiDetector;
import static dev.mozkey.bridge.QwertyCorrection.*;
import java.nio.file.*;
import java.util.*;

/** Paired measurement conditioned on a correctly detected last-word boundary.
 * Report excluded boundaries separately. No history, UI capture or device data.
 */
public final class SentenceEdges {
    public static void main(String[] args) throws Exception {
        QwertyCorrection model=new QwertyCorrection(DictionaryLoader.fromZipFile(Paths.get(args[0]).toFile()),
                RomanWeights.NETWORK,RomanLargeWeights.NETWORK,false);
        List<String> data=new ArrayList<>(Files.readAllLines(Paths.get(args[1])));
        long seed=Long.getLong("seed",131520L);
        Collections.shuffle(data,new Random(seed));
        int size=Integer.getInteger("samples",200);
        System.out.println("profile,n,routed,usedHints,withoutHints,withHints,gained,lost,wrongOnly,autoChanged,prefixChanged");
        for(int kind:new int[]{0,2,3,4,5,6,7,8,9,10}) {
            Random r=new Random(seed+kind);
            int n=0,routed=0,evidence=0,before=0,after=0,lost=0,gained=0,wrong=0,auto=0,changed=0;
            for(String line:data) {
                String[] fields=line.split("\t");
                String word=fields[0],keys=fields[1].split(" ")[0];
                if(word.length()<4 || keys.length()<7 || keys.length()>16 || !keys.matches("[a-z]+") ||
                        !AdaptiveBenchmark.draft(keys).equals(word)) continue;
                String[] pair=MixedTapBenchmark.alter(keys,kind,r);
                if(pair==null) continue;
                String shown=AdaptiveBenchmark.draft(pair[0]);
                if (kind!=0 && shown.equals(word)) continue;
                String[] prefix=SentenceBenchmark.PREFIX[new int[]{1,2,3,4,5,9,10}[n%7]];
                String left=RomajiDetector.lettersForReading(prefix[1],false);
                TouchEvidence t=MixedTapBenchmark.taps(left+pair[0],left+pair[1],2,new Random(r.nextLong()));
                JapaneseTail span=JapaneseTail.locate(model,prefix[0]+shown,prefix[1]+shown,"all",null);
                if (span!=null && span.marked && span.prefix.equals(prefix[0]) && span.reading.equals(shown)) {
                    routed++;
                    TouchEvidence hints=span.hints(t);
                    if (hints!=null) evidence++;
                    Match base=span.protect()?null:model.suggest(Language.JAPANESE,shown);
                    Match update=span.protect()?null:model.suggest(Language.JAPANESE,shown,true,true,null,false,"all",hints);
                    String target=prefix[0]+word;
                    Match result=span.join(update);
                    boolean prev=NeuralBenchmark.has(span.join(base),target);
                    boolean now=NeuralBenchmark.has(result,target);
                    if(prev) before++;
                    if(now) after++;
                    if(prev && !now) lost++;
                    if(!prev && now) gained++;
                    if(result!=null) {
                        if(!now) wrong++;
                        if(result.confident) auto++;
                        if(!result.value.startsWith(prefix[0]) || result.alternative!=null &&
                                !result.alternative.startsWith(prefix[0])) changed++;
                    }
                }
                if(++n==size) break;
            }
            System.out.println(MixedTapBenchmark.KINDS[kind]+","+n+","+routed+","+evidence+","+before+","+
                    after+","+gained+","+lost+","+wrong+","+auto+","+changed);
            if(n!=size || changed!=0 || auto!=0 || kind==0 && wrong!=0) throw new AssertionError();
        }
    }
}
