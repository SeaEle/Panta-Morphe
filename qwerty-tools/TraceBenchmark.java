// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;
import dev.mozkey.bridge.meltype.*;
import java.nio.file.*;
import java.util.*;
import static dev.mozkey.bridge.QwertyCorrection.*;

/** Independent of native scores. Simulated poor and correct first readings probe
 * recovery and false changes separately. Inputs and random seeds are reproducible. */
public final class TraceBenchmark {
    static final String[] profiles={"clean","offset","curved","undersampled","corner-cut"};
    static float[] centers(int trial) {
        float[] c=new float[54];
        String[] rows={"qwertyuiop","asdfghjkl","zxcvbnm"};
        float[] offsets=trial%2==0 ? new float[]{.5f,1f,2f} : new float[]{.5f,.82f,1.68f};
        for(int y=0;y<3;y++) for(int x=0;x<rows[y].length();x++) {
            int j=2*(rows[y].charAt(x)-'a');
            c[j]=(x+offsets[y])/10;
            c[j+1]=(y+.5f)/3;
        }
        return c;
    }

    static float[] stroke(String keys,int profile,float[] centers,Random r) {
        // Two-key strokes have no interior letter to remove. Keep their endpoints.
        int skipped=profile==4 && keys.length()>2 ? 1+r.nextInt(keys.length()-2) : -1;
        float spread=profile==0?0f:profile==1?.34f:.19f;
        float bx=(r.nextFloat()-.5f)*spread,by=(r.nextFloat()-.5f)*spread;
        ArrayList<float[]> samples=new ArrayList<>();
        float x=0,y=0;
        for(int i=0;i<keys.length();i++) {
            if(i==skipped) continue;
            int c=2*(keys.charAt(i)-'a');
            float u=centers[c]*10+bx+(r.nextFloat()*2-1)*spread,
                  v=centers[c+1]*3+by+(r.nextFloat()*2-1)*spread;
            int count=i==0?1:Math.max(2,(int)Math.ceil(Math.hypot(x-u,y-v)*(1.3+r.nextDouble()*2.6)));
            for(int j=1;j<=count;j++) {
                float f=(float)(.5-.5*Math.cos(Math.PI*j/count));
                float jitter=profile==0?0f:.045f;
                samples.add(new float[]{x+(u-x)*f+jitter*(r.nextFloat()-.5f),y+(v-y)*f+jitter*(r.nextFloat()-.5f)});
            }
            x=u;y=v;
        }
        List<Float> vals=new ArrayList<>();
        float dt=0;
        for(int i=0;i<samples.size();i++) {
            if (i>0) dt+=6+r.nextInt(10);
            if (i>0 && i<samples.size()-1 && profile==3 && r.nextDouble()<.42) continue;
            int radius=(profile==2||profile==3) ? 3 : 0;
            float sx=0,sy=0;
            for(int j=-radius;j<=radius;j++) {
                float[] p=samples.get(Math.max(0,Math.min(i+j,samples.size()-1)));
                sx+=p[0];sy+=p[1];
            }
            vals.add(sx/(2*radius+1)/10);
            vals.add(sy/(2*radius+1)/3);
            vals.add(dt);
            dt=0;
        }
        float[] result=new float[vals.size()];
        for (int i=0;i<result.length;i++) result[i]=vals.get(i);
        return result;
    }

    static void run(String group,List<String[]> words,QwertyCorrection model) {
        for (int p=0;p<profiles.length;p++) {
            int reserves=0,added=0;
            int n=0,first=0,hit=0,autoCorrect=0,autoWrong=0,unrelated=0,cleanChanged=0,cleanOffered=0;
            long[] times=new long[words.size()];
            int seed=Integer.getInteger("seed",180503);
            for (String[] pair:words) {
                String target=pair[0],keys=pair[1];
                float[] coords=centers(n);
                float[] path=stroke(keys,p,coords,new Random(seed+p*113L+keys.hashCode()));
                String raw=target.equals("にほんご") ? "にほん" : "にほんご";
                long start=System.nanoTime();
                Match correction=JapaneseGlide.predict(model,raw,new String[]{raw},path,coords);
                times[n++]=System.nanoTime()-start;
                if (Boolean.getBoolean("predictions")) {
                    System.err.println("pred\t"+group+"\t"+p+"\t"+(n-1)+"\t"+keys+"\t"+target+"\t"+raw+"\t"+
                            (correction==null ? "-" : correction.value+"/"+correction.alternative+
                            (correction.reserve==null?"":"/"+correction.reserve+(correction.extra==null?"":"/"+correction.extra))+"/"+correction.confident));
                }
                if (correction!=null) {
                    if (target.equals(correction.value)) first++;
                    if (correction.reserve!=null) reserves++;
                    if (target.equals(correction.value)||target.equals(correction.alternative)) hit++;
                    else if (target.equals(correction.reserve)||target.equals(correction.extra)) { hit++;added++; }
                    else unrelated++;
                    if (correction.confident) {
                        if (target.equals(correction.value)) autoCorrect++;
                        else autoWrong++;
                    }
                }
                Match clean=JapaneseGlide.predict(model,target,new String[]{target},path,coords);
                if (clean!=null && !target.equals(clean.value)) {
                    cleanOffered++;
                    if (clean.confident) cleanChanged++;
                }
            }
            Arrays.sort(times);
            System.out.printf(Locale.ROOT,"%s,%s,%d,%d,%d,%d,%d,%d,%d,%d,%.4f,%.4f,%d,%d%n",group,profiles[p],n,first,hit,
                unrelated,autoCorrect,autoWrong,cleanOffered,cleanChanged,times[n/2]/1e6,times[n*95/100]/1e6,reserves,added);
        }
    }
    static void add(List<String[]> out,String word) {
        String k=RomajiDetector.lettersForReading(word,false);
        if (k!=null && k.matches("[a-z]{5,24}")) out.add(new String[]{word,k});
    }
    public static void main(String[] args) throws Exception {
        QwertyCorrection model=new QwertyCorrection(DictionaryLoader.fromZipFile(Paths.get(args[0]).toFile()));
        System.out.println("group,profile,n,first,correctInChoices,wrongOnly,autoRight,autoWrong,offeredAgainstCorrect,changedCorrect,p50_ms,p95_ms,reserveOffered,reserveHits");
        List<String[]> words=new ArrayList<>();
        for (String word:("おはよう ありがとう よろしく おねがいします こんにちは こんばんは ありがとうございます さようなら "+
                "おつかれさまです すみません おかえり ただいま だいじょうぶ もしもし かいぎ わかりました りょうかいです "+
                "おやすみなさい あした おめでとうございます じかん がんばって おくります れんらく ともだち でんわ しごと "+
                "おいしい たいへん たのしい はじめまして よろしくおねがいします にほんご おなかすいた きょうは はいしゃ "+
                "いってきます おいしそう いまから ほんとうに きのう もんだい にゅうりょく いつも うれしい").split(" ")) add(words,word);
        run("everyday",words,model);
        words.clear();
        for (String row:Files.readAllLines(Paths.get(args[2]))) {
            int begin=words.size();
            List<String> local=Arrays.asList(row.substring(row.indexOf(' ')+1).split(" "));
            Collections.shuffle(local,new Random(Integer.getInteger("seed",180503)));
            for (String word:local) {
                add(words,word);
                if (words.size()==begin+4) break;
            }
            if (words.size()!=begin+4) throw new AssertionError(row.substring(0,2));
        }
        run("regional",words,model);
        words.clear();
        List<String> rows=new ArrayList<>(Files.readAllLines(Paths.get(args[1])));
        Collections.shuffle(rows,new Random(361625));
        for (String row: rows) {
            String word=row.split("\t")[0];
            if (word.length()>=4) add(words,word);
            if (words.size()>=Integer.getInteger("samples",240)) break;
        }
        run("lexicon",words,model);
    }
}
