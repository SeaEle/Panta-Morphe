// SPDX-License-Identifier: GPL-3.0-or-later
package dev.mozkey.bridge;

import dev.mozkey.bridge.meltype.DictionaryLoader;
import dev.mozkey.bridge.QwertyCorrection.Language;
import dev.mozkey.bridge.QwertyCorrection.Match;
import java.nio.file.*;
import java.util.*;

/** Synthetic examples from the existing SCOWL-based English dictionary. */
public final class EnglishBenchmark {
    static String upper(String s) { return Character.toUpperCase(s.charAt(0))+s.substring(1); }
    static String change(String word,int k,Random random) {
        switch(k) {
            case 1: return word.substring(0,word.length()-1);
            case 2: return NeuralBenchmark.mutate(word,0,random);
            case 3: return NeuralBenchmark.mutate(word,1,random);
            case 4: return JapaneseBenchmark.mutate(word,1,random);
            case 5: return JapaneseBenchmark.mutate(word,2,random);
            case 6: return NeuralBenchmark.mutate(word,4,random);
            case 7: return RankDataset.mutate(NeuralBenchmark.mutate(word,0,random),7,random);
            case 8: return upper(JapaneseBenchmark.mutate(word,1,random));
            default:return word;
        }
    }
    public static void main(String[] args) throws Exception {
        DictionaryLoader d=DictionaryLoader.fromZipFile(Paths.get(args[0]).toFile());
        QwertyCorrection model=new QwertyCorrection(d);
        String[] names={"clean","prefix","side","missing","two-side","gap-side","repeat","swap-side","two-title","protected"};
        long seed=Long.getLong("seed",9329703L);
        int n=Integer.getInteger("samples",800);
        List<String> pool=new ArrayList<>();
        for(String line:d.read("english-words.txt").split("\n")) {
            String s=line.trim();
            if (s.length()>=7 && s.length()<=15 && s.matches("[a-z]+")) pool.add(s);
        }
        Collections.sort(pool);
        Collections.shuffle(pool,new Random(4290135));
        List<String> technical=Arrays.asList(("GitHub Pixel10Pro Gboard SwiftKey SQL HTTP HTTPS C++ OAuth2.0 USB-C AMD64 XMLParser WiFi6 XML HttpServer user@example.net 192.168.0.1 https://example.org Panta-Morphe Kotlin3 app_test OAuth AndroidSDK iPhone16Pro SHA256 jQuery 2fa UTF-8 JSON localhost com.android.test initState XMLHttpRequest JavaScript TypeScript Chromium Android macOS linux tensorflow numpy pytorch bluetooth github sql sqlite kotlin java python facebook minecraft youtube gmail swiftkey gboard api dns webpack docker powershell kubernetes vscode firefox instagram whatsapp youtube openai android studio ssh windows microsoft google chrome internet website Gmail editor myPhone getThing MyClass foo_bar foo-bar foo.bar v1beta test1234 12345 2026/12/29 00:03 2026-12-30").split(" "));
        int start=Integer.getInteger("offset",0);
        System.out.println("case,n,known,hits,first,wrongOnly,wrongAuto,extra,p50_us,p95_us");
        for(int k=0;k<names.length;k++){
            Random r=new Random(seed+k);
            int ok=0,top=0,miss=0,wrong=0,kept=0,extra=0,t=0;
            List<String> chosen=k==9?technical:pool.subList(start,start+n);
            long[] time=new long[chosen.size()];
            for(String w:chosen) {
                String s=change(w,k,r), goal=k==8 ? upper(w) : w;
                boolean control=k<2 || k==9;
                if(!control && goal.equals(s))continue;
                boolean known=model.englishWord(s.toLowerCase(Locale.ROOT));
                if(known)kept++;
                long before=System.nanoTime();
                Match m=model.suggest(Language.ENGLISH,s);
                time[t++]=System.nanoTime()-before;
                if(m==null)continue;
                if (control) {
                    extra++;
                    if (Boolean.getBoolean("details") && k==9) System.err.println("protected "+w+" -> "+m.value);
                } else {
                    if(goal.equals(m.value))top++;
                    if(NeuralBenchmark.has(m,goal))ok++;else miss++;
                }
                if (m.confident && (control || !goal.equals(m.value)))wrong++;
            }
            Arrays.sort(time,0,t);
            System.out.println(names[k]+","+t+","+kept+","+ok+","+top+","+miss+","+wrong+","+extra+","+time[t/2]/1000+","+time[t*95/100]/1000);
        }
    }
}
