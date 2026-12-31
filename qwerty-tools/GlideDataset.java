// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.meltype.RomajiDetector;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** Synthetic stylus/finger trajectories, generated independently of the
 * evaluation strokes. Binary output contains geometric features only. */
public final class GlideDataset {
    private static QwertyCorrection model;
    private static final List<String> common=new ArrayList<>(),train=new ArrayList<>();
    private static final List<List<String>> regions=new ArrayList<>();
    private static final int[] labels={0,1,1,2,2,2,3,3,4,4,4,5,5,6};
    private static float diff(Random r) {return r.nextFloat()*2-1;}
    static float[] layout(Random r) {
        float[] centers=TraceBenchmark.centers(0);
        float b=diff(r)*.19f-.052f,c=diff(r)*.27f-.12f;
        for(int i=0;i<26;i++) {
            if(centers[i*2+1]>.7f)centers[i*2]+=c/10f;
            else if(centers[i*2+1]>.3f)centers[i*2]+=b/10f;
        }
        return centers;
    }

    static float[] path(String keys,float[] centers,Random r,int type) {
        int n=keys.length();
        int skip=type==4||type==5 ? 1+r.nextInt(n-2) : -1;
        float spread=(type==0?.055f:type==1?.26f:type==4?.14f:.19f)*(.68f+r.nextFloat()*.8f);
        float biasX=diff(r)*spread*.64f,biasY=diff(r)*spread*.64f;
        float rate=1.7f+3.8f*r.nextFloat();
        float[] ax=new float[800],ay=new float[800],time=new float[800];
        float x=0,y=0;
        int used=0;
        for(int i=0;i<n;i++){
            if(i==skip)continue;
            int at=2*(keys.charAt(i)-'a');
            float u=centers[at]*10+biasX+spread*diff(r);
            float v=centers[at+1]*3+biasY+spread*diff(r);
            double length=Math.hypot(x-u,y-v);
            int count=used==0?1:Math.max(2,(int)Math.round(length*rate*(1+.43*diff(r))));
            if(i>0 && keys.charAt(i)==keys.charAt(i-1))count+=r.nextInt(5);
            count=Math.min(count,ax.length-used);
            float ease=.36f+.63f*r.nextFloat();
            float curl=type==0?0f:diff(r)*.043f;
            for(int j=1;j<=count;j++) {
                float t=(float)j/count;
                float q=t*t*(3-2*t)*ease+t*(1-ease),arc=4*q*(1-q)*curl;
                ax[used]=x+(u-x)*q+(v-y)*arc;
                ay[used]=y+(v-y)*q-(u-x)*arc;
                time[used]=5+r.nextInt(11);
                used++;
            }
            x=u;y=v;
        }
        if(used<4)return null;
        boolean curve=type==2 || type==3 || type==5 || type==6;
        int radius=curve ? 1+r.nextInt(4) : 0;
        float loss=type==3 ? .28f+.38f*r.nextFloat() : type==6 ? .20f:.025f;
        float jitter=type==0 ? .006f : .028f;
        float[] res=new float[used*3];
        int pos=0;
        float since=0;
        for(int i=0;i<used;i++) {
            since+=time[i];
            if(i>0 && i<used-1 && r.nextFloat()<loss)continue;
            float a=0,b=0,m=0;
            for(int delta=-radius;delta<=radius;delta++) {
                int p=Math.max(0,Math.min(i+delta,used-1));
                float weight=type==6 ? radius+1-Math.abs(delta):1f;
                a+=weight*ax[p];b+=weight*ay[p];m+=weight;
            }
            res[pos++]=(a/m+jitter*diff(r))*.1f;
            res[pos++]=(b/m+jitter*diff(r))/3;
            res[pos++]=i==0?0:since;
            since=0;
        }
        return Arrays.copyOf(res,pos);
    }

    static boolean eligible(String word){
        String s=RomajiDetector.lettersForReading(word,false);
        return word.length()>=3 && s!=null && s.matches("[a-z]{4,21}");
    }
    private static long shard(Path file,int count,int part) throws Exception {
        Random r=new Random(72163751L+5323L*part);
        int accepted=0,hits=0,first=0;
        long rows=0;
        try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(
                Files.newOutputStream(file,StandardOpenOption.CREATE_NEW),262144))) {
            for(int j=0;j<count;j++) {
                int c=j%8;
                List<String> list=c>=4 ? train : c>=2 ? common :
                        regions.get(((j/8)*2+c+part*7)%regions.size());
                String target=list.get(r.nextInt(list.size()));
                String a=RomajiDetector.lettersForReading(target,r.nextInt(5)==0);
                if(a==null || a.length()<4 || a.length()>21)continue;
                int type=labels[r.nextInt(labels.length)];
                float[] coords=layout(r),stroke=path(a,coords,r,type);
                if(stroke==null)continue;
                GlideAlternatives options=new GlideAlternatives();
                JapaneseGlide.predict(model,"#",null,stroke,coords,RegionalJapanese.ALL,true,options);
                float[][] x=options.evidence(stroke);
                if(x==null)continue;
                int used=0;
                for(float[] item:x)if(item!=null)used++;
                if(used==0)continue;
                accepted++;
                int index=0;
                for(int i=0;i<x.length;i++) {
                    if(x[i]==null)continue;
                    boolean hit=target.equals(options.words[i]);
                    if(hit) {hits++;if(index==0)first++;}
                    out.writeFloat(hit?1:0);
                    out.writeFloat(type);
                    out.writeFloat(index++);
                    out.writeFloat(used);
                    for(float feature:x[i])out.writeFloat(feature);
                    rows++;
                }
            }
        }
        System.out.printf(Locale.ROOT,"part=%d traces=%d accepted=%d rows=%d gold=%d first=%d%n",
                part,count,accepted,rows,hits,first);
        return rows;
    }
    private static long split(String kana,MessageDigest sha){
        byte[] h=sha.digest(kana.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return (h[0]&255L)+((h[1]&255L)<<8)+((h[2]&255L)<<16)+((h[3]&255L)<<24);
    }
    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        MessageDigest sha=MessageDigest.getInstance("SHA-256");
        int original=0;
        for(String line:Files.readAllLines(Paths.get(args[1]))) {
            String s=line.substring(0,line.indexOf('\t')).replace("\uFEFF","");
            if(split(s,sha)%100<90) {
                original++;
                if(eligible(s))train.add(s);
            }
        }
        if(original!=139704)throw new AssertionError("unexpected training split");
        for(String line:Files.readAllLines(Paths.get(args[2]))) {
            List<String> words=new ArrayList<>();
            String[] list=line.split(" ");
            for(int j=1;j<list.length;j++)
                if(eligible(list[j]) && split(list[j],sha)%100<90)words.add(list[j]);
            if(words.isEmpty())throw new AssertionError();
            regions.add(words);
        }
        if(regions.size()!=47)throw new AssertionError("region coverage");
        model=new QwertyCorrection(DictionaryLoader.fromZipFile(Paths.get(args[0]).toFile()));
        java.lang.reflect.Field field=QwertyCorrection.class.getDeclaredField("phrases");
        field.setAccessible(true);
        for(String word:new TreeSet<>((Set<String>)field.get(model)))
            if(eligible(word) && split(word,sha)%100<90)common.add(word);
        int threads=Integer.getInteger("threads",4),parts=Integer.getInteger("parts",24),draws=Integer.getInteger("draws",3000);
        if(threads<1||threads>12||parts<1||parts>64||draws<1||draws>16000)throw new AssertionError("bounds");
        System.out.println("general="+train.size()+" frequent="+common.size()+" regions="+regions.size());
        Path dest=Paths.get(args[3]);
        Files.createDirectories(dest);
        ExecutorService pool=Executors.newFixedThreadPool(threads);
        List<Future<Long>> work=new ArrayList<>();
        for(int i=0;i<parts;i++){
            final int part=i;
            work.add(pool.submit(()->shard(dest.resolve("part"+part+".bin"),draws,part)));
        }
        pool.shutdown();
        long rows=0;
        for(Future<Long> item:work) rows+=item.get();
        System.out.println("traces="+draws*parts+" rows="+rows);
    }
}
