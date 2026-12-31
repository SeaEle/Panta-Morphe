// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.*;
import java.nio.file.*;
import java.util.*;
import static dev.mozkey.bridge.QwertyCorrection.*;

/** Synthetic taps only. The same typo is replayed with a central, useful, or misleading edge.
 * The useful edge profile is an upper bound, not an estimate of actual finger placement. */
public final class TouchBenchmark {
    static String[] rows={"qwertyuiop","asdfghjkl","zxcvbnm"};
    static char side(char c,Random r) {
        for (String row:rows) {
            int x=row.indexOf(c);
            if (x<0) continue;
            return row.charAt(x+(x==0 || x<row.length()-1 && r.nextBoolean()?1:-1));
        }
        return 0;
    }
    static int direction(char source,char target) {
        for (String row:rows) if (row.indexOf(source)>=0) return row.indexOf(target)-row.indexOf(source);
        return 0;
    }
    static TouchEvidence taps(String keys,char[] intended,int mode,Random r) {
        TouchEvidence taps=new TouchEvidence();
        for(int i=0;i<keys.length();i++) {
            char k=keys.charAt(i), w=intended[i];
            boolean typo=w!=k;
            boolean edge=mode==1 && typo || mode==2 && r.nextDouble()<(typo?.65:.075) || mode==3;
            char adjacent=typo && mode!=3 ? w : side(k,r);
            float x=(edge ? (.355f+.135f*r.nextFloat()) : .18f*r.nextFloat())*direction(k,adjacent);
            float f=TouchEvidence.proximity(x,0,direction(k,adjacent)*39f/38,0);
            taps.tap(k,Float.isFinite(f)?adjacent:0);
        }
        return taps;
    }
    static String describe(Match m) { return m==null ? "-" : m.value+"/"+m.alternative+"/"+m.confident; }
    static void compare(QwertyCorrection model,Language lang,String target,String original,boolean print,int count,int[] stats,int seed) {
        Random r=new Random(seed);
        int kind=count;
        String clean=original;
        if(kind==2) {
            int i=r.nextInt(clean.length()-1);
            clean=clean.substring(0,i)+clean.substring(i+1);
        }
        char[] bad=clean.toCharArray();
        int a=r.nextInt(bad.length), b=(a+1+r.nextInt(bad.length-1))%bad.length;
        if(kind!=0) bad[a]=side(bad[a],r);
        if(kind==3) bad[b]=side(bad[b],r);
        String keys=new String(bad);
        String shown=kind==0 ? target : lang==Language.JAPANESE ? AdaptiveBenchmark.draft(keys) : keys;
        if (!shown.equals(target) || kind==0) {
            stats[0]++;
            Match first=null;
            for (int mode=0;mode<4;mode++) {
                TouchEvidence touch=taps(keys,clean.toCharArray(),mode,new Random(91307L+seed+mode));
                Match hit=model.suggest(lang,shown,true,true,null,false,"all",touch);
                if (mode==0) first=hit;
                if (hit==null) continue;
                int p=1+mode*4;
                if (hit.value.equals(target)) stats[p]++;
                if (NeuralBenchmark.has(hit,target)) stats[p+1]++;
                else stats[p+2]++;
                if (hit.confident && !hit.value.equals(target)) {
                    stats[p+3]++;
                    if (mode==0 || first==null || !first.confident) System.err.println("AUTO "+lang+" "+original+" "+keys+" "+shown+" -> "+describe(hit));
                }
                if (print && mode==1 && hit.value.equals(target) && !NeuralBenchmark.has(first,target))
                    System.err.println(lang+" "+kind+" "+original+" "+keys+" "+shown+" "+describe(first)+" -> "+describe(hit));
            }
        }
    }

    public static void main(String[] argv) throws Exception {
        QwertyCorrection model=new QwertyCorrection(DictionaryLoader.fromZipFile(Paths.get(argv[0]).toFile()),RomanWeights.NETWORK,
                Boolean.getBoolean("staged") ? RomanLargeWeights.NETWORK : null,false);
        List<String> all=new ArrayList<>(Files.readAllLines(Paths.get(argv[1])));
        Collections.shuffle(all,new Random(796913));
        List<String> english=Arrays.asList("test send lend tend rest seat find want read meet word this hello another world typing today settings thanks computer keyboard welcome address windows information engineering because error question answer application profile customer afternoon country waiting".split(" "));
        List<String> regional=Files.readAllLines(Paths.get(argv[2]));
        System.out.println("language,profile,n,centerFirst,centerHit,centerWrong,centerAutoWrong,edgeFirst,edgeHit,edgeWrong,edgeAutoWrong,mixedFirst,mixedHit,mixedWrong,mixedAutoWrong,randomFirst,randomHit,randomWrong,randomAutoWrong");
        String[] cases={"clean","side","missing-side","two-side"};
        for(String name:System.getProperty("languages","english,regional,japanese").split(",")) {
            for (int kind=0;kind<4;kind++) {
                Random rng=new Random(Long.getLong("tapSeed",41125L)+kind);
                int[] stats=new int[17];
                boolean debug=Boolean.getBoolean("examples");
                if(name.equals("english")) {
                    for(String w:english)
                        compare(model,Language.ENGLISH,w,w,debug,kind,stats,rng.nextInt());
                } else if(name.equals("regional")) {
                    for (String row:regional) {
                        int before=stats[0],skip=Integer.getInteger("tapSkip",0);
                        int goal=before+Integer.getInteger("tapCount",6);
                        for(String word:row.substring(row.indexOf(' ')+1).split(" ")) {
                            String keys=RomajiDetector.lettersForReading(word,false);
                            if(keys==null || keys.length()<6 || keys.length()>20 || !keys.matches("[a-z]+")) continue;
                            if (skip-->0) continue;
                            compare(model,Language.JAPANESE,word,keys,debug && stats[0]<70,kind,stats,rng.nextInt());
                            if(stats[0]==goal) break;
                        }
                        if (stats[0]!=goal) throw new IllegalStateException(row.substring(0,2));
                    }
                } else for (String row:all) {
                    String target=row.split("\t")[0],keys=row.split("\t")[1].split(" ")[0];
                    if(keys.length()<6 || keys.length()>16 || target.length()<4) continue;
                    compare(model,Language.JAPANESE,target,keys,debug && stats[0]<70,kind,stats,rng.nextInt());
                    if(stats[0]==Integer.getInteger("samples",500)) break;
                }
                System.out.print(name+","+cases[kind]);
                for (int n:stats) System.out.print(","+n);
                System.out.println();
            }
        }
    }
}
