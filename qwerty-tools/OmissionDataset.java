// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;
import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.QwertyCorrection.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** Local, synthetic generator. Only numeric features and labels are exported.
 * A separate copy of the recognizer exposes a training callback. */
public final class OmissionDataset {
    private static final int[] MIX={0,0,1,1,1,1,2,2,2,2,4,5,5,6,6,6,6,6,6,7,8,8,
        9,9,10,10,11,11,12,12,12,12,13,13,13,13,13,13,13,13,14,14,14,14,14,14,14,14,15,15,
        16,16,16,17,17,17,18,18,18,19,20,21};
    private static final ThreadLocal<OmissionInput> local=new ThreadLocal<>();
    private static QwertyCorrection model;
    static OmissionInput take() {
        OmissionInput v=local.get();
        local.remove();
        return v;
    }
    static void capture(RomanRank.Evidence e,Match base) {
        local.set(e.omissions(base));
    }
    static String mutate(String key,int p,List<String[]> pool,Random r) {
        if(p==11)return key+pool.get(r.nextInt(pool.size()))[1];
        if(p==16)return RankDataset.mutate(RankDataset.mutate(key,14,r),0,r);
        if(p==17)return RankDataset.mutate(RankDataset.mutate(key,6,r),0,r);
        if(p==18)return RankDataset.mutate(RankDataset.mutate(key,1,r),5,r);
        if(p==19)return key+new String[]{"masita","desu","dane","kana","dakedo","yone","nara","imasu"}[r.nextInt(8)];
        if(p==20)return key.substring(0,key.length()-1-r.nextInt(4));
        if(p==21)return DriftBenchmark.sample(key,0,r);
        return RankDataset.mutate(key,p,r);
    }
    static long[] shard(List<String[]> pool,Path file,int draws,int part)throws Exception {
        Random r=new Random(6780421L+31337L*part);
        long[] totals=new long[6];
        try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file),65536))) {
            while(totals[0]<draws) {
                String[] row=pool.get(r.nextInt(pool.size()));
                String target=row[0],clean=row[1+r.nextInt(row.length-1)];
                if(target.length()<4 || clean.length()<6 || clean.length()>18)continue;
                int p=MIX[r.nextInt(MIX.length)];
                String raw=mutate(clean,p,pool,r);
                if(raw==null || raw.length()>22)continue;
                String draft=AdaptiveBenchmark.draft(raw);
                boolean negative=p==9 || p==10 || p==11 || p==19 || p==20;
                if(!negative && draft.equals(target))continue;
                totals[0]++;
                if(!model.extraAllowed(draft,null,RegionalJapanese.ALL))continue;
                TouchEvidence taps=new TouchEvidence();
                for(int j=0;j<raw.length();j++)taps.tap(raw.charAt(j),(char)0);
                local.remove();
                Match m=model.suggest(Language.JAPANESE,draft,true,true,null,false,RegionalJapanese.ALL,taps);
                OmissionInput input=local.get();
                local.remove();
                if(input==null)continue;
                totals[1]++;
                boolean existing=negative || OmissionInput.shown(m,target);
                for(int i=0;i<input.size;i++) {
                    float[] f=input.features(i);
                    if(f==null)continue;
                    boolean right=!existing && target.equals(input.word(i));
                    if(right)totals[3]++;
                    if(existing)totals[4]++;
                    if(f[103]>0)totals[5]++;
                    out.writeFloat(right?1:0);
                    out.writeFloat(negative ? p==9 || p==20 ? 9:10 : existing?30:p);
                    out.writeFloat(i);
                    out.writeFloat(input.size);
                    for(float x:f)out.writeFloat(x);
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
        int threads=Integer.getInteger("threads",4),parts=Integer.getInteger("parts",32),draws=Integer.getInteger("draws",5400);
        if(parts<4 || parts>64 || draws<100 || threads<1 || threads>32)throw new IllegalArgumentException();
        ExecutorService queue=Executors.newFixedThreadPool(threads);
        List<Future<long[]>> work=new ArrayList<>();
        for(int j=0;j<parts;j++) {
            final int part=j;
            work.add(queue.submit(()->shard(part>=parts-2?val:train,dir.resolve("part"+part+".bin"),draws,part)));
        }
        queue.shutdown();
        long[] total=new long[6];
        for(int j=0;j<parts;j++) {
            long[] r=work.get(j).get();
            System.out.println("part="+j+" "+Arrays.toString(r));
            for(int k=0;k<6;k++)total[k]+=r[k];
        }
        System.out.printf(Locale.ROOT,"train=%d val=%d draws=%d eligible=%d rows=%d positive=%d negativeControlRows=%d teacher=%d%n",
                train.size(),val.size(),total[0],total[1],total[2],total[3],total[4],total[5]);
    }
}
