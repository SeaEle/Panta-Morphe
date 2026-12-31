// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.QwertyCorrection.*;
import java.nio.file.*;
import java.util.*;

/** Synthetic centre taps at the letter/number boundary. The only input is
 * a reading split produced by TrainingWords. Never reads an editor or log. */
public final class NumberBenchmark {
    static final String[] LABELS={"vertical","diagonal","missing-vowel","gap","near","swap",
            "extra","two-digits","gap+near","two-gaps","counters","identifiers","numeric-suffix"};
    static final int CONTROL=10;
    static final String[] COUNTERS=("じ じかん ふん かい こ にん ほん まい ねん まん じまで にち ど つ えん だい がつ かいです にんで つだけ")
            .split(" ");
    static final String[] IDs=("Pixel10Pro Android17 Kotlin2 OAuth2 WiFi6 2FA ISO9001 3D ４Ｋ いちご３００えん 1.25 10:30 Ａ１２３ にほんご2026 ２０２６ねん "+
            "v1.0 5kg ５０％ 10じ30ぷん ¥５００ らいねん12がつ 123456 みかん3.5こ 2026/12/29 だい3しょう かいぎ12じ 3ばんめ おとな3にん しゅう5にち だい1かい だい５わ だい2しょうから だい7もんです だい3ごう だい6ぶ だい４せつ だい９い だい3しあい だい8まく").split(" ");
    static String mutate(String clean,int p,Random r) {
        List<Integer> candidates=new ArrayList<>();
        for(int i=0;i<clean.length();i++) {
            if(KeyErrors.TOP.indexOf(clean.charAt(i))<0)continue;
            if(p==2 && (i+1>=clean.length() || "aiueo".indexOf(clean.charAt(i+1))<0 ||
                    "aiueo".indexOf(clean.charAt(i))>=0))continue;
            candidates.add(i);
        }
        if(candidates.isEmpty())return null;
        Collections.shuffle(candidates,r);
        StringBuilder b=new StringBuilder(clean);
        int at=candidates.get(0),num=KeyErrors.TOP.indexOf(clean.charAt(at));
        if(p==1 || p!=0 && r.nextInt(5)==0)num+=num==0 ? 1 : num==9 ? -1 : r.nextBoolean()?1:-1;
        b.setCharAt(at,KeyErrors.NUMBERS.charAt(num));
        if(p<=1)return b.toString();
        if(p==2)return b.deleteCharAt(at+1).toString();
        if(p==7) {
            for(int k:candidates)if(Math.abs(k-at)>1) {
                b.setCharAt(k,KeyErrors.NUMBERS.charAt(KeyErrors.TOP.indexOf(b.charAt(k))));
                return b.toString();
            }
            return null;
        }
        int other;
        do other=r.nextInt(clean.length());while(other==at);
        if(p==5) {
            if(other+1>=clean.length() || other+1==at || b.charAt(other+1)==b.charAt(other))return null;
            b.setCharAt(other,b.charAt(other+1));
            b.setCharAt(other+1,clean.charAt(other));
        } else if(p==6) b.insert(other+1,b.charAt(other));
        else {
            if(p>=8) {
                int third;
                do third=r.nextInt(clean.length());while(third==other || third==at);
                if(p==9) {
                    b.deleteCharAt(Math.max(third,other));
                    b.deleteCharAt(Math.min(third,other));
                    return b.toString();
                }
                b.setCharAt(third,JapaneseBenchmark.near(clean.charAt(third),r));
            }
            if(p==4)b.setCharAt(other,JapaneseBenchmark.near(clean.charAt(other),r));
            else b.deleteCharAt(other);
        }
        return b.toString();
    }
    static String wide(String s) {
        StringBuilder out=new StringBuilder();
        for(char c:s.toCharArray())out.append(KeyErrors.digit(c) ? (char)(c+'０'-'0') : c);
        return out.toString();
    }
    static boolean hit(Match m,String s) {
        return NeuralBenchmark.has(m,s) || m!=null && s.equals(m.reserve);
    }
    public static void main(String[] a) throws Exception {
        QwertyCorrection q=new QwertyCorrection(DictionaryLoader.fromZipFile(Paths.get(a[0]).toFile()),
                RomanWeights.NETWORK,RomanLargeWeights.NETWORK,false);
        List<String> rows=Files.readAllLines(Paths.get(a[1]));
        int n=Integer.getInteger("samples",320);
        long seed=Long.getLong("seed",851733);
        boolean dump=Boolean.getBoolean("dump"),lite=Boolean.getBoolean("lite");
        Collections.shuffle(rows,new Random(seed));
        System.out.println("profile,n,eligible,shown,first,topTwo,any,autoWrong,autoTotal,third,validNoDigit");
        for(int p=0;p<LABELS.length;p++) {
            int total=0,eligible=0,shown=0,first=0,top=0,any=0,auto=0,bad=0,third=0,valid=0;
            Random r=new Random(seed+78271*p);
            for(String line:rows) {
                String[] f=line.split("\t");
                String clean=f[1].split(" ")[0],answer=f[0];
                if(clean.length()<6 || clean.length()>16 || answer.length()<4)continue;
                String raw=p<CONTROL?mutate(clean,p,r):"";
                if(raw==null)continue;
                String s=p==10 ? answer+(1+r.nextInt(9))+COUNTERS[r.nextInt(COUNTERS.length)] :
                        p==11 ? IDs[total] : p==12 ? answer+(1+r.nextInt(9)) : AdaptiveBenchmark.draft(raw);
                if(p!=11 && r.nextBoolean())s=wide(s);
                String keys=KeyErrors.mixedKeys(s,true,false);
                if(keys!=null) {
                    eligible++;
                    if(q.knownReading(AdaptiveBenchmark.draft(keys.replaceAll("[0-9]",""))))valid++;
                }
                TouchEvidence taps=new TouchEvidence();
                for(char c:raw.toCharArray())taps.tap(c,(char)0);
                Match m=q.suggest(Language.JAPANESE,s,true,true,null,lite,RegionalJapanese.ALL,raw.isEmpty()?null:taps);
                boolean needed=p<CONTROL,found=needed && hit(m,answer);
                if(m!=null) {
                    shown++;
                    if(found)any++;
                    if(needed && NeuralBenchmark.has(m,answer))top++;
                    if(needed && m.value.equals(answer))first++;
                    if(m.reserve!=null)third++;
                    if(m.confident){ auto++; if(!needed || !m.value.equals(answer))bad++; }
                }
                if(dump)System.err.println(p+"\t"+raw+"\t"+s+"\t"+answer+"\t"+keys+"\t"+
                        (m==null?"-":m.value)+"\t"+(m==null?"-":m.alternative)+"\t"+(m==null?"-":m.reserve)+"\t"+(found?1:0));
                if(++total>=(p==11?IDs.length:n))break;
            }
            System.out.println(LABELS[p]+","+total+","+eligible+","+shown+","+first+","+top+","+any+","+bad+","+auto+","+third+","+valid);
        }
    }
}
