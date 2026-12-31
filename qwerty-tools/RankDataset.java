// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.QwertyCorrection.Language;
import dev.mozkey.bridge.QwertyCorrection.Match;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** Synthetic training only. Each row contains numeric edit evidence and
 * labels. No reading or word identity is used as a feature or exported. */
public final class RankDataset {
    static QwertyCorrection model;
    static final boolean MERGED=Boolean.getBoolean("combined");
    static final boolean WIDE=MERGED || Boolean.getBoolean("wide");
    static final String[] LABELS={"neighbor","missing","gap+neighbor","number-row","repeat",
            "two-neighbors","two-missing","transpose","three-neighbors","partial","compound","far",
            "gap+two-neighbors","two-gaps+neighbor","consecutive-gaps","extra+two-neighbors"};
    static String mutate(String clean,int type,Random r) {
        if (type<6) return NeuralBenchmark.mutate(clean,type,r);
        if (type==6) {
            String a=JapaneseBenchmark.mutate(clean,0,r);
            return JapaneseBenchmark.mutate(a,0,r);
        }
        if (type==7) {
            int i=r.nextInt(clean.length()-1);
            return clean.substring(0,i)+clean.charAt(i+1)+clean.charAt(i)+clean.substring(i+2);
        }
        if (type==8) return JapaneseBenchmark.mutate(clean,4,r);
        if (type==9) return clean.substring(0,clean.length()-1-r.nextInt(Math.min(4,clean.length()-5)));
        if (type==10) return clean;
        if (type==12) return JapaneseBenchmark.mutate(mutate(clean,1,r),1,r);
        if (type==13) return JapaneseBenchmark.mutate(mutate(clean,2,r),0,r);
        if (type==14) {
            int i=r.nextInt(clean.length()-1);
            return clean.substring(0,i)+clean.substring(i+2);
        }
        if (type==15) return JapaneseBenchmark.mutate(mutate(clean,4,r),1,r);
        int i=r.nextInt(clean.length());
        return clean.substring(0,i)+(char)('a'+r.nextInt(26))+clean.substring(i+1);
    }

    static void compare(List<String> rows,int n) {
        Collections.shuffle(rows,new Random(924321));
        System.out.println("profile,n,baseline,eligible,addedFirst,addedTop,possible,extraFirst,rawCandidates,tried");
        for(int profile=0;profile<(WIDE?LABELS.length:12);profile++) {
            if (profile==3) continue;
            int total=0,baseHits=0,eligible=0,first=0,top=0,any=0,wrong=0,count=0,queries=0;
            Random r=new Random(724903L+profile);
            for(String line:rows) {
                String[] f=line.split("\t"), variants=f[1].split(" ");
                String target=f[0], clean=variants[0];
                if (clean.length()<6 || clean.length()>16 || target.length()<4) continue;
                String raw=mutate(clean,profile,r);
                String shown=profile==10 ? target+rows.get(r.nextInt(rows.size())).split("\t")[0] :
                        AdaptiveBenchmark.draft(raw);
                if (target.equals(shown)) continue;
                if (profile==9 || profile==10) target="";
                total++;
                Match m=model.suggest(Language.JAPANESE,shown);
                if (NeuralBenchmark.has(m,target)) baseHits++;
                else if (m==null || !m.confident && m.alternative==null) {
                    eligible++;
                    RomanSearch search=RomanSearch.from(model,RomanWeights.NETWORK,shown,WIDE);
                    if (search!=null) {
                        queries++;
                        int picks=0;
                        for (int j=0;j<search.size;j++) {
                            String w=search.hits[j].word;
                            if (m!=null && w.equals(m.value)) continue;
                            count++;
                            if (w.equals(target)) {
                                any++;
                                if (picks==0) first++;
                                if (picks<(m==null ? 2:1)) top++;
                            } else if (picks==0) wrong++;
                            picks++;
                        }
                    }
                }
                if (total>=n) break;
            }
            System.out.printf(Locale.ROOT,"%s,%d,%d,%d,%d,%d,%d,%d,%d,%d%n",LABELS[profile],total,
                    baseHits,eligible,first,top,any,wrong,count,queries);
        }
    }

    static final int[] TYPES=MERGED ? new int[]{0,0,1,1,1,2,2,2,2,4,5,5,5,6,6,6,6,7,7,8,8,8,9,9,9,9,10,10,10,11,11,
            12,12,12,12,13,13,13,13,14,14,14,14,15,15,15} : WIDE?new int[]{0,1,2,4,5,6,7,8,8,8,8,9,9,10,10,11,11,11,12,12,12,13,13,13,14,14,14,15,15}:new int[]{0,1,1,2,2,2,2,4,5,5,5,6,6,7,7,8,9,9,10,10,11};
    private static RomanSearch combined(String shown,String raw,boolean exact) {
        if (!model.extraAllowed(shown,null,RegionalJapanese.ALL) || KeyErrors.hasNumber(shown)) return null;
        String text=dev.mozkey.bridge.meltype.RomajiDetector.normalizedReading(shown);
        if (text==null) return null;
        String keys=exact ? raw : dev.mozkey.bridge.meltype.RomajiDetector.lettersForReading(text,false);
        if (keys==null || keys.length()<5 || keys.length()>22 || model.englishWord(keys)) return null;
        int kana=0;
        for(int i=0;i<text.length();i++) if (text.charAt(i)>='ぁ' && text.charAt(i)<='ゖ') kana++;
        if (kana==0 || kana==text.length() && keys.length()<6) return null;
        return new RomanSearch(model,shown,keys,kana,RomanWeights.NETWORK.scores(keys),null,true,true);
    }

    static long shard(List<String[]> words,Path file,int draws,int seed) throws Exception {
        Random r=new Random(seed);
        long rows=0;
        try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(
            Files.newOutputStream(file,StandardOpenOption.CREATE_NEW),65536))) {
            for(int sample=0;sample<draws;sample++) {
                int type=TYPES[r.nextInt(TYPES.length)];
                String[] pair=words.get(r.nextInt(words.size()));
                String target=pair[0], clean=pair[1+r.nextInt(pair.length-1)];
                if(clean.length()<(WIDE && !MERGED ? 7:6) || clean.length()>18 || target.length()<4) continue;
                String raw=mutate(clean,type,r);
                if(!WIDE && type==11 && r.nextBoolean()) raw=mutate(raw,2,r);
                String shown=type==10 ? target+words.get(r.nextInt(words.size()))[0] : AdaptiveBenchmark.draft(raw);
                if (target.equals(shown)) continue;
                if (type==9 || type==10) target="";
                RomanSearch search=MERGED ? combined(shown,raw,type!=10 && r.nextBoolean()) :
                        RomanSearch.from(model,RomanWeights.NETWORK,shown,WIDE);
                if(search==null || search.size==0) continue;
                int keep=Math.min(MERGED ? 12 : WIDE ? 8 : 10,search.size);
                for (int j=0;j<keep;j++) {
                    RomanSearch.Hit h=search.hits[j];
                    out.writeFloat(h.word.equals(target) ? 1f:0f);
                    out.writeFloat(type);
                    out.writeFloat(j);
                    out.writeFloat(keep);
                    for(float v:h.features) out.writeFloat(v);
                    out.writeFloat(Math.min(14,search.size));
                    out.writeFloat(j);
                    out.writeFloat(h.prior-search.hits[0].prior);
                    out.writeFloat(search.size==1?12f:Math.min(12f,h.prior-search.hits[j==0?1:0].prior));
                    rows++;
                }
            }
        }
        return rows;
    }

    public static void main(String[] args) throws Exception {
        List<String> rows=Files.readAllLines(Paths.get(args[1]));
        model=new QwertyCorrection(DictionaryLoader.fromZipFile(new File(args[0])),
                RomanWeights.NETWORK,RomanLargeWeights.NETWORK,false);
        if (args.length==2) { compare(rows,Integer.getInteger("samples",600)); return; }
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        List<String[]> train=new ArrayList<>();
        for (String line:rows) {
            String[] s=line.replace("\uFEFF","").split("[\\t ]");
            byte[] h=digest.digest(s[0].getBytes(java.nio.charset.StandardCharsets.UTF_8));
            long u=(h[0]&255L)+((h[1]&255L)<<8)+((h[2]&255L)<<16)+((h[3]&255L)<<24);
            if (u%100<90) train.add(s);
        }
        if (train.size()!=139704) throw new AssertionError("Training split mismatch "+train.size());
        int workers=Integer.getInteger("threads",4), chunks=Integer.getInteger("parts",16);
        int draws=Integer.getInteger("draws",20000);
        Path dest=Paths.get(args[2]);
        Files.createDirectories(dest);
        ExecutorService executor=Executors.newFixedThreadPool(workers);
        List<Future<Long>> work=new ArrayList<>();
        for(int k=0;k<chunks;k++) {
            final int j=k;
            work.add(executor.submit(()->shard(train,dest.resolve("part"+j+".bin"),draws,(MERGED ? 420869 : WIDE ? 210689 : 791104)+4529*j)));
        }
        executor.shutdown();
        long total=0;
        for(int k=0;k<work.size();k++) {
            long n=work.get(k).get();
            total+=n;
            System.out.println("part="+k+" rows="+n);
        }
        System.out.printf(Locale.ROOT,"done train=%d draws=%d rows=%d%n",train.size(),draws*chunks,total);
    }
}
