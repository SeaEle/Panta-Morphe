// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import dev.mozkey.bridge.QwertyCorrection.Match;

/** Synthetic, word-disjoint data only. Each positive competes against the
 * precise incorrect candidates the production decoder would propose. */
public final class FlickDataset {
    static final class Group {
        int n,protectedWords,eligible,covered,top,top4,exhausted,maxVisits;
        List<Long> timing=new ArrayList<>();
        void add(boolean skip,boolean found,int rank,long ns,FlickSearch s){
            n++;
            if(skip){protectedWords++;return;}
            eligible++;
            if(found)covered++;
            if(rank==1)top++;
            if(rank>0)top4++;
            if(s.exhausted)exhausted++;
            maxVisits=Math.max(maxVisits,s.visits);
            timing.add(ns/1000);
        }
        public String toString(){
            Collections.sort(timing);
            return n+","+protectedWords+","+eligible+","+covered+","+top+","+top4+","+exhausted+","+maxVisits+","+
                (timing.isEmpty()?"-,-,-":timing.get(eligible/2)+","+timing.get(eligible*95/100)+","+timing.get(eligible-1));
        }
    }
    static int rank(Match m,String w){
        return m==null?0:w.equals(m.value)?1:w.equals(m.alternative)?2:w.equals(m.reserve)?3:w.equals(m.extra)?4:0;
    }
    public static void main(String[] args)throws Exception {
        boolean save=args[1].endsWith(".bin");
        boolean trained=Boolean.getBoolean("trained"),lite=Boolean.getBoolean("lite");
        boolean deep=!"false".equals(System.getProperty("deep"));
        int workers=Integer.getInteger("workers",3);
        List<String> lines=Files.readAllLines(Path.of(args[0]));
        Map<String,Group> totals=new TreeMap<>();
        FlickSearch.warm(true,true);FlickSearch.warm(false,false);
        ExecutorService pool=Executors.newFixedThreadPool(workers);
        DataOutputStream out=new DataOutputStream(new BufferedOutputStream(save?new FileOutputStream(args[1]):OutputStream.nullOutputStream()));
        for(int start=0;start<lines.size();start+=512){
            ArrayList<Callable<Runnable>> tasks=new ArrayList<>();
            for(int j=start;j<lines.size() && j<start+512;j++){
                String[] row=lines.get(j).split("\t");
                tasks.add(()->{
                    String lang=row[0],mode=row[1],raw=row[2],word=row[3];
                    boolean ja=lang.equals("ja");
                    String typed=FlickKeys.normalize(raw,ja);
                    boolean skip=typed==null || FlickLexicon.get(ja).tier(typed)>0 ||
                        ja && RegionalJapanese.INSTANCE.exact(typed);
                    long begin=System.nanoTime();
                    FlickSearch s=skip?null:new FlickSearch(typed,ja,null,lite,deep,null);
                    if(!skip)s.dictionary(true);
                    int ix=-1;
                    if(!skip)for(int k=0;k<s.size;k++)if(s.pool[k].equals(word))ix=k;
                    int slot=ix;
                    int rank=skip?0:rank(s.rank(typed,trained),word);
                    long duration=System.nanoTime()-begin;
                    return ()->{
                        for(String k:new String[]{"all",lang,lang+"-"+mode,lang+"-size"+Math.min(9,word.length())})
                            totals.computeIfAbsent(k,z->new Group()).add(skip,slot>=0,rank,duration,s);
                        if(save && slot>=0 && s.size>=2)try{
                            out.writeByte(s.size);out.writeByte(slot);
                            for(int r=0;r<s.size;r++){
                                out.writeFloat(FlickSearch.prior(s.tiers[r],s.distances[r],0,s.regions[r]));
                                for(float f:FlickRank.features(s,r))out.writeFloat(f);
                            }
                        }catch(Exception e){throw new RuntimeException(e);}
                    };
                });
            }
            for(Future<Runnable> f:pool.invokeAll(tasks))f.get().run();
        }
        pool.shutdown();out.close();
        System.out.println("group,all,protected,eligible,covered,top1,top4,capped,max_visits,p50_us,p95_us,max_us");
        totals.forEach((k,v)->System.out.println(k+","+v));
    }
}
