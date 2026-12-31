// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;
import java.util.*;
import java.nio.file.*;

/** Synthetic motion. Centre, perturbed, rounded and sparsely sampled. */
public final class FlickTrailCheck {
    static FlickTrail.Path trace(String word,boolean ja,int type){
        Random r=new Random(56015383L+Integer.toUnsignedLong(word.hashCode())*91+type);
        int from=FlickKeys.key(word.charAt(0));
        if(from<0)return null;
        FlickTrail.Path p=new FlickTrail.Path(ja,from);
        float x=from%3,y=from/3;
        double w=type==0?0:type==1?.27:.16;
        ArrayList<float[]> points=new ArrayList<>();
        for(int i=1;i<word.length();i++){
            int k=FlickKeys.key(word.charAt(i));if(k<0)return null;
            float u=k%3+(float)((r.nextDouble()*2-1)*w),v=k/3+(float)((r.nextDouble()*2-1)*w);
            int count=Math.max(2,(int)(Math.hypot(x-u,y-v)*(type==3?1.8:5)));
            for(int j=1;j<=count;j++){
                double a=(1-Math.cos(Math.PI*j/count))*.5;
                points.add(new float[]{x+(float)(a*(u-x)),y+(float)(a*(v-y))});
            }
            x=u;y=v;
        }
        for(int i=0;i<points.size();i++){
            float[] f=points.get(i);
            if(type==2 && i>0 && i+1<points.size()){
                float[] a=points.get(i-1),b=points.get(i+1);
                p.add((a[0]+f[0]+b[0])/3,(a[1]+f[1]+b[1])/3);
            }else p.add(f[0],f[1]);
        }
        return p;
    }
    static void check(String group,boolean ja,Collection<String> words,int type,boolean print){
        int count=0,active=0,first=0,hit=0,any=0;
        long[] ns=new long[words.size()];
        for(String s:words){
            FlickTrail.Path p=trace(s,ja,type);count++;
            if(p==null || !p.intentional() || p.endpoint()<0)continue;
            long t=System.nanoTime();
            String[] got=FlickTrail.decode(p,true,null,null);
            ns[active++]=System.nanoTime()-t;
            if(got!=null)any++;
            if(got!=null && s.equals(got[0]))first++;
            if(got!=null && Arrays.asList(got).contains(s))hit++;
            if(print)System.err.println(s+" "+Arrays.toString(got));
        }
        Arrays.sort(ns,0,active);
        System.out.printf(Locale.ROOT,"%s,%d,%d,%d,%d,%d,%d,%.3f,%.3f%n",
          group,type,count,active,any,first,hit,ns[active/2]/1e6,ns[active*95/100]/1e6);
    }
    public static void main(String[] a)throws Exception{
        System.out.println("group,profile,total,gesture,any,top1,top4,p50_ms,p95_ms");
        FlickSearch.warm(true,true);FlickSearch.warm(false,false);
        List<String> local=new ArrayList<>();
        for(String f:a)for(String s:Files.readAllLines(Path.of(f))){
            String[] items=s.split(" ");local.addAll(Arrays.asList(items).subList(1,items.length));
        }
        List<String> examples=Arrays.asList("ありがとう おはよう おねがいします こんにちは こんばんは よろしく すみません だいじょうぶ なまらさむい どないしたん なんでやねん なんしよると なんくるないさ いってきます おつかれさま でんしゃ しんかんせん".split(" "));
        check("examples",true,examples,0,true);
        for(int type=0;type<4;type++){
            check("kana",true,QwertyCorrection.everyday(true),type,false);
            check("latin",false,QwertyCorrection.everyday(false),type,false);
            if(!local.isEmpty())check("regional",true,local,type,false);
        }
    }
}
