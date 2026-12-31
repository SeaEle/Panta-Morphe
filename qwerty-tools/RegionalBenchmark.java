// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.*;
import dev.mozkey.bridge.QwertyCorrection.*;
import java.io.File;
import java.nio.file.*;
import java.util.*;

/** Public regional expressions only. Same fixed synthetic edits in all variants. */
public final class RegionalBenchmark {
    private static final String[] CASES={"clean","missing","near","two-near","gap-near","transpose","digit","repeat"};
    private static final boolean AUDIT=Boolean.getBoolean("audit");
    private static final int SKIP=Integer.getInteger("skip",0);
    private static final Map<String,Integer> reasons=new TreeMap<>();
    private static void audit(QwertyCorrection model,String label,String word,String bad,String shown,Match m) {
        Match d=model.regional.lookup(shown);
        String key=RomajiDetector.lettersForReading(shown,false);
        String reason=model.knownReading(shown) || model.regional.exact(shown) ? "known" :
                model.protectedForm(shown) ? "protected" : d!=null && NeuralBenchmark.has(d,word) ? "full" :
                key==null ? "invalid" : shown.length()<3 ? "short" :
                RomajiDetector.lettersForReading(word,false).startsWith(key) ? "prefix" :
                key.length()<7 ? "shortKeys" : !key.equals(bad) ? "changed" :
                d!=null ? "other" : "distance";
        int n=reasons.merge(label+" "+reason,1,Integer::sum);
        if (n<=2 && Boolean.getBoolean("examples"))
            System.err.println(label+" "+reason+" "+word+" "+bad+" "+shown+" "+key+" => "+
                    (m==null?"-":m.value+" / "+m.alternative));
    }
    private static String mutate(String key,int profile,Random random) {
        if(profile==0) return key;
        if(profile==1) return JapaneseBenchmark.mutate(key,0,random);
        if(profile==2) return NeuralBenchmark.mutate(key,0,random);
        if(profile==3) return JapaneseBenchmark.mutate(key,1,random);
        if(profile==4) return JapaneseBenchmark.mutate(key,2,random);
        if(profile==5) {
            int i=random.nextInt(key.length()-1);
            while (key.charAt(i)==key.charAt(i+1)) i=(i+1)%(key.length()-1);
            return key.substring(0,i)+key.charAt(i+1)+key.charAt(i)+key.substring(i+2);
        }
        if(profile==6) return AdaptiveBenchmark.alter(key,0,random);
        return JapaneseBenchmark.mutate(key,3,random);
    }
    public static void main(String[] args) throws Exception {
        QwertyCorrection model=new QwertyCorrection(DictionaryLoader.fromZipFile(new File(args[0])),RomanWeights.NETWORK,
                Boolean.getBoolean("staged") ? RomanLargeWeights.NETWORK : null,false);
        System.err.println("pool="+model.regional.words.size());
        List<String> groups=Files.readAllLines(Paths.get(args.length>2?args[2]:"qwerty-tools/regions.txt"));
        System.out.println("mode,region,case,n,first,candidate,incorrectOnly,autoWrong");
        for(String dialect:args[1].split(",")) {
            for(String line:groups) {
                List<String> words=new ArrayList<>(Arrays.asList(line.split(" ")));
                String region=words.remove(0);
                if (System.getProperty("groups")!=null &&
                        !Arrays.asList(System.getProperty("groups").split(",")).contains(region)) continue;
                Collections.sort(words);
                Collections.shuffle(words,new Random(529041L));
                if (SKIP<0 || SKIP>words.size()) throw new IllegalArgumentException("skip");
                for (int profile=0;profile<CASES.length;profile++) {
                    Random random=new Random(37213L+profile+Long.getLong("seed",529041L));
                    int n=0,correct=0,hits=0,misses=0,wrong=0,eligible=0;
                    for (String word:words) {
                        String keys=RomajiDetector.lettersForReading(word,false);
                        if (profile!=0 && (keys==null || keys.length()<6 || keys.length()>24 || !keys.matches("[a-z]+"))) continue;
                        if (profile!=0 && eligible++<SKIP) continue;
                        String bad=profile==0 ? word : mutate(keys,profile,random);
                        if (bad==null) continue;
                        String shown=profile==0 ? word : AdaptiveBenchmark.draft(bad);
                        if (profile!=0 && word.equals(shown)) continue;
                        TouchEvidence touch=null;
                        if(profile!=0 && Boolean.getBoolean("taps")) {
                            touch=new TouchEvidence();
                            for(int j=0;j<bad.length();j++) touch.tap(bad.charAt(j),(char)0);
                        }
                        Match m=model.suggest(Language.JAPANESE,shown,true,true,null,false,dialect,touch);
                        if(Boolean.getBoolean("dump") && profile!=0)
                            System.err.println(region+"\t"+CASES[profile]+"\t"+bad+"\t"+shown+"\t"+word+"\t"+
                                    (m==null ? "-" : m.value)+"\t"+(m==null ? "-" : m.alternative)+"\t"+
                                    (m!=null && m.confident?"A":"-")+"\t"+(NeuralBenchmark.has(m,word)?"1":"0"));
                        if (AUDIT && profile!=0 && (m==null || !NeuralBenchmark.has(m,word)))
                            audit(model,CASES[profile],word,bad,shown,m);
                        n++;
                        if(m!=null) {
                            if(word.equals(m.value)) correct++;
                            if(NeuralBenchmark.has(m,word)) hits++;
                            else misses++;
                            if(m.confident && !word.equals(m.value)) {
                                wrong++;
                                if (wrong<=3) System.err.println("wrong "+word+" "+bad+" "+shown+" => "+m.value);
                            }
                        }
                        if (profile>0 && n==Integer.getInteger("samples",6)) break;
                    }
                    System.out.println(dialect+","+region+","+CASES[profile]+","+n+","+correct+","+hits+","+misses+","+wrong);
                }
            }
        }
        if (AUDIT) System.err.println(reasons);
    }
}
