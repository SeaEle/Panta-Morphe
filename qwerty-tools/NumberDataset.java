// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.QwertyCorrection.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/**
 * Train on the opportunities left by a frozen recognizer. Compile this with
 * NumberRecovery.java and put the pre-number core first on the class path.
 * Numeric rows contain no strings, source word IDs or regional attributes.
 */
public final class NumberDataset {
    static QwertyCorrection model;
    static final int[] MIX={0,1,2,2,3,3,4,4,5,5,6,7,8,8,8,8,9,9,9,9,9,9,10,11};
    static final String[] TAIL={"まで","から","つ","じ","ごう","ばん","しょう","えん","ねん","おく","わ","の","こ","せん","ぶ","さい","かげつ","かい","きろ","とう","そく","みり","しゅう","れつ"};
    static long[] shard(List<String[]> pool,Path dest,int draws,long seed) throws Exception {
        Random rng=new Random(seed);
        long[] totals=new long[4];
        try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(dest),65536))) {
            while(totals[0]<draws) {
                String[] row=pool.get(rng.nextInt(pool.size()));
                String target=row[0],clean=row[1+rng.nextInt(row.length-1)];
                if(target.length()<4 || clean.length()<6 || clean.length()>18)continue;
                int p=MIX[rng.nextInt(MIX.length)];
                String raw=p<10?NumberBenchmark.mutate(clean,p,rng):"";
                if(raw==null)continue;
                totals[0]++;
                String draft=p<10?AdaptiveBenchmark.draft(raw):target+(1+rng.nextInt(9))+
                        (p==10?TAIL[rng.nextInt(TAIL.length)]:"");
                if(rng.nextBoolean())draft=NumberBenchmark.wide(draft);
                if(!model.extraAllowed(draft,null,RegionalJapanese.ALL))continue;
                String keys=KeyErrors.mixedKeys(draft,true,false);
                if(keys==null || keys.length()<6 || keys.length()>22 || model.englishWord(keys))continue;
                int kana=0;
                for(int j=0;j<draft.length();j++)if(draft.charAt(j)>='ぁ' && draft.charAt(j)<='ゖ')kana++;
                if(kana<2)continue;
                TouchEvidence taps=new TouchEvidence();
                for(int i=0;i<raw.length();i++)taps.tap(raw.charAt(i),(char)0);
                if(model.immediate(Language.JAPANESE,draft,true,true,false,RegionalJapanese.ALL,taps)!=null)continue;
                NumberRecovery s=new NumberRecovery(keys,kana,RomanWeights.NETWORK.scores(keys));
                s.search(model,draft,null);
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
                    boolean right=p<10 && target.equals(candidate);
                    if(right)totals[3]++;
                    out.writeFloat(right?1:0);
                    out.writeFloat(p);out.writeFloat(j);out.writeFloat(count);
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
        int threads=Integer.getInteger("threads",4),parts=Integer.getInteger("parts",32),draws=Integer.getInteger("draws",6000);
        if(parts<4 || parts>64 || draws<100 || threads<1 || threads>32)throw new IllegalArgumentException();
        ExecutorService queue=Executors.newFixedThreadPool(threads);
        List<Future<long[]>> work=new ArrayList<>();
        for(int j=0;j<parts;j++) {
            final int part=j;
            work.add(queue.submit(()->shard(part>=parts-2?val:train,dir.resolve("part"+part+".bin"),draws,919371L+4153L*part)));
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
