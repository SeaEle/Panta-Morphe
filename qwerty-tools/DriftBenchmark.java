// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.meltype.RomajiDetector;
import dev.mozkey.bridge.QwertyCorrection.*;
import java.nio.file.*;
import java.util.*;

/** Fixed synthetic tests for repeated sideways slips. Left and right are
 * sampled with equal probability. No touch coordinates or personal strings. */
public final class DriftBenchmark {
    static final String[] LABELS={"three","four","run","thumb","gap","repeat","opposite",
            "three-vowels","random-four","clean","unfinished","compound","suffix"};
    static final int CONTROL=9;
    static final String KEYS=" qwertyuiop asdfghjkl zxcvbnm ";
    static final String LEFT="qwertasdfgzxcvb";
    static final String[] END={"ました","ません","でしょう","なら","だよ","ね","です","だね","かな","でした","しよう","ですね"};
    static char move(char c,int dir) {
        int i=KEYS.indexOf(c);
        return i<1 || KEYS.charAt(i+dir)==' '?c:KEYS.charAt(i+dir);
    }
    static String sample(String clean,int p,Random r) {
        int n=clean.length();
        if(p==9)return clean;
        if(p==10)return clean.substring(0,n-1-r.nextInt(3));
        StringBuilder raw=new StringBuilder(clean);
        ArrayList<Integer> indices=new ArrayList<>();
        boolean left=r.nextBoolean();
        int dir=r.nextBoolean()?-1:1;
        for(int j=0;j<n;j++) {
            char c=clean.charAt(j);
            if(p==7) {
                if("aiueo".indexOf(c)>=0)indices.add(j);
                continue;
            }
            if(p==8){ indices.add(j);continue; }
            boolean same=(LEFT.indexOf(c)>=0)==left;
            if(p==3 && !same)continue;
            char x=move(c,p==6 && !same?-dir:dir);
            if(x!=c)indices.add(j);
        }
        int k=p==0?3:p==1 || p==8?4:p==3?indices.size():p==7?3:3+r.nextInt(3);
        if(k<3 || indices.size()<k)return null;
        if(p==2) {
            int start=r.nextInt(n-k+1);
            for(int j=start;j<start+k;j++) {
                if(!indices.contains(j))return null;
                raw.setCharAt(j,move(clean.charAt(j),dir));
            }
            return raw.toString();
        }
        Collections.shuffle(indices,r);
        if(p==7) {
            List<Integer> skip=indices.subList(0,k);
            skip.sort(Comparator.reverseOrder());
            for(int i:skip)raw.deleteCharAt(i);
            return raw.toString();
        }
        for(int i:indices.subList(0,k)) {
            char c=clean.charAt(i);
            int dx=p==6 && (LEFT.indexOf(c)>=0)!=left?-dir:dir;
            raw.setCharAt(i,p==8?JapaneseBenchmark.near(c,r):move(c,dx));
        }
        if(p==4)raw.deleteCharAt(r.nextInt(n));
        if(p==5) {
            int j=r.nextInt(n);
            raw.insert(j,raw.charAt(j));
        }
        return raw.toString();
    }

    public static void main(String[] a) throws Exception {
        QwertyCorrection q=new QwertyCorrection(DictionaryLoader.fromZipFile(Paths.get(a[0]).toFile()),
                RomanWeights.NETWORK,RomanLargeWeights.NETWORK,false);
        ArrayList<String> rows=new ArrayList<>(Files.readAllLines(Paths.get(a[1])));
        long seed=Long.getLong("seed",319717);
        int n=Integer.getInteger("samples",360);
        boolean dump=Boolean.getBoolean("dump"),full=!Boolean.getBoolean("lite");
        Collections.shuffle(rows,new Random(seed));
        System.out.println("case,n,shown,first,topTwo,any,autoRight,autoWrong,wrongOnly,noKana,unresolved,spellingMismatch,known,protected,full");
        for(int p=0;p<LABELS.length;p++) {
            Random r=new Random(seed+63911L*p);
            int total=0,shown=0,first=0,top=0,any=0,good=0,bad=0,wrong=0,none=0,unresolved=0;
            int mismatch=0,known=0,protectedCount=0,crowded=0;
            for(String row:rows) {
                String[] parts=row.split("\t");
                String clean=parts[1].split(" ")[0],target=parts[0];
                if(clean.length()<8 || clean.length()>17 || target.length()<4)continue;
                String raw=p==11?clean+rows.get(r.nextInt(rows.size())).split("\t")[1].split(" ")[0]:
                        p==12?clean+RomajiDetector.lettersForReading(END[r.nextInt(END.length)],false):sample(clean,p,r);
                if(raw==null)continue;
                String draft=AdaptiveBenchmark.draft(raw);
                if(p<CONTROL && draft.equals(target))continue;
                if(p==9)draft=target;
                String cleanDraft=RomajiDetector.normalizedReading(draft);
                String keys=cleanDraft==null?null:RomajiDetector.lettersForReading(cleanDraft,false);
                if(!raw.equals(keys))mismatch++;
                int kana=0;
                for(char c:draft.toCharArray())if(c>='ぁ'&&c<='ゖ')kana++;
                if(kana==0)none++;
                if(kana<draft.length())unresolved++;
                if(q.knownReading(draft))known++;
                if(!q.extraAllowed(draft,null,RegionalJapanese.ALL) || q.compoundReading(draft) || q.modifierPhrase(draft))protectedCount++;
                TouchEvidence taps=new TouchEvidence();
                for(int j=0;j<raw.length();j++)taps.tap(raw.charAt(j),(char)0);
                Match m=q.suggest(Language.JAPANESE,draft,true,true,null,!full,RegionalJapanese.ALL,taps);
                boolean needed=p<CONTROL;
                boolean found=needed && m!=null && (NeuralBenchmark.has(m,target) || target.equals(m.reserve));
                if(m!=null) {
                    shown++;
                    if(m.reserve!=null)crowded++;
                    if(found)any++;
                    else wrong++;
                    if(needed && NeuralBenchmark.has(m,target))top++;
                    if(needed && target.equals(m.value))first++;
                    if(m.confident) {
                        if(needed && target.equals(m.value))good++;
                        else if(!draft.equals(m.value))bad++;
                    }
                }
                if(dump)System.err.println(p+"\t"+raw+"\t"+draft+"\t"+target+"\t"+keys+"\t"+
                        (m==null?"-":m.value)+"\t"+(m==null?"-":m.alternative)+"\t"+(m==null?"-":m.reserve)+"\t"+(found?1:0));
                if(++total>=n)break;
            }
            StringBuilder b=new StringBuilder(LABELS[p]);
            for(int j:new int[]{total,shown,first,top,any,good,bad,wrong,none,unresolved,mismatch,known,protectedCount,crowded})
                b.append(',').append(j);
            System.out.println(b);
        }
    }
}
