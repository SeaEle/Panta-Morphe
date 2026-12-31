// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.*;
import dev.mozkey.bridge.QwertyCorrection.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/**
 * Train on the opportunities left by a frozen recognizer. Compile this with
 * DriftPath.java and put the pre-drift core first on the class path.
 * Numeric rows contain no strings, source word IDs or regional attributes.
 */
public final class DriftDataset {
    static QwertyCorrection model;
    static final int[] MIX={0,0,1,1,2,2,3,3,4,4,4,5,5,6,6,7,7,7,7,7,8,8,
            9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27};
    static String mutate(String clean,int kind,List<String[]> pool,Random rng) {
        if(kind<=8)return DriftBenchmark.sample(clean,kind,rng);
        if(kind==9)return DriftBenchmark.sample(clean,10,rng);
        if(kind==10)return clean+pool.get(rng.nextInt(pool.size()))[1];
        if(kind==11)return clean+RomajiDetector.lettersForReading(
                DriftBenchmark.END[rng.nextInt(DriftBenchmark.END.length)],false);
        if(kind>=12 && kind<=23)return RankDataset.mutate(clean,new int[]{0,1,2,4,5,6,7,8,12,13,14,15}[kind-12],rng);
        if(kind==24)return JapaneseBenchmark.mutate(RankDataset.mutate(clean,6,rng),0,rng);
        if(kind==25)return JapaneseBenchmark.mutate(RankDataset.mutate(clean,6,rng),1,rng);
        if(kind==26)return JapaneseBenchmark.mutate(RankDataset.mutate(clean,8,rng),0,rng);
        return JapaneseBenchmark.mutate(RankDataset.mutate(clean,14,rng),1,rng);
    }
    static long[] shard(List<String[]> pool,Path dest,int draws,long seed) throws Exception {
        Random rng=new Random(seed);
        long[] totals=new long[4];
        TouchModel touch=new TouchModel();
        try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(dest),65536))) {
            while(totals[0]<draws) {
                String[] row=pool.get(rng.nextInt(pool.size()));
                String target=row[0],clean=row[1+rng.nextInt(row.length-1)];
                if(target.length()<4 || clean.length()<8 || clean.length()>18)continue;
                int p=MIX[rng.nextInt(MIX.length)];
                String raw=mutate(clean,p,pool,rng);
                if(raw==null)continue;
                totals[0]++;
                String draft=AdaptiveBenchmark.draft(raw);
                if(!model.extraAllowed(draft,null,RegionalJapanese.ALL) || model.compoundReading(draft) ||
                        model.shortCompound(draft) || model.modifierPhrase(draft))continue;
                String text=RomajiDetector.normalizedReading(draft);
                if(text==null)continue;
                TouchEvidence taps=new TouchEvidence();
                for(char c:raw.toCharArray())taps.tap(c,(char)0);
                String canonical=RomajiDetector.lettersForReading(text,false);
                if(canonical==null || model.englishWord(canonical))continue;
                String alias=touch.spelling(text,taps,canonical);
                String keys=alias!=null && !model.englishWord(alias)?alias:canonical;
                if(keys.length()<5 || keys.length()>19)continue;
                int kana=0;
                for(int j=0;j<draft.length();j++)if(draft.charAt(j)>='ぁ' && draft.charAt(j)<='ゖ')kana++;
                if(kana<2)continue;
                ReadingIndex index=ReadingIndex.INSTANCE;
                int node=index.root;
                for(int i=0;i<keys.length() && node>=0;i++)node=index.next(node,keys.charAt(i)-'a');
                if(node>=0)continue;
                DriftPath s=new DriftPath(model,draft,keys,kana,RomanWeights.NETWORK.scores(keys),null);
                s.search();
                if(s.size==0)continue;
                Match base=model.suggest(Language.JAPANESE,draft,true,true,null,false,RegionalJapanese.ALL,taps);
                if(base!=null && (base.confident || base.reserve!=null))continue;
                int count=0;
                for(int j=0;j<s.size;j++)if(!NumberBenchmark.hit(base,s.hits[j].word))count++;
                if(count==0)continue;
                totals[1]++;
                for(int j=0;j<s.size;j++) {
                    String candidate=s.hits[j].word;
                    if(NumberBenchmark.hit(base,candidate))continue;
                    boolean right=(p<9 || p>=12) && target.equals(candidate);
                    if(right)totals[3]++;
                    out.writeFloat(right?1:0);
                    out.writeFloat(p==11?10:p);out.writeFloat(j);out.writeFloat(count);
                    for(float x:s.features(j,base))out.writeFloat(x);
                    totals[2]++;
                }
            }
        }
        return totals;
    }
    public static void main(String[] args) throws Exception {
        model=new QwertyCorrection(DictionaryLoader.fromZipFile(new File(args[0])),
                RomanWeights.NETWORK,RomanLargeWeights.NETWORK,false);
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        List<String[]> train=new ArrayList<>(),val=new ArrayList<>();
        for(String line:Files.readAllLines(Paths.get(args[1]))) {
            String[] s=line.replace("\uFEFF","").split("[\\t ]+");
            byte[] h=digest.digest(s[0].getBytes(java.nio.charset.StandardCharsets.UTF_8));
            long u=(h[0]&255L)+((h[1]&255L)<<8)+((h[2]&255L)<<16)+((h[3]&255L)<<24);
            if(u%100<90)(u%100<84?train:val).add(s);
        }
        if(train.size()+val.size()!=139704)throw new AssertionError("Training split mismatch");
        Path dir=Paths.get(args[2]);
        Files.createDirectories(dir);
        int threads=Integer.getInteger("threads",4),parts=Integer.getInteger("parts",32),draws=Integer.getInteger("draws",7500);
        if(parts<4 || parts>64 || draws<100 || threads<1 || threads>32)throw new IllegalArgumentException();
        ExecutorService queue=Executors.newFixedThreadPool(threads);
        List<Future<long[]>> work=new ArrayList<>();
        for(int j=0;j<parts;j++) {
            final int part=j;
            work.add(queue.submit(()->shard(part>=parts-2?val:train,dir.resolve("part"+part+".bin"),draws,6102117L+17117L*part)));
        }
        queue.shutdown();
        long[] total=new long[4];
        for(int j=0;j<parts;j++) {
            long[] r=work.get(j).get();
            System.out.println("part="+j+" "+Arrays.toString(r));
            for(int k=0;k<4;k++)total[k]+=r[k];
        }
        System.out.printf(Locale.ROOT,"train=%d val=%d draws=%d eligible=%d rows=%d positive=%d%n",
                train.size(),val.size(),total[0],total[1],total[2],total[3]);
    }
}
