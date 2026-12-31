// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.RomajiDetector;
import java.util.*;
import java.util.concurrent.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Simulated short strokes and hard negatives, without predictor output,
 * device data or the contents of either evaluation fold. */
public final class BriefDataset {
    static final class Pools {
        final List<String[]> small=new ArrayList<>(),longer=new ArrayList<>();
        final List<List<String[]>> regions=new ArrayList<>();
    }

    static long split(MessageDigest sha,String word) {
        byte[] h=sha.digest(word.getBytes(StandardCharsets.UTF_8));
        return (h[0]&255L)+((h[1]&255L)<<8)+((h[2]&255L)<<16)+((h[3]&255L)<<24);
    }

    static long[] shard(Pools set,Path file,int draws,int part) throws Exception {
        Random r=new Random(47193371L+16739L*part);
        int[] variations={0,0,1,1,2,2,2,3,3,4,5,6,6,6};
        long[] stats=new long[5];
        try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(
                Files.newOutputStream(file,StandardOpenOption.CREATE_NEW),131072))) {
            for(int i=0;i<draws;i++) {
                int c=i%8;
                List<String[]> pool=c<5?set.small:c<7?set.longer:set.regions.get((i/8+part)%47);
                String[] row=pool.get(r.nextInt(pool.size()));
                String keys=row[1];
                int type=variations[r.nextInt(variations.length)];
                if(keys.length()<=2 && (type==4 || type==5))type=3;
                float[] coords=GlideDataset.layout(r),stroke=GlideDataset.path(keys,coords,r,type);
                stats[0]++;
                if(stroke==null || stroke.length<9)continue;
                JapaneseGlide path=new JapaneseGlide(stroke,coords,null);
                BriefPaths.Picks picks=BriefPaths.rank(path,"#",stroke);
                if(picks==null)continue;
                float[][] features=BriefFeatures.inputs(path,picks,stroke);
                if(features==null)continue;
                int used=0;
                for(float[] v:features)if(v!=null)used++;
                if(used==0)continue;
                stats[1]++;
                for(int j=0;j<features.length;j++) {
                    float[] vector=features[j];
                    if(vector==null)continue;
                    boolean right=picks.words[j].equals(row[0]);
                    stats[2]++;
                    if(right)stats[3]++;
                    if(c>=5)stats[4]++;
                    out.writeFloat(right?1:0);out.writeFloat(c<5?type:11);
                    out.writeFloat(j);out.writeFloat(used);
                    for(float x:vector)out.writeFloat(x);
                }
            }
        }
        return stats;
    }

    public static void main(String[] args) throws Exception {
        MessageDigest sha=MessageDigest.getInstance("SHA-256");
        Pools train=new Pools(),val=new Pools();
        for(String line:Files.readAllLines(Paths.get(args[0]))) {
            String[] row=line.split("\t");
            long h=split(sha,row[0])%100;
            if(h>=90)throw new AssertionError("split");
            (h<84?train:val).small.add(row);
        }
        if(train.small.size()+val.small.size()!=1196)throw new AssertionError("training input");
        for(String line:Files.readAllLines(Paths.get(args[1]))) {
            String[] pair=line.replace("\uFEFF","").split("[\t ]+");
            long h=split(sha,pair[0])%100;
            if(h>=90 || pair[1].length()<5 || pair[1].length()>9)continue;
            String shortForm=RomajiDetector.lettersForReading(pair[0],true);
            if(shortForm!=null && shortForm.length()<=4)continue;
            (h<84?train:val).longer.add(pair);
        }
        for(String line:Files.readAllLines(Paths.get(args[2]))) {
            List<String[]> regional=new ArrayList<>(),valid=new ArrayList<>();
            String[] a=line.split(" ");
            for(int i=1;i<a.length;i++) {
                long h=split(sha,a[i])%100;
                if(h>=90)continue;
                String k=RomajiDetector.lettersForReading(a[i],false);
                if(k==null || !k.matches("[a-z]{5,19}"))continue;
                (h<84?regional:valid).add(new String[]{a[i],k});
            }
            if(regional.isEmpty())throw new AssertionError("regional coverage");
            train.regions.add(regional);
            // If a region has no validation word, use a held-out long negative
            // from the validation partition only. Never reuse a training item.
            val.regions.add(valid.isEmpty()?val.longer:valid);
        }
        if(train.regions.size()!=47)throw new AssertionError();
        int threads=Integer.getInteger("threads",3),parts=Integer.getInteger("parts",24),
                draws=Integer.getInteger("draws",4512);
        if(threads<1||threads>12||parts<4||parts>64||draws<376||draws>16000||draws%376!=0)
            throw new AssertionError("configuration");
        Path dir=Paths.get(args[3]);
        Files.createDirectories(dir);
        ExecutorService pool=Executors.newFixedThreadPool(threads);
        List<Future<long[]>> work=new ArrayList<>();
        for(int i=0;i<parts;i++) {
            final int j=i;
            work.add(pool.submit(()->shard(j>=parts-2?val:train,dir.resolve("part"+j+".bin"),draws,j)));
        }
        pool.shutdown();
        long[] totals=new long[5];
        for(int j=0;j<parts;j++) {
            long[] one=work.get(j).get();
            System.out.println("part="+j+" "+Arrays.toString(one));
            for(int k=0;k<5;k++)totals[k]+=one[k];
        }
        System.out.printf(Locale.ROOT,"train=%d val=%d draws=%d eligible=%d rows=%d positive=%d negativeControlRows=%d%n",
                train.small.size(),val.small.size(),totals[0],totals[1],totals[2],totals[3],totals[4]);
    }
}
