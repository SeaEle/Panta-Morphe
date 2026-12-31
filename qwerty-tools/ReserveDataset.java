// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.*;
import dev.mozkey.bridge.QwertyCorrection.*;
import java.util.*;
import java.nio.file.*;
import java.util.concurrent.*;
import java.io.*;
import java.security.MessageDigest;

/**
 * Build numerical features only from the bundled dictionary training split.
 * Run against the frozen pre-reserve core so that the extra classifier can
 * never supply its own labels. The seed stream is independent of RankDataset.
 */
public final class ReserveDataset {
    static final int[] TYPES={0,0,1,1,1,2,2,2,2,4,5,5,6,6,6,6,7,7,8,8,8,9,9,9,10,10,11,11,
            12,12,12,12,13,13,13,13,13,14,14,14,14,14,14,15,15,15,16,16,17,18};
    static QwertyCorrection model;
    static final RomanRank rank=new RomanRank(Base64.getDecoder().decode(RomanJointWeights.chunks()[0]));

    static String variant(String keys,int type,Random r) {
        if(type<16)return RankDataset.mutate(keys,type,r);
        if(type==16)return JapaneseBenchmark.mutate(RankDataset.mutate(keys,14,r),1,r);
        if(type==17)return JapaneseBenchmark.mutate(RankDataset.mutate(keys,7,r),0,r);
        return JapaneseBenchmark.mutate(RankDataset.mutate(keys,6,r),0,r);
    }
    static long shard(List<String[]> words,Path dst,int draws,int part)throws Exception {
        Random rng=new Random(8901121L+18713L*part);
        int rows=0,positives=0,queries=0;
        try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(
                    Files.newOutputStream(dst,StandardOpenOption.CREATE_NEW),65536))) {
            for(int i=0;i<draws;i++) {
                int type=TYPES[rng.nextInt(TYPES.length)];
                String[] item=words.get(rng.nextInt(words.size()));
                String target=item[0],clean=item[1+rng.nextInt(item.length-1)];
                if(clean.length()<6||clean.length()>18||target.length()<4)continue;
                String keys=variant(clean,type,rng);
                if(keys==null || keys.length()<5 || keys.length()>22 || model.englishWord(keys)) continue;
                String typed=type==10?target+words.get(rng.nextInt(words.size()))[0]:AdaptiveBenchmark.draft(keys);
                if(target.equals(typed) || !model.extraAllowed(typed,null,RegionalJapanese.ALL) ||
                    model.compoundReading(typed)||model.modifierPhrase(typed)||model.shortCompound(typed) ||
                    RomajiDetector.normalizedReading(typed)==null)continue;
                int kana=0;
                TouchEvidence touch=new TouchEvidence();
                for(int k=0;k<typed.length();k++)if(typed.charAt(k)>='ぁ' && typed.charAt(k)<='ゖ')kana++;
                if(kana<2 || typed.length()==kana && keys.length()<6)continue;
                ReadingIndex index=ReadingIndex.INSTANCE;
                int node=index.root;
                for(int j=0;j<keys.length();j++) {
                    char letter=keys.charAt(j);
                    touch.tap(letter,(char)0);
                    if(node>=0)node=index.next(node,letter-'a');
                }
                if(node>=0)continue; // Valid prefixes cannot receive this offer.
                Match base=model.suggest(Language.JAPANESE,typed,true,true,null,false,RegionalJapanese.ALL,touch);
                if(base!=null && (base.confident||base.reserve!=null))continue;
                RomanSearch q=new RomanSearch(model,typed,keys,kana,RomanWeights.NETWORK.scores(keys),null,true,true);
                if(q.size==0)continue;
                ReserveInput features=new ReserveInput(rank,q,base);
                int n=0;
                float[][] batch=new float[features.size][];
                boolean[] y=new boolean[features.size];
                for(int j=0;j<features.size;j++) {
                    float[] x=features.features(j);
                    if(x==null)continue;
                    String value=q.hits[j].word;
                    if(model.preserveCompound(typed,new Match(value,false))==null)continue;
                    batch[n]=x;
                    y[n]=type!=9 && type!=10 && value.equals(target);
                    if(y[n])positives++;
                    n++;
                }
                if(n>0)queries++;
                for(int j=0;j<n;j++) {
                    out.writeFloat(y[j]?1f:0f);
                    out.writeFloat(type);
                    out.writeFloat(j);
                    out.writeFloat(n);
                    for(float v:batch[j])out.writeFloat(v);
                    rows++;
                }
            }
        }
        System.out.printf(Locale.ROOT,"part=%d draws=%d kept=%d rows=%d positives=%d%n",part,draws,queries,rows,positives);
        return rows;
    }
    public static void main(String[] args)throws Exception {
        List<String[]> train=new ArrayList<>();
        MessageDigest sha=MessageDigest.getInstance("SHA-256");
        for(String line:Files.readAllLines(Paths.get(args[1]))) {
            String[] s=line.replace("\uFEFF","").split("[\\t ]");
            byte[] h=sha.digest(s[0].getBytes(java.nio.charset.StandardCharsets.UTF_8));
            long v=(h[0]&255L)+((h[1]&255L)<<8)+((h[2]&255L)<<16)+((h[3]&255L)<<24);
            if(v%100<90)train.add(s);
        }
        if(train.size()!=139704)throw new AssertionError("unexpected training split");
        model=new QwertyCorrection(DictionaryLoader.fromZipFile(new File(args[0])),
                RomanWeights.NETWORK,RomanLargeWeights.NETWORK,false);
        int threads=Integer.getInteger("threads",4),parts=Integer.getInteger("parts",16),draws=Integer.getInteger("draws",10000);
        Path dest=Paths.get(args[2]); Files.createDirectories(dest);
        ExecutorService pool=Executors.newFixedThreadPool(threads);
        List<Future<Long>> work=new ArrayList<>();
        for(int i=0;i<parts;i++) {
            final int part=i;
            work.add(pool.submit(()->shard(train,dest.resolve("part"+part+".bin"),draws,part)));
        }
        pool.shutdown();
        long rows=0;
        for(Future<Long> f:work)rows+=f.get();
        System.out.println("done draws="+draws*parts+" rows="+rows);
    }
}
