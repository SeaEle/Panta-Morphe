// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.QwertyCorrection.Match;
import dev.mozkey.bridge.meltype.DictionaryLoader;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Test the production guards, immediate and asynchronous results independently.
 * Plain unconverted drafts only. Framework/UI checks are in QwertyInputTest. */
public final class FlickQuality {
    static final class Total{
        int n,held,hit,first,any,badAuto,auto,capped,fast,eligible;
        void add(boolean skip,int rank,boolean any,boolean correct,boolean wrong,boolean cap,boolean quick){
            n++;if(skip)held++;else eligible++;
            if(rank>0)hit++;if(rank==1)first++;
            if(any)this.any++;if(correct)auto++;if(wrong)badAuto++;if(cap)capped++;if(quick)fast++;
        }
        public String toString(){return n+","+held+","+eligible+","+hit+","+first+","+any+","+auto+","+badAuto+","+capped+","+fast;}
    }
    /** A deliberately helpful contact or a deliberately misleading one.
     * Centres are the control. Only the hint is synthetic, never a dictionary result. */
    static int[] evidence(String typed,String intended,String mode,boolean wrong){
        if(typed.length()!=intended.length() || !("direction".equals(mode)||"adjacent".equals(mode)))return null;
        FlickEvidence touch=new FlickEvidence();
        for(int i=0;i<typed.length();i++){
            char from=typed.charAt(i),to=intended.charAt(i);
            int cell=FlickKeys.key(from),dir=FlickKeys.dir(from),other=FlickKeys.key(to),alt=FlickKeys.dir(to);
            float[] dx={0,-1,0,1,0},dy={0,0,-1,0,1};
            float x=0,y=0,u=dx[dir]*70,v=dy[dir]*70;
            if(other!=cell && dir==alt && FlickKeys.distance(cell,other)==1){
                x=(other%3-cell%3)*.42f;y=(other/3-cell/3)*.42f;
                if(wrong){x=-x;y=-y;}
            }else if(from!=to && other==cell && dir!=alt){
                if(wrong)alt=alt==1?3:1;
                if(dir==0 || alt==0){u=dx[dir+alt]*19;v=dy[dir+alt]*19;}
                else if(Math.abs(dir-alt)!=2){u+=dx[alt]*55;v+=dy[alt]*55;}
            }
            touch.add(FlickEvidence.stroke(cell,FlickEvidence.edge(cell,x,y),u,v,100,100));
        }
        return touch.snapshot(typed);
    }
    public static void main(String[] a)throws Exception{
        boolean deep=!"false".equals(System.getProperty("deep")),lite=Boolean.getBoolean("lite"),
            dialect=!Boolean.getBoolean("off"),net=!Boolean.getBoolean("plain"),dump=Boolean.getBoolean("dump");
        String contact=System.getProperty("contact","centre");
        QwertyCorrection m=new QwertyCorrection(DictionaryLoader.fromZipFile(new File(a[0])));
        FlickSearch.warm(true,dialect);FlickSearch.warm(false,false);
        Map<String,Total> totals=new TreeMap<>();
        for(String line:Files.readAllLines(Paths.get(a[1]))){
            String[] p=line.split("\t");boolean ja=p[0].equals("ja");
            String mode=p[1],input=p[2],word=p[3],typed=FlickKeys.normalize(input,ja);
            int[] hints=typed==null||contact.equals("centre")?null:evidence(typed,word,mode,contact.equals("wrong"));
            boolean skip=typed==null || FlickTask.protectedInput(m,ja,typed,dialect);
            String prefix="";JapaneseTail weak=null;
            if(!skip && ja){
                JapaneseTail span=JapaneseTail.locate(m,input,input,dialect?RegionalJapanese.ALL:RegionalJapanese.OFF,null);
                if(span!=null && span.protect())skip=true;
                else if(span!=null && !span.known && !span.marked && input.length()>=7)weak=span;
                else if(span!=null && !span.known && span.marked){
                    prefix=span.prefix;
                    input=span.reading;typed=FlickKeys.normalize(input,ja);
                    skip=typed==null || FlickTask.protectedInput(m,ja,typed,dialect);
                    if(hints!=null && !skip)hints=Arrays.copyOfRange(hints,prefix.length(),hints.length);
                }
            }
            Match quick=skip?null:FlickTask.immediate(m,ja,typed,input);
            boolean auto=quick!=null && quick.confident && prefix.isEmpty() && weak==null;
            boolean wrong=auto && !quick.value.equals(word);
            LinkedHashSet<String> visible=new LinkedHashSet<>();
            if(quick!=null)visible.add(prefix+quick.value);
            boolean cap=false;
            if(!skip && FlickLexicon.get(ja).tier(typed)==0){
                FlickSearch q=new FlickSearch(typed,ja,hints,lite,deep,null);
                q.dictionary(dialect);
                Match z=q.rank(input,net);
                if(ja && dialect)z=FlickTask.withEndings(m,typed,z);
                if(z!=null)for(String c:new String[]{z.value,z.alternative,z.reserve,z.extra})
                    if(c!=null && visible.size()<4)visible.add(prefix+c);
                cap=q.exhausted;
                if(weak!=null && visible.size()<4 && (!dialect || !DialectTail.exact(m,typed))){
                    String t=FlickKeys.normalize(weak.reading,true);
                    if(t!=null && FlickLexicon.get(true).tier(t)==0 && (!dialect||!m.regional.exact(t))){
                        FlickSearch tail=new FlickSearch(t,true,hints==null?null:Arrays.copyOfRange(hints,hints.length-t.length(),hints.length),lite,deep,null);
                        tail.dictionary(dialect);
                        Match other=weak.join(tail.rank(weak.reading,net));
                        if(other!=null)for(String c:new String[]{other.value,other.alternative,other.reserve,other.extra})
                            if(c!=null && visible.size()<4)visible.add(c);
                    }
                }
            }else skip=visible.isEmpty();
            int rank=new ArrayList<>(visible).indexOf(word)+1;
            if(dump)System.err.println(line+"\t"+(skip?"P":wrong?"!":auto?"A":"M")+"\t"+String.join(" ",visible));
            String group=mode.equals("exact")?"clean":"errors";
            List<String> keys=new ArrayList<>(Arrays.asList(group,p[0]+"-"+group,p[0]+"-"+mode,group+"-size"+Math.min(9,word.length())));
            if(p.length>4)keys.add("region-"+group+"-"+p[4]);
            for(String key:keys)totals.computeIfAbsent(key,k->new Total()).add(skip,rank,!visible.isEmpty(),
                    auto&&!wrong,wrong,cap,quick!=null);
        }
        System.out.println("group,total,protected,eligible,top4,top1,any,auto_right,auto_wrong,capped,fast");
        totals.forEach((k,v)->System.out.println(k+","+v));
    }
}
